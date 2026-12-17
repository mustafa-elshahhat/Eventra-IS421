package com.eventra.util;

import static com.eventra.model.enums.RegistrationStatus.CANCELLED;
import static com.eventra.model.enums.RegistrationStatus.CONFIRMED;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.eventra.report.ReportData.*;
import com.eventra.report.ReportFilters.*;
import com.eventra.service.AttendeeService;
import com.eventra.service.CategoryService;
import com.eventra.service.EventService;
import com.eventra.service.RegistrationService;
import com.eventra.service.ReportService;
import com.eventra.service.ReportTotals;
import com.eventra.service.VenueService;

class ReportIntegrationTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2035, 2, 10, 12, 0);
    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
    private static final Clock CLOCK = at(NOW);

    private static Clock at(LocalDateTime time) {
        return Clock.fixed(time.atZone(CAIRO).toInstant(), ZoneOffset.UTC);
    }

    @TempDir
    Path directory;
    private Path file;

    @BeforeEach
    void open() {
        file = directory.resolve("reports.odb");
        Database.initialize(file);
    }

    @AfterEach
    void close() {
        Database.shutdown();
    }

    private final ReportService reports = new ReportService(CLOCK);

    @Test
    void emptyDatabase() {
        assertEquals(new Dashboard(NOW, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null,
                List.of(), List.of(), List.of()), reports.dashboard());
        assertEquals(List.of(), reports.eventOccupancy(Events.ALL));
        assertEquals(List.of(), reports.attendeeRegistrations(Registrations.ALL));
        assertEquals(List.of(), reports.categoryAnalysis(null, Dates.ALL));
        assertEquals(List.of(), reports.venueUtilization(null, Dates.ALL));
        assertEquals(List.of(), reports.searchAttendees("abc"));
        assertEquals(List.of(), reports.searchVenues("abc"));
        assertEquals(List.of(), reports.searchCategories("abc"));
    }

    private static final LocalDateTime FIRST = NOW.plusDays(1).toLocalDate().atStartOfDay();
    private static final LocalDateTime NEXT = FIRST.plusDays(1);
    private static final LocalDateTime CREATED = NOW.minusDays(9);
    private static final LocalDateTime SIGNUP = NOW.minusDays(5).toLocalDate().atStartOfDay();
    private static final List<String> NAMES = List.of("Amy", "Ben", "Cam", "Dan", "Eva", "Fay");
    private final EventService events = new EventService(at(CREATED));
    private final RegistrationService links = new RegistrationService(CLOCK);
    private final List<Booking> expected = new java.util.ArrayList<>();
    private long hallA, hallB, unused, tech, arts, empty;
    private long workshop, studio, quiet, live, past, cancelled;
    private List<Long> people;

    private void catalog() {
        var venues = new VenueService(at(CREATED));
        hallA = venues.create("Hall A", "Campus", "Cairo", 100).id();
        hallB = venues.create("Hall B", "Garden", "Giza", 50).id();
        unused = venues.create("Unused", "Campus", "Cairo", 60).id();
        var categories = new CategoryService();
        arts = categories.create("Arts", null).id();
        tech = categories.create("Tech", null).id();
        empty = categories.create("Unused", null).id();
        var attendees = new AttendeeService(at(CREATED));
        people = NAMES.stream().map(n -> attendees.create(n,
                n.toLowerCase(java.util.Locale.ROOT) + "@example.org", null).id()).toList();
    }

    private long event(String title, LocalDateTime start, int seats, long venue, long category) {
        return events.create(new EventService.Input(title, null, start, start.plusHours(1),
                seats, venue, category)).id();
    }

    private void book(long event, String title, int person, LocalDateTime time, boolean willCancel) {
        long id = new RegistrationService(at(time)).register(event, people.get(person)).id();
        String name = NAMES.get(person);
        expected.addFirst(new Booking(id, people.get(person), name,
                name.toLowerCase(java.util.Locale.ROOT) + "@example.org", event, title, time,
                willCancel ? CANCELLED : CONFIRMED, willCancel ? NOW : null));
    }

    private void sample() {
        catalog();
        workshop = event("Workshop", FIRST, 5, hallA, tech);
        studio = event("Studio", FIRST.plusHours(10), 5, hallA, tech);
        quiet = event("Quiet", NEXT, 10, hallB, arts);
        live = event("Live", NOW, 8, hallA, tech);
        past = event("Past", NOW.minusHours(1), 12, hallB, arts);
        cancelled = event("Closed", FIRST.plusHours(4), 7, hallB, arts);

        book(past, "Past", 0, SIGNUP, false);
        book(past, "Past", 1, SIGNUP, false);
        book(live, "Live", 0, SIGNUP.plusMinutes(1), false);
        for (int i = 0; i < 5; i++) {
            book(studio, "Studio", i, SIGNUP.plusHours(1), false);
            book(workshop, "Workshop", i, SIGNUP.plusHours(1), i == 4);
        }
        links.cancel(expected.getFirst().id());
        book(cancelled, "Closed", 0, SIGNUP.plusDays(1), true);
        new EventService(CLOCK).cancel(cancelled);
    }

    private Occupancy row(long id, String title, boolean inHallA, LocalDateTime start,
            int seats, int confirmed, int cancelledCount, int free, double percent, String status) {
        return new Occupancy(id, title, inHallA ? "Tech" : "Arts", inHallA ? "Hall A" : "Hall B",
                start, start.plusHours(1), seats, confirmed, cancelledCount, free, percent, status);
    }

    private List<Occupancy> upcoming() {
        return List.of(row(workshop, "Workshop", true, FIRST, 5, 4, 1, 1, 80, "Upcoming"),
                row(studio, "Studio", true, FIRST.plusHours(10), 5, 5, 0, 0, 100, "Upcoming"),
                row(quiet, "Quiet", false, NEXT, 10, 0, 0, 10, 0, "Upcoming"));
    }

    @Test
    void allMetricsAndListsSurviveReopen() {
        sample();
        Dashboard reference = new Dashboard(NOW, 5, 3, 6, 9, 20, 11, 45, 1, 1, FIRST, NEXT,
                upcoming(), expected.subList(0, 3),
                List.of(new CategoryCount(tech, "Tech", 2), new CategoryCount(arts, "Arts", 1)));
        Dashboard result = reports.dashboard();
        assertEquals(reference, result);
        assertThrows(UnsupportedOperationException.class, () -> result.upcomingEvents().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.byCategory().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.recentRegistrations().clear());
        assertEquals(new Dashboard(NOW, 5, 3, 6, 9, 20, 11, 45, 1, 1, FIRST, NEXT,
                upcoming().subList(0, 1), expected.subList(0, 1), reference.byCategory()), reports.dashboard(1, 1));
        Database.shutdown();
        assertEquals(reference, result);
        Database.initialize(file);
        assertEquals(reference, reports.dashboard());
    }

    @Test
    void allFourReportsMatchManualTotalsAndKeepEmptyRows() {
        sample();
        var future = upcoming();
        assertEquals(List.of(
                row(past, "Past", false, NOW.minusHours(1), 12, 2, 0, 10, 100.0 / 6, "Completed"),
                row(live, "Live", true, NOW, 8, 1, 0, 7, 12.5, "Ongoing"),
                future.get(0), row(cancelled, "Closed", false, FIRST.plusHours(4), 7, 0, 1, 7, 0, "Cancelled"),
                future.get(1), future.get(2)), reports.eventOccupancy(Events.ALL));
        assertEquals(expected, reports.attendeeRegistrations(Registrations.ALL));
        assertEquals(List.of(new VenueUsage(hallA, "Hall A", "Cairo", 100, 3, 2, 1, 0, 0),
                new VenueUsage(hallB, "Hall B", "Giza", 50, 3, 1, 0, 1, 1),
                new VenueUsage(unused, "Unused", "Cairo", 60, 0, 0, 0, 0, 0)),
                reports.venueUtilization(null, Dates.ALL));
        assertEquals(List.of(new CategoryAnalysis(arts, "Arts", 2, 1, 2, 11),
                new CategoryAnalysis(tech, "Tech", 3, 2, 10, 6),
                new CategoryAnalysis(empty, "Unused", 0, 0, 0, 0)), reports.categoryAnalysis(null, Dates.ALL));
    }

    @Test
    void combinedFiltersAndInclusiveCairoDays() {
        sample();
        Dates day = new Dates(FIRST.toLocalDate(), FIRST.toLocalDate());
        assertEquals(List.of(upcoming().getFirst()), reports.eventOccupancy(
                new Events("  rKsH ", tech, hallA, day, DisplayStatus.UPCOMING)));
        assertTrue(reports.eventOccupancy(new Events("work", arts, hallA, day, null)).isEmpty());
        assertTrue(reports.eventOccupancy(new Events("work", tech, hallB, day, null)).isEmpty());
        assertEquals(upcoming().subList(0, 2),
                reports.eventOccupancy(new Events(null, null, null, day, DisplayStatus.UPCOMING)));
        assertEquals(List.of(upcoming().getLast()), reports.eventOccupancy(
                new Events(null, null, null, new Dates(NEXT.toLocalDate(), null), null)));
        assertEquals(List.of(past, live), reports.eventOccupancy(
                new Events(null, null, null, new Dates(null, NOW.toLocalDate()), null)).stream()
                .map(Occupancy::eventId).toList());
        assertEquals(List.of(new CategoryAnalysis(tech, "Tech", 2, 2, 9, 5)),
                reports.categoryAnalysis("eC", day));
        assertEquals(List.of(new VenueUsage(hallB, "Hall B", "Giza", 50, 1, 0, 0, 0, 1)),
                reports.venueUtilization("iZa", day));
        var registered = new Dates(SIGNUP.toLocalDate(), SIGNUP.toLocalDate());
        assertEquals(expected.subList(1, 14), reports.attendeeRegistrations(
                new Registrations(null, null, null, registered)));
        assertEquals(List.of(expected.get(1)), reports.attendeeRegistrations(
                new Registrations(people.get(4), workshop, CANCELLED, registered)));
        assertTrue(reports.attendeeRegistrations(
                new Registrations(people.get(4), workshop, CONFIRMED, registered)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new Dates(NEXT.toLocalDate(), FIRST.toLocalDate()));
    }

    @Test
    void displayFiltersAtExactStartAndEnd() {
        sample();
        assertEquals(upcoming(), reports.eventOccupancy(Events.UPCOMING));
        assertEquals(live, only(DisplayStatus.ONGOING).eventId());
        assertEquals(past, only(DisplayStatus.COMPLETED).eventId());
        assertEquals(cancelled, only(DisplayStatus.CANCELLED).eventId());
    }

    private Occupancy only(DisplayStatus status) {
        var rows = reports.eventOccupancy(new Events(null, null, null, null, status));
        assertEquals(1, rows.size());
        return rows.getFirst();
    }

    @Test
    void literalSearchAndTieBreakers() {
        catalog();
        var first = event("100%_Fun", FIRST, 2, hallA, tech);
        var second = event("Fun", FIRST, 2, hallB, arts);
        assertEquals(List.of(first, second), reports.eventOccupancy(new Events("fun", null, null, null, null))
                .stream().map(Occupancy::eventId).toList());
        assertEquals(List.of(first), reports.eventOccupancy(new Events("%_", null, null, null, null))
                .stream().map(Occupancy::eventId).toList());
        assertTrue(reports.eventOccupancy(new Events("' OR 1=1", null, null, null, null)).isEmpty());
        assertEquals(people.get(0), reports.searchAttendees("  AMY ").getFirst().id());
        assertEquals(people.get(1), reports.searchAttendees("EN@EX").getFirst().id());
        assertEquals(6, reports.searchAttendees(" ").size());
        assertEquals(List.of(hallA, unused), reports.searchVenues("CAI").stream()
                .map(VenueMatch::id).toList());
        assertEquals(hallB, reports.searchVenues("all b").getFirst().id());
        assertEquals(tech, reports.searchCategories("TEC").getFirst().id());
        assertEquals(List.of(new CategoryCount(arts, "Arts", 1), new CategoryCount(tech, "Tech", 1)),
                reports.dashboard().byCategory());
    }

    @Test
    void refreshAfterChangesReactivationAndDeletion() {
        catalog();
        long id = event("Changing", FIRST, 5, hallA, tech);
        var current = new EventService(at(NOW.plusHours(1)));
        assertEquals(5, reports.dashboard().availableSeats());
        for (int i = 0; i < 3; i++) {
            links.register(id, people.get(i));
        }
        assertEquals(0, reports.dashboard().nearlyFull());
        long fourth = links.register(id, people.get(3)).id();
        assertEquals(1, reports.dashboard().nearlyFull());
        long fifth = links.register(id, people.get(4)).id();
        assertEquals(1, reports.dashboard().fullyBooked());
        assertEquals(0, reports.dashboard().nearlyFull());
        links.cancel(fifth);
        assertEquals(1, reports.dashboard().availableSeats());
        var later = new RegistrationService(at(NOW.plusHours(1)));
        later.reactivate(fifth);
        var after = new ReportService(at(NOW.plusHours(1))).dashboard();
        assertEquals(1, after.fullyBooked());
        assertEquals(new Booking(fifth, people.get(4), "Eva", "eva@example.org", id,
                "Changing", NOW.plusHours(1), CONFIRMED, null), after.recentRegistrations().getFirst());
        assertEquals(5, reports.attendeeRegistrations(Registrations.ALL).size());
        current.update(id, new EventService.Input("Updated", null, FIRST, FIRST.plusHours(1), 6, hallA, arts));
        var changed = reports.dashboard();
        assertEquals(1, changed.nearlyFull());
        assertEquals(0, changed.fullyBooked());
        assertEquals(100.0 * 5 / 6, changed.occupancyPercentage());
        assertEquals(List.of(new CategoryCount(arts, "Arts", 1)), changed.byCategory());
        assertEquals("Updated", changed.upcomingEvents().getFirst().title());
        later.cancel(fourth);
        later.delete(fourth);
        assertEquals(4, reports.attendeeRegistrations(Registrations.ALL).size());
        for (var booking : reports.attendeeRegistrations(Registrations.ALL)) {
            later.cancel(booking.id());
            later.delete(booking.id());
        }
        current.delete(id);
        assertEquals(new Dashboard(NOW, 0, 0, 6, 0, 0, 0, 0, 0, 0, null, null,
                List.of(), List.of(), List.of()), reports.dashboard());
    }

    @Test
    void cancellationRefreshesAllReportsEvenWhenNoActiveEventsRemain() {
        catalog();
        long id = event("To cancel", FIRST, 2, hallA, tech);
        long booking = links.register(id, people.get(0)).id();
        assertEquals(50, reports.dashboard().occupancyPercentage());
        new EventService(CLOCK).cancel(id);
        var history = List.of(new Booking(booking, people.get(0), "Amy", "amy@example.org", id,
                "To cancel", NOW, CANCELLED, NOW));
        assertEquals(new Dashboard(NOW, 0, 0, 6, 0, 0, 0, 0, 0, 0, null, null,
                List.of(), history, List.of()), reports.dashboard());
        assertEquals(history, reports.attendeeRegistrations(Registrations.ALL));
        assertEquals(row(id, "To cancel", true, FIRST, 2, 0, 1, 2, 0, "Cancelled"),
                only(DisplayStatus.CANCELLED));
        assertEquals(List.of(new CategoryAnalysis(tech, "Tech", 0, 0, 0, 0)),
                reports.categoryAnalysis("Tech", Dates.ALL));
        assertEquals(List.of(new VenueUsage(hallA, "Hall A", "Cairo", 100, 1, 0, 0, 0, 1)),
                reports.venueUtilization("Hall A", Dates.ALL));
    }

    @Test
    void oneInstantPerRefreshAndPreviewLimitDoesNotTruncateMetrics() {
        catalog();
        for (int i = 1; i <= 5; i++) {
            event("Session " + i, NOW.plusHours(i), 10, hallA, tech);
        }
        var source = new Clock() {
            int reads;

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return CLOCK.withZone(zone);
            }

            @Override
            public java.time.Instant instant() {
                return CLOCK.instant().plusSeconds(3600L * reads++);
            }
        };
        var service = new ReportService(source);
        var first = service.dashboard();
        assertEquals(1, source.reads);
        assertEquals(NOW, first.asOf());
        assertEquals(5, first.upcomingCount());
        assertEquals(50, first.availableSeats());
        assertEquals(4, first.upcomingEvents().size());
        assertEquals(0, first.confirmed());
        assertEquals(0, first.occupancyPercentage());
        assertEquals(List.of(new CategoryCount(tech, "Tech", 5)), first.byCategory());
        var second = service.dashboard();
        assertEquals(2, source.reads);
        assertEquals(NOW.plusHours(1), second.asOf());
        assertEquals(4, second.upcomingCount());
        assertEquals("Session 2", second.upcomingEvents().getFirst().title());
        assertThrows(IllegalArgumentException.class, () -> service.dashboard(0, 3));
        assertThrows(IllegalArgumentException.class, () -> service.dashboard(1, -1));
    }

    @Test
    void fractionalAverageAndEndOfDay() {
        catalog();
        var day = new Dates(FIRST.toLocalDate(), FIRST.toLocalDate());
        var late = NEXT.minusSeconds(1);
        event("Evening!", late, 11, hallA, tech);
        event("Earlier", FIRST, 10, hallA, tech);
        event("Tomorrow", NEXT, 20, hallB, tech);
        assertEquals(List.of(new CategoryAnalysis(tech, "Tech", 2, 2, 0, 10.5)),
                reports.categoryAnalysis("tech", day));
        assertEquals(List.of(late), reports.eventOccupancy(new Events("!", null, null, day, null))
                .stream().map(Occupancy::start).toList());
        assertEquals(List.of(new VenueUsage(hallB, "Hall B", "Giza", 50, 0, 0, 0, 0, 0)),
                reports.venueUtilization("giza", day));
    }

    @Test
    void weightedReportMatchesDashboardAndRetainsClosedHistory() {
        sample();
        var rows = reports.eventOccupancy(Events.UPCOMING);
        var seats = ReportTotals.occupancy(rows);
        assertEquals(List.of(4L, 5L, 0L), rows.stream().map(Occupancy::confirmed).toList());
        assertEquals(List.of(5, 5, 10), rows.stream().map(Occupancy::capacity).toList());
        assertEquals(new ReportTotals.Seats(3, 20, 9), seats);
        assertEquals(11, seats.available());
        assertEquals(45.0, seats.percentage());
        assertEquals(reports.dashboard().occupancyPercentage(), seats.percentage());
        assertEquals(new ReportTotals.Seats(6, 40, 12), ReportTotals.occupancy(reports.eventOccupancy(Events.ALL)));
        var closed = ReportTotals.occupancy(reports.eventOccupancy(
                new Events(null, null, null, null, DisplayStatus.CANCELLED)));
        assertEquals(new ReportTotals.Seats(1, 0, 0), closed);
        assertEquals(0, closed.percentage());
        assertEquals(0, ReportTotals.occupancy(List.of()).percentage());
    }

    @Test
    void summariesPreserveZeroGroupsAndSeparateHistoricalFromScheduled() {
        sample();
        assertEquals(new ReportTotals.Venues(3, 2, 1, 6, 1, 3),
                ReportTotals.venues(reports.venueUtilization(null, Dates.ALL)));
        assertEquals(new ReportTotals.Categories(3, 5, 3, 12, 3),
                ReportTotals.categories(reports.categoryAnalysis(null, Dates.ALL)));
        var date = FIRST.toLocalDate();
        var onDay = new Dates(date, date);
        assertEquals(new ReportTotals.Venues(3, 1, 2, 3, 1, 2),
                ReportTotals.venues(reports.venueUtilization(null, onDay)));
        assertEquals(new ReportTotals.Categories(3, 2, 2, 9, 2),
                ReportTotals.categories(reports.categoryAnalysis(null, onDay)));
    }

    @Test
    void joinedRegistrationReportUsesCurrentLinkDateAndPersistentIdentity() {
        sample();
        assertEquals(new ReportTotals.Signups(14, 12, 2, 5),
                ReportTotals.registrations(reports.attendeeRegistrations(Registrations.ALL, "").rows()));
        var filter = new Registrations(null, workshop, CANCELLED, new Dates(null, SIGNUP.toLocalDate()));
        var row = reports.attendeeRegistrations(filter, "EVA@EXAMPLE").rows().getFirst();
        assertEquals(FIRST, row.event().start());
        assertEquals(SIGNUP.plusHours(1), row.booking().registeredAt());
        var service = new RegistrationService(at(NOW.plusMinutes(10)));
        service.reactivate(row.booking().id());
        assertTrue(reports.attendeeRegistrations(filter, "Eva").rows().isEmpty());
        var current = reports.attendeeRegistrations(new Registrations(null, workshop, CONFIRMED,
                new Dates(NOW.toLocalDate(), null)), "eva").rows();
        assertEquals(1, current.size());
        assertEquals(row.booking().id(), current.getFirst().booking().id());
        assertEquals(NOW.plusMinutes(10), current.getFirst().booking().registeredAt());
        assertEquals(new ReportTotals.Signups(14, 13, 1, 5),
                ReportTotals.registrations(reports.attendeeRegistrations(Registrations.ALL, null).rows()));
    }
}
