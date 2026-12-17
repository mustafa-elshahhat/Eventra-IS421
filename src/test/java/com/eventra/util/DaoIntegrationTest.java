package com.eventra.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.NonUniqueResultException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.eventra.dao.AttendeeDAO;
import com.eventra.dao.CategoryDAO;
import com.eventra.dao.EventDAO;
import com.eventra.dao.RegistrationDAO;
import com.eventra.dao.VenueDAO;
import com.eventra.model.Attendee;
import com.eventra.model.Category;
import com.eventra.model.Event;
import com.eventra.model.Registration;
import com.eventra.model.Venue;
import com.eventra.model.enums.EventStatus;
import com.eventra.model.enums.RegistrationStatus;

class DaoIntegrationTest {
    @TempDir
    Path directory;
    private Path file;
    private EntityManagerFactory factory;

    private final LocalDateTime start = LocalDateTime.of(2035, 5, 10, 10, 0);
    private final LocalDateTime end = start.plusHours(2);
    private final Venue venue = new Venue("West Hall", "Main Campus", "Cairo", 100);
    private final Category category = new Category("Technology", null);
    private final Event event = new Event("Workshop", null, start, end, 30, venue, category);
    private final Attendee attendee = new Attendee("Sara Ali", " Sara@Example.org ", null);
    private final Registration registration = new Registration(event, attendee);

    @BeforeEach
    void open() {
        file = directory.resolve("dao-test.odb");
        Database.initialize(file);
        factory = Database.withEntityManager(EntityManager::getEntityManagerFactory);
    }

    @AfterEach
    void close() throws IOException {
        Database.shutdown();
        assertFalse(factory.isOpen());
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE);
                var lock = channel.tryLock()) {
            assertNotNull(lock);
        }
    }

    private void createGraph() {
        EntityManager writer = Database.inTransaction(em -> {
            new VenueDAO(em).create(venue);
            new CategoryDAO(em).create(category);
            new EventDAO(em).create(event);
            new AttendeeDAO(em).create(attendee);
            new RegistrationDAO(em).create(registration);
            assertTrue(em.getTransaction().isActive());
            assertTrue(em.contains(event));
            assertTrue(em.contains(registration));
            return em;
        });
        assertFalse(writer.isOpen());
        assertNotNull(venue.getId());
        assertNotNull(category.getId());
        assertNotNull(event.getId());
        assertNotNull(attendee.getId());
        assertNotNull(registration.getId());
    }

    @Test
    void fiveDaosShareOneTransactionAndDataSurvivesReopening() {
        createGraph();
        Database.shutdown();
        assertFalse(factory.isOpen());
        Database.initialize(file);
        factory = Database.withEntityManager(EntityManager::getEntityManagerFactory);
        Database.withEntityManager(em -> {
            Event saved = new EventDAO(em).findById(event.getId()).orElseThrow();
            Registration link = new RegistrationDAO(em).findById(registration.getId()).orElseThrow();
            assertSame(saved, link.getEvent());
            assertSame(new AttendeeDAO(em).findById(attendee.getId()).orElseThrow(), link.getAttendee());
            assertSame(new VenueDAO(em).findById(venue.getId()).orElseThrow(), saved.getVenue());
            assertSame(new CategoryDAO(em).findById(category.getId()).orElseThrow(), saved.getCategory());
            assertEquals(List.of(saved), new EventDAO(em).findAll());
            assertEquals(List.of(link), new RegistrationDAO(em).findAll());
            assertEquals(List.of(saved.getCategory()), new CategoryDAO(em).findAll());
            assertEquals(List.of(saved.getVenue()), new VenueDAO(em).findAll());
            assertEquals(List.of(link.getAttendee()), new AttendeeDAO(em).findAll());
            return null;
        });
    }

    @Test
    void missingRecordsReturnEmptyResults() {
        Database.withEntityManager(em -> {
            VenueDAO venues = new VenueDAO(em);
            CategoryDAO categories = new CategoryDAO(em);
            AttendeeDAO people = new AttendeeDAO(em);
            EventDAO events = new EventDAO(em);
            RegistrationDAO links = new RegistrationDAO(em);
            assertTrue(venues.findById(99).isEmpty());
            assertTrue(categories.findById(99).isEmpty());
            assertTrue(people.findById(99).isEmpty());
            assertTrue(events.findById(99).isEmpty());
            assertTrue(links.findById(99).isEmpty());
            assertTrue(venues.findAll().isEmpty());
            assertTrue(categories.findAll().isEmpty());
            assertTrue(people.findAll().isEmpty());
            assertTrue(events.findAll().isEmpty());
            assertTrue(links.findAll().isEmpty());
            assertTrue(events.findByCategory(99).isEmpty());
            assertTrue(events.findByVenue(99).isEmpty());
            assertTrue(links.findByEvent(99).isEmpty());
            assertTrue(links.findByAttendee(99).isEmpty());
            assertTrue(links.findByEventAndAttendee(99, 99).isEmpty());
            assertTrue(links.findConfirmedByEvent(99).isEmpty());
            assertEquals(0, links.countConfirmedByEvent(99));
            assertTrue(people.findByEmail("missing@example.org").isEmpty());
            assertTrue(categories.findByName("Missing").isEmpty());
            return null;
        });
    }

    @Test
    void changesToAllFiveManagedObjectsAreVisibleToAFreshManager() {
        createGraph();
        Database.inTransaction(em -> {
            new EventDAO(em).findById(event.getId()).orElseThrow().setTitle("New workshop");
            new AttendeeDAO(em).findById(attendee.getId()).orElseThrow().setFullName("Sara Hassan");
            new RegistrationDAO(em).findById(registration.getId()).orElseThrow()
                    .setStatus(RegistrationStatus.CANCELLED);
            new CategoryDAO(em).findById(category.getId()).orElseThrow().setName("Design");
            new VenueDAO(em).findById(venue.getId()).orElseThrow().setCapacity(150);
            return null;
        });
        Database.withEntityManager(em -> {
            assertEquals("New workshop", new EventDAO(em).findById(event.getId()).orElseThrow().getTitle());
            assertEquals("Sara Hassan", new AttendeeDAO(em).findById(attendee.getId()).orElseThrow().getFullName());
            assertEquals(RegistrationStatus.CANCELLED,
                    new RegistrationDAO(em).findById(registration.getId()).orElseThrow().getStatus());
            assertEquals("Design", new CategoryDAO(em).findById(category.getId()).orElseThrow().getName());
            assertEquals(150, new VenueDAO(em).findById(venue.getId()).orElseThrow().getCapacity());
            return null;
        });
    }

    @Test
    void uniquenessUsesNormalizedValuesAndExcludesOnlyTheEditedRecord() {
        createGraph();
        Database.withEntityManager(em -> {
            AttendeeDAO people = new AttendeeDAO(em);
            CategoryDAO categories = new CategoryDAO(em);
            VenueDAO venues = new VenueDAO(em);
            String email = "  SARA@example.org ";
            assertEquals(attendee.getId(), people.findByEmail(email).orElseThrow().getId());
            assertTrue(people.emailExists(email, null));
            assertTrue(people.emailExists(email, attendee.getId() + 1));
            assertFalse(people.emailExists(email, attendee.getId()));
            assertFalse(people.emailExists("new@example.org", null));
            String name = " TeCHNOlogy ";
            assertEquals(category.getId(), categories.findByName(name).orElseThrow().getId());
            assertTrue(categories.nameExists(name, null));
            assertTrue(categories.nameExists(name, category.getId() + 1));
            assertFalse(categories.nameExists(name, category.getId()));
            assertFalse(categories.nameExists("Travel", null));
            assertTrue(categories.findByName("x' OR 'x'='x").isEmpty());
            assertTrue(venues.exists(" WEST hall ", " Main campus ", " CAIRO ", null));
            assertFalse(venues.exists("West hall", "Main Campus", "Cairo", venue.getId()));
            assertTrue(venues.exists("West hall", "Main Campus", "Cairo", venue.getId() + 1));
            assertFalse(venues.exists("West hall", "Main Campus", "Giza", null));
            assertFalse(venues.exists("West hall", "North Campus", "Cairo", null));
            assertFalse(venues.exists("East hall", "Main Campus", "Cairo", null));
            return null;
        });
    }

    @Test
    void conflictsIgnoreTheEditedEventOtherVenuesCancelledEventsAndTouchingEdges() {
        createGraph();
        Database.inTransaction(em -> {
            Event saved = new EventDAO(em).findById(event.getId()).orElseThrow();
            Event cancelled = new Event("Cancelled", null, end, end.plusHours(1), 20,
                    saved.getVenue(), saved.getCategory());
            cancelled.setStatus(EventStatus.CANCELLED);
            new EventDAO(em).create(cancelled);
            return null;
        });
        Database.withEntityManager(em -> {
            EventDAO events = new EventDAO(em);
            long id = venue.getId();
            assertTrue(events.hasVenueConflict(id, start, end, null));
            assertTrue(events.hasVenueConflict(id, start.minusHours(1), end.plusHours(1), null));
            assertTrue(events.hasVenueConflict(id, start.plusMinutes(5), end.minusMinutes(5), null));
            assertTrue(events.hasVenueConflict(id, start.minusHours(1), start.plusMinutes(1), null));
            assertTrue(events.hasVenueConflict(id, end.minusMinutes(1), end.plusHours(1), null));
            assertFalse(events.hasVenueConflict(id, start.minusHours(1), start, null));
            assertFalse(events.hasVenueConflict(id, end, end.plusHours(1), null));
            assertFalse(events.hasVenueConflict(id, start, end, event.getId()));
            assertTrue(events.hasVenueConflict(id, start, end, event.getId() + 1));
            assertFalse(events.hasVenueConflict(id + 1, start, end, null));
            return null;
        });
    }

    @Test
    void linkedRecordsCannotBeDeletedEvenWhenCancelled() {
        event.setStatus(EventStatus.CANCELLED);
        registration.setStatus(RegistrationStatus.CANCELLED);
        createGraph();
        Database.inTransaction(em -> {
            EventDAO events = new EventDAO(em);
            VenueDAO venues = new VenueDAO(em);
            CategoryDAO categories = new CategoryDAO(em);
            AttendeeDAO people = new AttendeeDAO(em);
            Registration link = new RegistrationDAO(em).findById(registration.getId()).orElseThrow();
            Event saved = link.getEvent();
            assertTrue(events.hasRegistrations(event.getId()));
            assertTrue(people.hasRegistrations(attendee.getId()));
            assertTrue(venues.hasEvents(venue.getId()));
            assertTrue(categories.hasEvents(category.getId()));
            assertThrows(IllegalStateException.class, () -> events.delete(saved));
            assertThrows(IllegalStateException.class, () -> people.delete(link.getAttendee()));
            assertThrows(IllegalStateException.class, () -> venues.delete(saved.getVenue()));
            assertThrows(IllegalStateException.class, () -> categories.delete(saved.getCategory()));
            assertEquals(List.of(link), saved.getRegistrations());
            assertEquals(List.of(saved), saved.getVenue().getEvents());
            return null;
        });
    }

    @Test
    void deletingChildrenUpdatesLoadedCollectionsAndKeepsParentsUntilExplicitlyDeleted() {
        createGraph();
        Database.inTransaction(em -> {
            RegistrationDAO links = new RegistrationDAO(em);
            Registration managed = links.findById(registration.getId()).orElseThrow();
            Event saved = managed.getEvent();
            Attendee person = managed.getAttendee();
            assertEquals(List.of(managed), saved.getRegistrations());
            assertEquals(List.of(managed), person.getRegistrations());
            links.delete(managed);
            assertTrue(saved.getRegistrations().isEmpty());
            assertTrue(person.getRegistrations().isEmpty());
            assertTrue(em.contains(saved));
            assertTrue(em.contains(person));
            return null;
        });
        Database.inTransaction(em -> {
            EventDAO events = new EventDAO(em);
            AttendeeDAO people = new AttendeeDAO(em);
            assertTrue(new RegistrationDAO(em).findById(registration.getId()).isEmpty());
            Event saved = events.findById(event.getId()).orElseThrow();
            assertTrue(saved.getRegistrations().isEmpty());
            assertTrue(people.findById(attendee.getId()).orElseThrow().getRegistrations().isEmpty());
            assertFalse(events.hasRegistrations(event.getId()));
            assertFalse(people.hasRegistrations(attendee.getId()));
            Venue hall = saved.getVenue();
            Category type = saved.getCategory();
            assertEquals(List.of(saved), hall.getEvents());
            assertEquals(List.of(saved), type.getEvents());
            events.delete(saved);
            assertTrue(hall.getEvents().isEmpty());
            assertTrue(type.getEvents().isEmpty());
            assertTrue(em.contains(hall));
            assertTrue(em.contains(type));
            return null;
        });
        Database.inTransaction(em -> {
            VenueDAO venues = new VenueDAO(em);
            CategoryDAO categories = new CategoryDAO(em);
            AttendeeDAO people = new AttendeeDAO(em);
            assertTrue(new EventDAO(em).findById(event.getId()).isEmpty());
            Venue hall = venues.findById(venue.getId()).orElseThrow();
            Category type = categories.findById(category.getId()).orElseThrow();
            assertTrue(hall.getEvents().isEmpty());
            assertTrue(type.getEvents().isEmpty());
            assertFalse(venues.hasEvents(venue.getId()));
            assertFalse(categories.hasEvents(category.getId()));
            venues.delete(hall);
            categories.delete(type);
            people.delete(people.findById(attendee.getId()).orElseThrow());
            return null;
        });
        Database.withEntityManager(em -> {
            assertTrue(new VenueDAO(em).findById(venue.getId()).isEmpty());
            assertTrue(new CategoryDAO(em).findById(category.getId()).isEmpty());
            assertTrue(new AttendeeDAO(em).findById(attendee.getId()).isEmpty());
            return null;
        });
    }

    @Test
    void relationshipChecksSeePendingDeletesInTheSameTransaction() {
        createGraph();
        Database.inTransaction(em -> {
            RegistrationDAO links = new RegistrationDAO(em);
            EventDAO events = new EventDAO(em);
            Registration link = links.findById(registration.getId()).orElseThrow();
            Event saved = link.getEvent();
            links.delete(link);
            assertFalse(events.hasRegistrations(event.getId()));
            assertEquals(0, links.countConfirmedByEvent(event.getId()));
            events.delete(saved);
            assertFalse(new VenueDAO(em).hasEvents(venue.getId()));
            assertFalse(new CategoryDAO(em).hasEvents(category.getId()));
            return null;
        });
    }

    @Test
    void queriesSeePendingInsertsAndChangesInTheSameTransaction() {
        createGraph();
        Database.inTransaction(em -> {
            AttendeeDAO people = new AttendeeDAO(em);
            RegistrationDAO links = new RegistrationDAO(em);
            Attendee second = new Attendee("Mona Ali", "mona@example.org", null);
            people.create(second);
            assertTrue(people.emailExists(second.getEmail(), null));
            Event saved = new EventDAO(em).findById(event.getId()).orElseThrow();
            links.create(new Registration(saved, second));
            assertEquals(2, links.countConfirmedByEvent(event.getId()));
            links.findById(registration.getId()).orElseThrow().setStatus(RegistrationStatus.CANCELLED);
            assertEquals(1, links.countConfirmedByEvent(event.getId()));
            return null;
        });
    }

    @Test
    void mixedWriteRollbackRestoresDeletedLinkAndUpdatedEventAndDiscardsInsert() {
        createGraph();
        Attendee added = new Attendee("Alaa Ali", "alaa@example.org", null);
        RuntimeException forced = new RuntimeException("Roll back all three operations");
        RuntimeException failure = assertThrows(RuntimeException.class, () ->
                Database.inTransaction(em -> {
                    new AttendeeDAO(em).create(added);
                    Event saved = new EventDAO(em).findById(event.getId()).orElseThrow();
                    saved.setTitle("Pending edit");
                    RegistrationDAO links = new RegistrationDAO(em);
                    links.delete(links.findById(registration.getId()).orElseThrow());
                    em.flush();
                    assertNotNull(added.getId());
                    assertEquals("Pending edit", saved.getTitle());
                    assertEquals(0, links.countConfirmedByEvent(event.getId()));
                    assertTrue(saved.getRegistrations().isEmpty());
                    throw forced;
                }));
        assertSame(forced, failure);
        assertEquals(0, failure.getSuppressed().length);
        Database.withEntityManager(em -> {
            AttendeeDAO people = new AttendeeDAO(em);
            assertTrue(people.findByEmail(added.getEmail()).isEmpty());
            assertEquals(1, people.findAll().size());
            Event saved = new EventDAO(em).findById(event.getId()).orElseThrow();
            Registration link = new RegistrationDAO(em).findById(registration.getId()).orElseThrow();
            assertEquals("Workshop", saved.getTitle());
            assertEquals(List.of(link), saved.getRegistrations());
            assertEquals(List.of(link), link.getAttendee().getRegistrations());
            return null;
        });
    }

    @Test
    void eventQueriesFilterByParentAndSortByTimeThenId() {
        createGraph();
        Venue anotherVenue = new Venue("East Hall", "New campus", "Giza", 60);
        Category anotherCategory = new Category("Arts", null);
        Event[] extra = Database.inTransaction(em -> {
            new VenueDAO(em).create(anotherVenue);
            new CategoryDAO(em).create(anotherCategory);
            EventDAO events = new EventDAO(em);
            Event first = events.findById(event.getId()).orElseThrow();
            Event earlier = new Event("Earlier", null, start.minusHours(2), start, 30,
                    first.getVenue(), anotherCategory);
            Event parallel = new Event("Parallel", null, start, end, 30,
                    anotherVenue, first.getCategory());
            events.create(earlier);
            events.create(parallel);
            return new Event[] {earlier, parallel};
        });
        Database.withEntityManager(em -> {
            EventDAO events = new EventDAO(em);
            Event first = events.findById(event.getId()).orElseThrow();
            Event earlier = events.findById(extra[0].getId()).orElseThrow();
            Event parallel = events.findById(extra[1].getId()).orElseThrow();
            List<Event> sameStart = first.getId() < parallel.getId()
                    ? List.of(first, parallel) : List.of(parallel, first);
            assertEquals(List.of(earlier, first), events.findByVenue(venue.getId()));
            assertEquals(List.of(parallel), events.findByVenue(anotherVenue.getId()));
            assertEquals(sameStart, events.findByCategory(category.getId()));
            assertEquals(List.of(earlier), events.findByCategory(anotherCategory.getId()));
            assertEquals(List.of(earlier, sameStart.getFirst(), sameStart.getLast()), events.findAll());
            assertEquals(List.of("East Hall", "West Hall"),
                    new VenueDAO(em).findAll().stream().map(Venue::getName).toList());
            assertEquals(List.of("Arts", "Technology"),
                    new CategoryDAO(em).findAll().stream().map(Category::getName).toList());
            return null;
        });
    }

    @Test
    void registrationsFilterByBothParentsAndIncludeCancelledLinksOnlyWhenRequested() {
        createGraph();
        Attendee second = new Attendee("Adam Ali", "adam@example.org", null);
        Event later = Database.inTransaction(em -> {
            RegistrationDAO links = new RegistrationDAO(em);
            Registration original = links.findById(registration.getId()).orElseThrow();
            Event first = original.getEvent();
            original.setStatus(RegistrationStatus.CANCELLED);
            Event next = new Event("Second", null, end, end.plusHours(1), 40,
                    first.getVenue(), first.getCategory());
            new EventDAO(em).create(next);
            new AttendeeDAO(em).create(second);
            links.create(new Registration(first, second));
            links.create(new Registration(next, original.getAttendee()));
            return next;
        });
        Database.withEntityManager(em -> {
            RegistrationDAO links = new RegistrationDAO(em);
            long firstId = event.getId();
            long saraId = attendee.getId();
            Registration cancelled = links.findByEventAndAttendee(firstId, saraId).orElseThrow();
            Registration confirmed = links.findByEventAndAttendee(firstId, second.getId()).orElseThrow();
            Registration other = links.findByEventAndAttendee(later.getId(), saraId).orElseThrow();
            assertEquals(RegistrationStatus.CANCELLED, cancelled.getStatus());
            assertTrue(links.findByEventAndAttendee(later.getId(), second.getId()).isEmpty());
            assertEquals(List.of(cancelled, confirmed), links.findByEvent(firstId));
            assertEquals(List.of(cancelled, other), links.findByAttendee(saraId));
            assertEquals(List.of(confirmed), links.findConfirmedByEvent(firstId));
            assertEquals(1, links.countConfirmedByEvent(firstId));
            assertEquals(List.of(other), links.findConfirmedByEvent(later.getId()));
            assertEquals(List.of(cancelled, confirmed, other), links.findAll());
            assertEquals(List.of("Adam Ali", "Sara Ali"),
                    new AttendeeDAO(em).findAll().stream().map(Attendee::getFullName).toList());
            return null;
        });
    }

    @Test
    void detachedEntitiesAreRejectedBeforeChangingCollections() {
        createGraph();
        Database.inTransaction(em -> {
            assertThrows(IllegalArgumentException.class, () -> new RegistrationDAO(em).delete(registration));
            assertThrows(IllegalArgumentException.class, () -> new EventDAO(em).delete(event));
            assertThrows(IllegalArgumentException.class, () -> new VenueDAO(em).delete(venue));
            assertThrows(IllegalArgumentException.class, () -> new AttendeeDAO(em).delete(attendee));
            assertThrows(IllegalArgumentException.class, () -> new CategoryDAO(em).delete(category));
            assertEquals(List.of(registration), event.getRegistrations());
            assertEquals(List.of(event), venue.getEvents());
            return null;
        });
    }

    @Test
    void aNonUniqueResultPropagatesInsteadOfReturningAnArbitraryRow() {
        Database.inTransaction(em -> {
            CategoryDAO categories = new CategoryDAO(em);
            categories.create(new Category("Arts", "First"));
            categories.create(new Category("ARTS", "Second"));
            return null;
        });
        Database.withEntityManager(em -> {
            CategoryDAO categories = new CategoryDAO(em);
            assertThrows(NonUniqueResultException.class, () -> categories.findByName("arts"));
            return null;
        });
    }

    @Test
    void removingOneOfTwoRegistrationsPreservesTheOtherAndItsParents() {
        createGraph();
        Attendee other = new Attendee("Rana Farid", "rana@example.org", null);
        Database.inTransaction(em -> {
            Event saved = new EventDAO(em).findById(event.getId()).orElseThrow();
            new AttendeeDAO(em).create(other);
            new RegistrationDAO(em).create(new Registration(saved, other));
            return null;
        });
        Database.inTransaction(em -> {
            RegistrationDAO links = new RegistrationDAO(em);
            Registration removed = links.findById(registration.getId()).orElseThrow();
            Registration kept = links.findByEventAndAttendee(event.getId(), other.getId()).orElseThrow();
            Event saved = removed.getEvent();
            assertEquals(2, saved.getRegistrations().size());
            links.delete(removed);
            assertEquals(List.of(kept), saved.getRegistrations());
            assertTrue(removed.getAttendee().getRegistrations().isEmpty());
            assertEquals(List.of(kept), kept.getAttendee().getRegistrations());
            assertTrue(new EventDAO(em).hasRegistrations(event.getId()));
            return null;
        });
        Database.withEntityManager(em -> {
            RegistrationDAO links = new RegistrationDAO(em);
            Registration kept = links.findByEventAndAttendee(event.getId(), other.getId()).orElseThrow();
            assertEquals(List.of(kept), links.findByEvent(event.getId()));
            assertTrue(new AttendeeDAO(em).findById(attendee.getId()).orElseThrow().getRegistrations().isEmpty());
            assertEquals(List.of(kept), kept.getEvent().getRegistrations());
            return null;
        });
    }

    @Test
    void createRejectsUnmanagedReferencesWithoutImplicitlyPersistingParents() {
        Database.inTransaction(em -> {
            assertThrows(IllegalArgumentException.class, () -> new EventDAO(em).create(event));
            assertThrows(IllegalArgumentException.class, () -> new RegistrationDAO(em).create(registration));
            return null;
        });
        Database.withEntityManager(em -> {
            assertTrue(new VenueDAO(em).findAll().isEmpty());
            assertTrue(new CategoryDAO(em).findAll().isEmpty());
            assertTrue(new EventDAO(em).findAll().isEmpty());
            assertTrue(new AttendeeDAO(em).findAll().isEmpty());
            assertTrue(new RegistrationDAO(em).findAll().isEmpty());
            return null;
        });
    }
}
