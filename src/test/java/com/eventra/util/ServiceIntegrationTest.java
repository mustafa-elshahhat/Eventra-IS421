package com.eventra.util;

import static com.eventra.service.BusinessException.Code.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.NonUniqueResultException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.eventra.dao.AttendeeDAO;
import com.eventra.dao.EventDAO;
import com.eventra.dao.RegistrationDAO;
import com.eventra.model.Registration;
import com.eventra.model.enums.EventStatus;
import com.eventra.model.enums.RegistrationStatus;
import com.eventra.service.AttendeeService;
import com.eventra.service.BusinessException;
import com.eventra.service.CategoryService;
import com.eventra.service.EventService;
import com.eventra.service.EventService.Input;
import com.eventra.service.RegistrationService;
import com.eventra.service.VenueService;

class ServiceIntegrationTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2035, 2, 10, 9, 0);
    private static final LocalDateTime START = NOW.plusDays(1);
    private static final LocalDateTime END = START.plusHours(2);

    @TempDir
    Path directory;
    private Path file;
    private long venue;
    private long category;
    private final Clock clock = at(NOW);
    private final EventService events = new EventService(clock);
    private final VenueService venues = new VenueService(clock);
    private final CategoryService categories = new CategoryService();
    private final AttendeeService people = new AttendeeService(clock);
    private final RegistrationService links = new RegistrationService(clock);

    private static Clock at(LocalDateTime time) {
        // Deliberately supply a UTC clock. Services must still use Cairo wall time.
        return Clock.fixed(time.atZone(ZoneId.of("Africa/Cairo")).toInstant(), ZoneOffset.UTC);
    }

    @BeforeEach
    void open() {
        file = directory.resolve("services.odb");
        Database.initialize(file);
        venue = venues.create("Main Hall", "West Campus", "Cairo", 100).id();
        category = categories.create("Education", null).id();
    }

    @AfterEach
    void close() throws IOException {
        EntityManagerFactory factory = Database.withEntityManager(EntityManager::getEntityManagerFactory);
        Database.shutdown();
        assertFalse(factory.isOpen());
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE);
                var lock = channel.tryLock()) {
            assertNotNull(lock);
        }
    }

    private static void rejects(BusinessException.Code code, Executable operation) {
        BusinessException failure = assertThrows(BusinessException.class, operation);
        assertEquals(code, failure.getCode(), failure.getMessage());
        assertFalse(failure.getMessage().isBlank());
    }

    private Input schedule(LocalDateTime start, LocalDateTime end, int capacity) {
        return new Input("Workshop", "Introduction", start, end, capacity, venue, category);
    }

    private long event(int seats) {
        return events.create(schedule(START, END, seats)).id();
    }

    private long attendee(String name) {
        return people.create(name, name + "@example.org", null).id();
    }

    @Test
    void cairoTransitionEndpointsAreCheckedBeforePersistingOrEditing() {
        var rules = ZoneId.of("Africa/Cairo").getRules();
        var january = at(LocalDateTime.of(2027, 1, 25, 12, 0));
        var service = new EventService(january);
        var reports = new com.eventra.service.ReportService(january);
        var gap = rules.nextTransition(january.instant());
        var overlap = rules.nextTransition(gap.getInstant());
        assertTrue(gap.isGap());
        assertTrue(overlap.isOverlap());
        var example = LocalDateTime.of(2027, 4, 30, 0, 15);
        if (rules.getValidOffsets(example).isEmpty()) {
            rejects(INVALID_INPUT, () -> service.create(schedule(example, example.plusHours(2), 20)));
        }
        for (var change : List.of(gap, overlap)) {
            var low = change.isGap() ? change.getDateTimeBefore() : change.getDateTimeAfter();
            var high = change.isGap() ? change.getDateTimeAfter() : change.getDateTimeBefore();
            var before = low.minusSeconds(1);
            var invalid = low.plusMinutes(15);
            var saved = service.create(schedule(before, high, 20));
            assertEquals(saved, service.get(saved.id()));
            int count = service.list().size();
            for (var input : List.of(schedule(invalid, high, 10), schedule(before, invalid, 10))) {
                rejects(INVALID_INPUT, () -> service.create(input));
                rejects(INVALID_INPUT, () -> service.update(saved.id(), input, null, saved));
                var error = assertThrows(IllegalArgumentException.class,
                        () -> new com.eventra.service.ReportService.Availability(input.start(), input.end(), 1));
                assertTrue(error.getMessage().contains(change.isGap() ? "does not exist" : "occurs twice"));
                assertEquals(count, service.list().size());
                assertEquals(saved, service.get(saved.id()));
            }
            var window = new com.eventra.service.ReportService.Availability(before, high, 1);
            assertTrue(reports.venues(window).isEmpty());
            assertEquals(high, service.create(schedule(high, high.plusDays(2), 12)).start());
        }
    }

    @Test
    void staleCategoryCannotUndoRenameAndDeletedRecordCannotBeResaved() {
        var first = categories.create("Audit", null);
        var second = categories.get(first.id());
        var revised = categories.update(first.id(), "Revised", null, first);
        rejects(STALE_EDIT, () -> categories.update(second.id(), "Audit", "description", second));
        var latest = categories.get(second.id());
        assertEquals(revised, latest);
        var saved = categories.update(latest.id(), latest.name(), "description", latest);
        assertEquals("description", saved.description());
        categories.delete(saved.id());
        rejects(NOT_FOUND, () -> categories.update(saved.id(), "Audit", null, saved));
    }

    @Test
    void staleVenueCannotUndoCapacityChange() {
        var first = venues.get(venue);
        var second = venues.get(venue);
        var revised = venues.update(venue, first.name(), first.address(), first.city(), 120, first);
        rejects(STALE_EDIT, () -> venues.update(venue, "New hall", second.address(), second.city(), 100, second));
        var latest = venues.get(venue);
        assertEquals(revised, latest);
        assertEquals(120, venues.update(venue, "New hall", latest.address(), latest.city(), latest.capacity(), latest).capacity());
    }

    @Test
    void staleAttendeeCannotUndoEmailChange() {
        var first = people.get(attendee("Nour"));
        var second = people.get(first.id());
        var revised = people.update(first.id(), "Nour", "other@example.org", null, first);
        rejects(STALE_EDIT, () -> people.update(first.id(), "Ali", second.email(), null, second));
        var latest = people.get(first.id());
        assertEquals(revised, latest);
        assertEquals("Ali", people.update(first.id(), "Ali", latest.email(), null, latest).fullName());
    }

    @Test
    void staleEventChecksParentIdsButRegistrationChangesStillRequireConfirmation() {
        long id = event(10);
        var first = events.get(id);
        var second = events.get(id);
        long other = categories.create("Business", null).id();
        var moved = new Input(first.title(), first.description(), START, END, 10, venue, other);
        var revised = events.update(id, moved, null, first);
        rejects(STALE_EDIT, () -> events.update(id, schedule(START, END, 11), null, second));
        var latest = events.get(id);
        assertEquals(revised, latest);
        links.register(id, attendee("Yara"));
        var later = schedule(START.plusDays(1), END.plusDays(1), 11);
        rejects(CONFIRMATION_REQUIRED, () -> events.update(id, later, null, latest));
        assertEquals(later.start(), events.update(id, later, 1, latest).start());
    }

    @Test
    void immutableDetailsAndRelationshipsSurviveClosureAndReopening() {
        var person = people.create(" Nora Ali ", " NORA@example.org ", "0100 123 4567");
        assertEquals("Nora Ali", person.fullName());
        assertEquals("01001234567", person.phone());
        assertEquals("nora@example.org", person.email());
        assertEquals(NOW, person.createdAt());
        var event = events.create(schedule(START, END, 4));
        assertEquals(NOW, event.createdAt());
        var link = links.register(event.id(), person.id());
        assertEquals(NOW, link.registeredAt());
        var details = events.get(event.id());
        var savedLinks = links.list();

        Database.shutdown();
        try {
            assertEquals("Main Hall", details.venueName());
            assertEquals("Education", details.categoryName());
            assertEquals(3, details.availableSeats());
            assertEquals(25.0, details.occupancyPercentage());
            assertEquals("Nora Ali", savedLinks.getFirst().attendeeName());
            assertEquals("Workshop", savedLinks.getFirst().eventTitle());
            assertThrows(UnsupportedOperationException.class, savedLinks::clear);
        } finally {
            Database.initialize(file);
        }

        assertEquals(person, people.get(person.id()));
        assertEquals(List.of(person), people.list());
        assertEquals(details, events.get(event.id()));
        assertEquals(List.of(details), events.list());
        assertEquals(List.of(details), events.listByVenue(venue));
        assertEquals(List.of(details), events.listByCategory(category));
        assertEquals(List.of(link), links.listByEvent(event.id()));
        assertEquals(List.of(link), links.listByAttendee(person.id()));
        assertEquals(link, links.get(link.id()));
        assertEquals(List.of(venues.get(venue)), venues.list());
        assertEquals(List.of(categories.get(category)), categories.list());
    }

    @Test
    void editingEachRecordCanKeepItsOwnNormalizedKey() {
        var person = people.create("Mona", "mona@example.org", null);
        var updated = people.update(person.id(), "Mona Ali", " MONA@EXAMPLE.ORG ", "+20 100 123 4567");
        assertEquals("+201001234567", updated.phone());
        assertEquals(updated, people.get(person.id()));
        assertEquals(venues.update(venue, " MAIN HALL ", "West CAMPUS", "Cairo", 120), venues.get(venue));
        assertEquals(categories.update(category, " EDUCATION ", "Training"), categories.get(category));
        long id = event(30);
        long newVenue = venues.create("Lab 2", "East Campus", "Giza", 50).id();
        long newCategory = categories.create("Tech", "Talks").id();
        Input moved = new Input("Robotics", null, START, END, 35, newVenue, newCategory);
        assertEquals(events.update(id, moved), events.get(id));
        assertTrue(events.listByVenue(venue).isEmpty());
        assertTrue(events.listByCategory(category).isEmpty());
        assertEquals("Robotics", events.listByVenue(newVenue).getFirst().title());
    }

    @Test
    void normalizedDuplicatesFailOnCreationAndEditingAndLeaveOriginalValues() {
        attendee("Mona");
        long other = attendee("Amr");
        rejects(DUPLICATE, () -> people.create("Ali", " MONA@Example.org ", null));
        rejects(DUPLICATE, () -> people.update(other, "New name", "mona@example.org", null));
        assertEquals("Amr", people.get(other).fullName());
        assertEquals("amr@example.org", people.get(other).email());
        long lab = venues.create("Main Hall", "West Campus", "Giza", 80).id();
        rejects(DUPLICATE, () -> venues.create(" Main Hall ", "WEST CAMPUS", " cairo ", 55));
        rejects(DUPLICATE, () -> venues.update(lab, "MAIN hall", "west campus", "CAIRO", 60));
        assertEquals("Giza", venues.get(lab).city());
        assertEquals(80, venues.get(lab).capacity());
        long arts = categories.create("Arts", null).id();
        rejects(DUPLICATE, () -> categories.create(" EDUCATION ", null));
        rejects(DUPLICATE, () -> categories.update(arts, "education", null));
        assertEquals("Arts", categories.get(arts).name());
    }

    @Test
    void invalidIdsAndMissingParentsReportClearErrors() {
        long id = event(2);
        long person = attendee("Ayman");
        rejects(INVALID_INPUT, () -> events.update(null, schedule(START, END, 5)));
        rejects(INVALID_INPUT, () -> people.get(null));
        rejects(INVALID_INPUT, () -> venues.delete(-1L));
        rejects(INVALID_INPUT, () -> categories.get(0L));
        rejects(INVALID_INPUT, () -> links.register(null, person));
        rejects(INVALID_INPUT, () -> links.register(id, null));
        rejects(NOT_FOUND, () -> events.get(999L));
        rejects(NOT_FOUND, () -> people.update(999L, "Amr", "amr@example.org", null));
        rejects(NOT_FOUND, () -> categories.delete(999L));
        rejects(NOT_FOUND, () -> venues.get(999L));
        rejects(NOT_FOUND, () -> links.cancel(999L));
        rejects(NOT_FOUND, () -> links.register(999L, person));
        rejects(NOT_FOUND, () -> links.register(id, 999L));
        rejects(NOT_FOUND, () -> events.create(new Input("Talk", null, START, END, 2, 999L, category)));
        rejects(NOT_FOUND, () -> events.update(id, new Input("Talk", null, START, END, 2, venue, 999L)));
        assertTrue(links.list().isEmpty());
    }

    @Test
    void malformedOrMissingContactInformationIsRejected() {
        rejects(INVALID_INPUT, () -> people.create(null, "ali@example.org", null));
        for (String name : List.of("", "   ", "A", "12345", "X".repeat(101))) {
            rejects(INVALID_INPUT, () -> people.create(name, "ali@example.org", null));
        }
        rejects(INVALID_INPUT, () -> people.create("Ali", null, null));
        for (String email : List.of(" ", "ali", "a@b", "a@.com", "a..b@test.org", "a@b..org",
                "a@-test.org", "a@te st.org", "a@@test.org", "@test.org")) {
            rejects(INVALID_INPUT, () -> people.create("Ali", email, null));
        }
        for (String phone : List.of("+123", "0100abc1234", "1234567890123456", "123+4567")) {
            rejects(INVALID_INPUT, () -> people.create("Ali", "ali@example.org", phone));
        }
        assertTrue(people.list().isEmpty());
        assertNull(people.create("محمد علي", "ali@example.org", "   ").phone());
    }

    @Test
    void venueAndCategoryValidationReusesModelLimits() {
        rejects(INVALID_INPUT, () -> categories.create(null, null));
        rejects(INVALID_INPUT, () -> categories.create("  ", null));
        rejects(INVALID_INPUT, () -> categories.create("x".repeat(51), null));
        rejects(INVALID_INPUT, () -> categories.update(category, "Music", "x".repeat(251)));
        rejects(INVALID_INPUT, () -> venues.create("a", "Address", "Giza", 1));
        rejects(INVALID_INPUT, () -> venues.create("Hall", null, "Giza", 1));
        rejects(INVALID_INPUT, () -> venues.create("Hall", "Address", " ", 1));
        rejects(INVALID_INPUT, () -> venues.create("x".repeat(101), "Address", "Giza", 1));
        rejects(INVALID_INPUT, () -> venues.create("Hall", "x".repeat(201), "Giza", 1));
        rejects(INVALID_INPUT, () -> venues.create("Hall", "Address", "x".repeat(61), 1));
        rejects(CAPACITY, () -> venues.create("Hall", "Address", "Giza", 0));
        rejects(CAPACITY, () -> venues.update(venue, "Hall", "Address", "Giza", null));
        assertEquals("Education", categories.get(category).name());
        assertEquals("Main Hall", venues.get(venue).name());
    }

    @Test
    void eventValidationRejectsInvalidTimesFieldsAndCapacity() {
        rejects(INVALID_INPUT, () -> events.create(null));
        rejects(INVALID_INPUT, () -> events.create(schedule(null, END, 10)));
        rejects(INVALID_INPUT, () -> events.create(schedule(START, null, 10)));
        rejects(INVALID_INPUT, () -> events.create(schedule(NOW, END, 10)));
        rejects(INVALID_INPUT, () -> events.create(schedule(NOW.minusMinutes(1), END, 10)));
        rejects(INVALID_INPUT, () -> events.create(schedule(START, START, 10)));
        rejects(INVALID_INPUT, () -> events.create(schedule(END, START, 10)));
        rejects(INVALID_INPUT, () -> events.create(new Input(null, null, START, END, 5, venue, category)));
        rejects(INVALID_INPUT, () -> events.create(new Input("  ", null, START, END, 5, venue, category)));
        rejects(INVALID_INPUT, () -> events.create(new Input("x".repeat(121), null, START, END, 5, venue, category)));
        rejects(INVALID_INPUT, () -> events.create(new Input("Lab", "x".repeat(1001), START, END, 5, venue, category)));
        rejects(CAPACITY, () -> events.create(new Input("Lab", null, START, END, null, venue, category)));
        rejects(CAPACITY, () -> event(0));
        rejects(CAPACITY, () -> event(101));
        assertTrue(events.list().isEmpty());
        long id = event(100);
        rejects(INVALID_INPUT, () -> events.update(id, schedule(NOW, END, 10)));
        rejects(CAPACITY, () -> events.update(id, schedule(START, END, 101)));
        assertEquals(100, events.get(id).capacity());
    }

    @Test
    void schedulingAllowsAdjacencyAndOwnSlotButRejectsOtherOverlaps() {
        long first = event(30);
        rejects(SCHEDULE_CONFLICT, () -> events.create(schedule(START.minusMinutes(1), END.plusHours(1), 10)));
        var adjacent = events.create(schedule(END, END.plusHours(1), 20));
        var before = events.create(schedule(START.minusHours(1), START, 20));
        assertEquals(first, events.update(first, schedule(START, END, 40)).id());
        rejects(SCHEDULE_CONFLICT, () -> events.update(first, schedule(START, END.plusMinutes(1), 30)));
        assertEquals(END, events.get(first).end());
        assertEquals(40, events.get(first).capacity());
        events.cancel(adjacent.id());
        var replacement = events.create(schedule(END, END.plusHours(1), 10));
        assertNotEquals(adjacent.id(), replacement.id());
        assertEquals(START, before.end());
    }

    @Test
    void reschedulingRequiresCurrentConfirmedCountAndRechecksBookings() {
        long id = event(3);
        long first = links.register(id, attendee("Aya")).id();
        Input later = schedule(START.plusDays(1), END.plusDays(1), 3);
        rejects(CONFIRMATION_REQUIRED, () -> events.update(id, later));
        assertEquals(START, events.get(id).start());
        links.register(id, attendee("Noor"));
        rejects(CONFIRMATION_REQUIRED, () -> events.update(id, later, 1));
        assertEquals(later.start(), events.update(id, later, 2).start());
        assertEquals(later.start(), links.get(first).eventStart());
        rejects(CAPACITY, () -> events.update(id, schedule(later.start(), later.end(), 1)));
        links.cancel(first);
        assertEquals(1, events.update(id, schedule(later.start(), later.end(), 1)).capacity());
    }

    @Test
    void venueCannotShrinkBelowFutureOrRunningEventsButCanAfterEndOrCancellation() {
        long id = event(70);
        rejects(CAPACITY, () -> venues.update(venue, "Main Hall", "West Campus", "Cairo", 69));
        VenueService running = new VenueService(at(START));
        rejects(CAPACITY, () -> running.update(venue, "Main Hall", "West Campus", "Cairo", 69));
        assertEquals(100, venues.get(venue).capacity());
        assertEquals(70, running.update(venue, "Main Hall", "West Campus", "Cairo", 70).capacity());
        assertEquals(69, new VenueService(at(END)).update(venue, "Main Hall", "West Campus", "Cairo", 69).capacity());
        rejects(DELETE_RESTRICTED, () -> new VenueService(at(END)).delete(venue));
        assertEquals(70, events.get(id).capacity());
    }

    @Test
    void cancelledEventsDoNotSetVenueCapacityFloorButStillPreventParentDeletion() {
        events.cancel(event(100));
        assertEquals(20, venues.update(venue, "Main Hall", "West Campus", "Cairo", 20).capacity());
        rejects(DELETE_RESTRICTED, () -> venues.delete(venue));
        rejects(DELETE_RESTRICTED, () -> categories.delete(category));
    }

    @Test
    void reuseCancelledRegistrationAndRecheckLastSeatOnBothPaths() {
        long id = event(1);
        long sara = attendee("Sara");
        long amr = attendee("Amr");
        var first = links.register(id, sara);
        assertEquals(0, events.get(id).availableSeats());
        rejects(DUPLICATE, () -> links.register(id, sara));
        rejects(INVALID_STATE, () -> links.reactivate(first.id()));
        rejects(CAPACITY, () -> links.register(id, amr));

        RegistrationService later = new RegistrationService(at(NOW.plusMinutes(1)));
        var cancelled = later.cancel(first.id());
        assertEquals(first.registeredAt(), cancelled.registeredAt());
        assertEquals(NOW.plusMinutes(1), cancelled.cancelledAt());
        assertEquals(1, events.get(id).availableSeats());
        rejects(INVALID_STATE, () -> later.cancel(first.id()));
        var second = later.register(id, amr);
        rejects(CAPACITY, () -> later.reactivate(first.id()));
        rejects(CAPACITY, () -> later.register(id, sara));
        assertEquals(cancelled, later.get(first.id()));
        later.cancel(second.id());

        RegistrationService retry = new RegistrationService(at(NOW.plusMinutes(2)));
        var restored = retry.register(id, sara);
        assertEquals(first.id(), restored.id());
        assertEquals(NOW.plusMinutes(2), restored.registeredAt());
        assertNull(restored.cancelledAt());
        assertEquals(RegistrationStatus.CONFIRMED, restored.status());
        retry.cancel(restored.id());
        assertEquals(restored.id(), retry.reactivate(restored.id()).id());
        assertEquals(1, retry.listByAttendee(sara).size());
        assertEquals(1, events.get(id).confirmedCount());
    }

    @Test
    void eventCancellationPreservesHistoryAndBlocksAllFurtherBookings() {
        long event = event(4);
        long one = links.register(event, attendee("Nora")).id();
        long two = links.register(event, attendee("Ziad")).id();
        var prior = links.cancel(links.register(event, attendee("Tara")).id());
        LocalDateTime time = NOW.plusMinutes(10);
        var cancelled = new EventService(at(time)).cancel(event);
        assertEquals(EventStatus.CANCELLED, cancelled.status());
        assertEquals(0, cancelled.confirmedCount());
        assertEquals("Cancelled", events.get(event).displayStatus());
        assertEquals(time, links.get(one).cancelledAt());
        assertEquals(time, links.get(two).cancelledAt());
        assertEquals(prior, links.get(prior.id()));
        assertEquals(3, links.listByEvent(event).size());
        assertTrue(links.listByEvent(event).stream().allMatch(r -> r.status() == RegistrationStatus.CANCELLED));
        long person = attendee("Khaled");
        rejects(INVALID_STATE, () -> links.register(event, person));
        rejects(INVALID_STATE, () -> links.reactivate(one));
        rejects(INVALID_STATE, () -> events.cancel(event));
        rejects(INVALID_STATE, () -> events.update(event, schedule(START, END, 3)));
        rejects(DELETE_RESTRICTED, () -> links.delete(one));
        rejects(DELETE_RESTRICTED, () -> events.delete(event));
        assertNotEquals(event, event(4));
    }

    @Test
    void cancellationRollsBackEventAndFirstLinkWhenSecondTimestampIsInTheFuture() {
        long event = event(2);
        var first = links.register(event, attendee("Tarek"));
        var later = new RegistrationService(at(NOW.plusHours(2)));
        var second = later.register(event, attendee("Lina"));

        // The DAO orders links by registration time. Only the second link fails this clock check.
        var midway = new EventService(at(NOW.plusHours(1)));
        BusinessException failure = assertThrows(BusinessException.class, () -> midway.cancel(event));
        assertEquals(INVALID_STATE, failure.getCode());
        assertTrue(failure.getMessage().contains("registration time"));
        assertEquals(EventStatus.SCHEDULED, events.get(event).status());
        assertEquals(2, events.get(event).confirmedCount());
        assertEquals(first, links.get(first.id()));
        assertEquals(second, links.get(second.id()));
        assertEquals(EventStatus.CANCELLED, new EventService(at(NOW.plusHours(3))).cancel(event).status());
    }

    @Test
    void exactStartAndEndProtectHistoryFromChanges() {
        long event = event(3);
        long active = links.register(event, attendee("Nabil")).id();
        long cancelled = links.cancel(links.register(event, attendee("Ali")).id()).id();
        long other = attendee("Rana");
        assertEquals("Upcoming", new EventService(at(START.minusNanos(1))).get(event).displayStatus());
        for (LocalDateTime time : List.of(START, END.minusNanos(1), END, END.plusDays(1))) {
            EventService timedEvents = new EventService(at(time));
            RegistrationService timedLinks = new RegistrationService(at(time));
            assertEquals(time.isBefore(END) ? "Ongoing" : "Completed", timedEvents.get(event).displayStatus());
            rejects(INVALID_STATE, () -> timedEvents.update(event, schedule(START.plusDays(3), END.plusDays(3), 5)));
            rejects(INVALID_STATE, () -> timedEvents.cancel(event));
            rejects(INVALID_STATE, () -> timedLinks.register(event, other));
            rejects(INVALID_STATE, () -> timedLinks.cancel(active));
            rejects(INVALID_STATE, () -> timedLinks.reactivate(cancelled));
            rejects(DELETE_RESTRICTED, () -> timedLinks.delete(cancelled));
        }
        assertEquals(1, events.get(event).confirmedCount());
    }

    @Test
    void permanentDeletionChecksAllFiveRelationshipsAndTimeLimits() {
        long event = event(2);
        long person = attendee("Amal");
        long link = links.register(event, person).id();
        rejects(DELETE_RESTRICTED, () -> links.delete(link));
        rejects(DELETE_RESTRICTED, () -> people.delete(person));
        rejects(DELETE_RESTRICTED, () -> events.delete(event));
        links.cancel(link);
        rejects(DELETE_RESTRICTED, () -> events.delete(event));
        rejects(DELETE_RESTRICTED, () -> people.delete(person));
        links.delete(link);
        rejects(NOT_FOUND, () -> links.get(link));
        people.delete(person);
        assertTrue(people.list().isEmpty());
        rejects(DELETE_RESTRICTED, () -> venues.delete(venue));
        rejects(DELETE_RESTRICTED, () -> categories.delete(category));
        rejects(DELETE_RESTRICTED, () -> new EventService(at(START)).delete(event));
        rejects(DELETE_RESTRICTED, () -> new EventService(at(END)).delete(event));
        events.delete(event);
        long empty = event(2);
        events.cancel(empty);
        events.delete(empty);
        assertTrue(events.list().isEmpty());
        venues.delete(venue);
        categories.delete(category);
        assertTrue(venues.list().isEmpty());
        assertTrue(categories.list().isEmpty());
    }

    @Test
    void simultaneousRequestsForLastSeatHaveExactlyOneWinner() throws Exception {
        long event = event(2);
        links.register(event, attendee("Nora"));
        long one = attendee("Yara");
        long two = attendee("Nour");
        race("Last seat", CAPACITY, () -> new RegistrationService(clock).register(event, one),
                () -> new RegistrationService(clock).register(event, two));
        assertEquals(2, events.get(event).confirmedCount());
        assertEquals(0, events.get(event).availableSeats());
        assertEquals(2, links.listByEvent(event).size());
        assertEquals(1, links.listByAttendee(one).size() + links.listByAttendee(two).size());
    }

    @Test
    void simultaneousRequestsForSamePairCannotCreateTwoRegistrations() throws Exception {
        long event = event(3);
        long person = attendee("Nora");
        race("Duplicate pair", DUPLICATE, () -> new RegistrationService(clock).register(event, person),
                () -> new RegistrationService(clock).register(event, person));
        assertEquals(1, links.listByEvent(event).size());
        assertEquals(1, links.listByAttendee(person).size());
        assertEquals(2, events.get(event).availableSeats());
    }

    @Test
    void simultaneousReactivationAndNewBookingShareTheSameLock() throws Exception {
        long event = event(1);
        long cancelled = links.cancel(links.register(event, attendee("Hana")).id()).id();
        long other = attendee("Rana");
        race("Reactivation vs new booking", CAPACITY, () -> new RegistrationService(clock).reactivate(cancelled),
                () -> new RegistrationService(clock).register(event, other));
        assertEquals(1, events.get(event).confirmedCount());
        assertEquals(1, links.listByEvent(event).stream().filter(r -> r.status() == RegistrationStatus.CONFIRMED).count());
    }

    private static void race(String scenario, BusinessException.Code expectedRejection,
            Callable<RegistrationService.Details> first, Callable<RegistrationService.Details> second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> attempt(start, first, expectedRejection));
            var b = workers.submit(() -> attempt(start, second, expectedRejection));
            int successes = a.get(10, TimeUnit.SECONDS) + b.get(10, TimeUnit.SECONDS);
            assertEquals(1, successes);
            System.out.printf("%s: %d confirmed, %d rejected (%s)%n", scenario, successes, 2 - successes,
                    expectedRejection);
        }
    }

    private static int attempt(CyclicBarrier barrier, Callable<RegistrationService.Details> operation,
            BusinessException.Code expectedRejection) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            assertEquals(RegistrationStatus.CONFIRMED, operation.call().status());
            return 1;
        } catch (BusinessException failure) {
            assertEquals(expectedRejection, failure.getCode());
            return 0;
        }
    }

    @Test
    void unexpectedProviderFailureRetainsItsTypeAndLeavesExistingDataIntact() {
        long event = event(5);
        long person = attendee("Hassan");
        links.register(event, person);
        // Simulate inconsistent legacy data by deliberately bypassing the service once.
        Database.inTransaction(em -> {
            var existingEvent = new EventDAO(em).findById(event).orElseThrow();
            var existingPerson = new AttendeeDAO(em).findById(person).orElseThrow();
            new RegistrationDAO(em).create(new Registration(existingEvent, existingPerson, NOW));
            return null;
        });
        assertThrows(NonUniqueResultException.class, () -> links.register(event, person));
        assertEquals(2, links.listByEvent(event).size());
    }

    @Test
    void emptyDatabaseCanListEveryTypeBeforeItsFirstInsert() {
        Database.shutdown();
        file = directory.resolve("empty.odb");
        Database.initialize(file);
        assertTrue(events.list().isEmpty());
        assertTrue(links.list().isEmpty());
        assertTrue(categories.list().isEmpty());
        assertTrue(venues.list().isEmpty());
        assertTrue(people.list().isEmpty());
    }

    @Test
    void newBookingCannotReactivateWithoutConsentOrPassTheStartBoundary() {
        long id = event(2), a = attendee("Ada"), b = attendee("Yasmin");
        long record = links.registerNew(id, a).id();
        rejects(DUPLICATE, () -> links.registerNew(id, a));
        links.cancel(record);
        rejects(CONFIRMATION_REQUIRED, () -> links.registerNew(id, a));
        assertEquals(RegistrationStatus.CANCELLED, links.get(record).status());
        assertEquals(1, links.listByEvent(id).size());
        var atStart = new RegistrationService(at(START));
        rejects(INVALID_STATE, () -> atStart.registerNew(id, b));
        rejects(INVALID_STATE, () -> atStart.reactivate(record));
        rejects(DELETE_RESTRICTED, () -> atStart.delete(record));
        assertEquals(2, events.get(id).availableSeats());
    }

    @Test
    void availabilityChecksAdjacentMultiDayAndCancelledIntervalsInOneCatalog() {
        var reports = new com.eventra.service.ReportService(clock);
        var until = START.plusDays(2);
        var booked = events.create(schedule(START, until, 75));
        var other = venues.create("Main Hall", "North Campus", "Cairo", 30);
        var overlap = new com.eventra.service.ReportService.Availability(START.plusHours(3), until.plusDays(1), 31);
        assertTrue(reports.venues(overlap).isEmpty());
        assertEquals(other.id(), reports.venues(new com.eventra.service.ReportService.Availability(
                START, until, 30)).getFirst().id());
        assertEquals(venue, reports.venues(new com.eventra.service.ReportService.Availability(
                START.minusHours(1), START, 100)).getFirst().id());
        assertEquals(venue, reports.venues(new com.eventra.service.ReportService.Availability(
                until, until.plusHours(2), 100)).getFirst().id());
        rejects(SCHEDULE_CONFLICT, () -> events.create(schedule(overlap.start(), overlap.end(), 50)));
        events.cancel(booked.id());
        assertEquals(venue, reports.venues(overlap).getFirst().id());
        assertEquals(1, reports.venues(overlap).getFirst().total());
        assertEquals(1, reports.categories().getFirst().total());
        assertEquals(0, reports.categories().getFirst().upcoming());
        rejects(DELETE_RESTRICTED, () -> venues.delete(venue));
        rejects(DELETE_RESTRICTED, () -> categories.delete(category));
        events.create(schedule(overlap.start(), overlap.end(), 50));
    }

    @Test
    void minimumVenueCapacityTracksAllocationsNotBookings() {
        long original = event(80);
        links.register(original, attendee("Maya"));
        long next = events.create(schedule(END, END.plusHours(1), 60)).id();
        var larger = events.create(schedule(END.plusHours(1), END.plusHours(2), 100));
        events.cancel(larger.id());
        var error = assertThrows(BusinessException.class,
                () -> venues.update(venue, "Main Hall", "West Campus", "Cairo", 79));
        assertEquals(CAPACITY, error.getCode());
        assertTrue(error.getMessage().contains("80"));
        assertEquals(80, venues.update(venue, "Main Hall", "West Campus", "Cairo", 80).capacity());
        rejects(CAPACITY, () -> new VenueService(at(START)).update(venue, "Main Hall", "West Campus", "Cairo", 60));
        assertEquals(60, new VenueService(at(END)).update(venue, "Main Hall", "West Campus", "Cairo", 60).capacity());
        assertEquals(1, new VenueService(at(END.plusHours(1))).update(venue, "Main Hall", "West Campus", "Cairo", 1).capacity());
        assertEquals(80, events.get(original).capacity());
        assertEquals(60, events.get(next).capacity());
        assertEquals(1, events.get(original).confirmedCount());
    }

    @Test
    void catalogEditsKeepReferencesAndValidateNormalizedKeys() {
        var extra = categories.create(" Design ", null);
        assertNull(extra.description());
        rejects(DUPLICATE, () -> categories.create("  dEsIGN ", "Test"));
        rejects(INVALID_INPUT, () -> categories.update(extra.id(), "Design", "x".repeat(251)));
        assertEquals(250, categories.update(extra.id(), "Design", "x".repeat(250)).description().length());
        rejects(CAPACITY, () -> venues.create("Room", "Address", "Cairo", 0));
        var room = venues.create("Main Hall", "East Campus", "Cairo", 20);
        rejects(DUPLICATE, () -> venues.update(room.id(), " MAIN hall ", "west CAMPUS ", "CAIRO", 20));
        categories.delete(extra.id());
        venues.delete(room.id());
        long eventId = event(45);
        categories.update(category, "Research", "Projects");
        venues.update(venue, "Lecture Hall", "South Campus", "Giza", 70);
        var reports = new com.eventra.service.ReportService(clock);
        var related = reports.eventOccupancy(new com.eventra.report.ReportFilters.Events(
                null, category, venue, null, null));
        assertEquals(1, related.size());
        assertEquals(eventId, related.getFirst().eventId());
        assertEquals("Research", related.getFirst().categoryName());
        assertEquals("Lecture Hall", related.getFirst().venueName());
        assertEquals(category, events.get(eventId).categoryId());
        assertEquals(venue, events.get(eventId).venueId());
        assertEquals("Research", reports.dashboard().byCategory().getFirst().name());
        rejects(DELETE_RESTRICTED, () -> categories.delete(category));
        rejects(DELETE_RESTRICTED, () -> venues.delete(venue));
    }
}
