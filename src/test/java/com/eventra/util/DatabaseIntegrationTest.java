package com.eventra.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.EntityTransaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.eventra.model.Attendee;
import com.eventra.model.Category;
import com.eventra.model.Event;
import com.eventra.model.Registration;
import com.eventra.model.Venue;
import com.eventra.model.enums.EventStatus;
import com.eventra.model.enums.RegistrationStatus;

class DatabaseIntegrationTest {
    @TempDir
    Path directory;
    private Path file;
    private EntityManagerFactory factory;
    private EntityManager failedManager;
    private EntityTransaction failedTransaction;
    private Long insertedId;

    private final LocalDateTime start = LocalDateTime.of(2035, 4, 15, 9, 30, 12, 123456789);
    private final Venue venue = new Venue("Hall A", "University campus", "Cairo", 120);
    private final Category category = new Category("Technology", "Technical workshops");
    private final Event event = new Event("Java Workshop", "Hands-on session",
            start, start.plusHours(2), 80, venue, category);
    private final Attendee attendee = new Attendee("Nora Ali", "nora@example.org", "01001234567");
    private final Registration registration = new Registration(event, attendee);

    @BeforeEach
    void openDatabase() {
        file = directory.resolve("test.odb");
        Database.initialize(file);
        factory = Database.withEntityManager(EntityManager::getEntityManagerFactory);
    }

    @AfterEach
    void closeDatabase() throws IOException {
        Database.shutdown();
        assertFalse(factory.isOpen());
        assertTrue(Files.size(file) > 0);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE);
                var lock = channel.tryLock()) {
            assertNotNull(lock, "ObjectDB must release its file lock");
        }
    }

    private void persistGraph() {
        Database.inTransaction(em -> {
            assertTrue(em.getTransaction().isActive());
            em.persist(venue);
            em.persist(category);
            em.persist(event);
            em.persist(attendee);
            em.persist(registration);
            return null;
        });
        assertNotNull(venue.getId());
        assertNotNull(category.getId());
        assertNotNull(event.getId());
        assertNotNull(attendee.getId());
        assertNotNull(registration.getId());
    }

    private void reopenDatabase() {
        Database.shutdown();
        assertFalse(factory.isOpen());
        Database.initialize(file);
        EntityManagerFactory reopened = Database.withEntityManager(EntityManager::getEntityManagerFactory);
        assertNotSame(factory, reopened);
        factory = reopened;
    }

    @Test
    void committedGraphSurvivesReopeningWithAllFieldsAndBothDirections() {
        persistGraph();
        reopenDatabase();
        Database.withEntityManager(em -> {
            Venue savedVenue = em.find(Venue.class, venue.getId());
            Category savedCategory = em.find(Category.class, category.getId());
            Event savedEvent = em.find(Event.class, event.getId());
            Attendee savedAttendee = em.find(Attendee.class, attendee.getId());
            Registration savedRegistration = em.find(Registration.class, registration.getId());

            assertEquals("Hall A", savedVenue.getName());
            assertEquals("University campus", savedVenue.getAddress());
            assertEquals("Cairo", savedVenue.getCity());
            assertEquals(120, savedVenue.getCapacity());
            assertEquals("Technology", savedCategory.getName());
            assertEquals("Technical workshops", savedCategory.getDescription());
            assertEquals("Java Workshop", savedEvent.getTitle());
            assertEquals("Hands-on session", savedEvent.getDescription());
            assertEquals(80, savedEvent.getCapacity());
            assertEquals(start, savedEvent.getStartDateTime());
            assertEquals(start.plusHours(2), savedEvent.getEndDateTime());
            assertEquals(event.getCreatedAt(), savedEvent.getCreatedAt());
            assertEquals(EventStatus.SCHEDULED, savedEvent.getStatus());
            assertEquals("Nora Ali", savedAttendee.getFullName());
            assertEquals("nora@example.org", savedAttendee.getEmail());
            assertEquals("01001234567", savedAttendee.getPhone());
            assertEquals(attendee.getCreatedAt(), savedAttendee.getCreatedAt());
            assertEquals(registration.getRegisteredAt(), savedRegistration.getRegisteredAt());
            assertEquals(RegistrationStatus.CONFIRMED, savedRegistration.getStatus());
            assertNull(savedRegistration.getCancelledAt());

            assertSame(savedVenue, savedEvent.getVenue());
            assertSame(savedCategory, savedEvent.getCategory());
            assertEquals(List.of(savedEvent), savedVenue.getEvents());
            assertEquals(List.of(savedEvent), savedCategory.getEvents());
            assertSame(savedEvent, savedRegistration.getEvent());
            assertSame(savedAttendee, savedRegistration.getAttendee());
            assertEquals(List.of(savedRegistration), savedEvent.getRegistrations());
            assertEquals(List.of(savedRegistration), savedAttendee.getRegistrations());
            assertEquals(79, savedEvent.getAvailableSeats());
            return null;
        });
    }

    @Test
    void cancelledStatesAndTimestampSurviveReopening() {
        persistGraph();
        LocalDateTime cancelledAt = Database.inTransaction(em -> {
            Event managed = em.find(Event.class, event.getId());
            Registration link = em.find(Registration.class, registration.getId());
            managed.setStatus(EventStatus.CANCELLED);
            link.setStatus(RegistrationStatus.CANCELLED);
            return link.getCancelledAt();
        });
        assertNotNull(cancelledAt);
        reopenDatabase();
        Database.withEntityManager(em -> {
            Registration link = em.find(Registration.class, registration.getId());
            assertEquals(RegistrationStatus.CANCELLED, link.getStatus());
            assertEquals(cancelledAt, link.getCancelledAt());
            assertEquals(EventStatus.CANCELLED, link.getEvent().getStatus());
            assertEquals(0, link.getEvent().getConfirmedRegistrationCount());
            return null;
        });
    }

    @Test
    void movingAnEventUpdatesBothOldAndNewParents() {
        persistGraph();
        Venue otherVenue = new Venue("Hall B", "New campus", "Giza", 100);
        Category otherCategory = new Category("Training", null);
        Database.inTransaction(em -> {
            em.persist(otherVenue);
            em.persist(otherCategory);
            Event managed = em.find(Event.class, event.getId());
            Venue originalVenue = managed.getVenue();
            Category originalCategory = managed.getCategory();
            managed.setVenue(otherVenue);
            managed.setCategory(otherCategory);
            assertTrue(originalVenue.getEvents().isEmpty());
            assertTrue(originalCategory.getEvents().isEmpty());
            assertEquals(List.of(managed), otherVenue.getEvents());
            assertEquals(List.of(managed), otherCategory.getEvents());
            return null;
        });
        Database.withEntityManager(em -> {
            Event saved = em.find(Event.class, event.getId());
            assertTrue(em.find(Venue.class, venue.getId()).getEvents().isEmpty());
            assertTrue(em.find(Category.class, category.getId()).getEvents().isEmpty());
            assertEquals(List.of(saved), em.find(Venue.class, otherVenue.getId()).getEvents());
            assertEquals(List.of(saved), em.find(Category.class, otherCategory.getId()).getEvents());
            return null;
        });
    }

    @Test
    void registrationsKeepEachEventAndAttendeePairDistinct() {
        persistGraph();
        Attendee second = new Attendee("Omar Nabil", "omar@example.org", null);
        Database.inTransaction(em -> {
            Event first = em.find(Event.class, event.getId());
            Attendee nora = em.find(Attendee.class, attendee.getId());
            Event later = new Event("Evening Workshop", null, start.plusHours(4),
                    start.plusHours(6), 30, first.getVenue(), first.getCategory());
            Registration extraSeat = new Registration(first, second);
            Registration laterSeat = new Registration(later, nora);
            em.persist(later);
            em.persist(second);
            em.persist(extraSeat);
            em.persist(laterSeat);
            assertEquals(2, first.getRegistrations().size());
            assertEquals(2, nora.getRegistrations().size());
            return null;
        });
        reopenDatabase();
        Database.withEntityManager(em -> {
            Event first = em.find(Event.class, event.getId());
            Attendee nora = em.find(Attendee.class, attendee.getId());
            Attendee omar = em.find(Attendee.class, second.getId());
            assertEquals(2, first.getRegistrations().size());
            assertEquals(2, nora.getRegistrations().size());
            assertEquals(1, omar.getRegistrations().size());
            assertSame(first, omar.getRegistrations().getFirst().getEvent());
            assertEquals(2, first.getVenue().getEvents().size());
            assertEquals(2, first.getCategory().getEvents().size());
            for (Registration link : nora.getRegistrations()) {
                assertSame(nora, link.getAttendee());
                assertTrue(link.getEvent().getRegistrations().contains(link));
            }
            return null;
        });
    }

    @Test
    void managersCloseAfterReadsAndCommitsAndShareOneFactory() {
        EntityManager read = Database.withEntityManager(em -> {
            assertSame(factory, em.getEntityManagerFactory());
            return em;
        });
        assertFalse(read.isOpen());
        EntityManager write = Database.inTransaction(em -> {
            assertSame(factory, em.getEntityManagerFactory());
            assertTrue(em.getTransaction().isActive());
            em.persist(category);
            return em;
        });
        assertNotSame(read, write);
        assertFalse(write.isOpen());
        assertTrue(factory.isOpen());
        Database.shutdown();
        assertThrows(IllegalStateException.class, () -> Database.withEntityManager(EntityManager::isOpen));
    }

    @Test
    void rollbackDiscardsFlushedInsertAndUpdateInAFreshManager() {
        persistGraph();
        Attendee added = new Attendee("Ali Hani", "ali@example.org", null);
        RuntimeException deliberate = new RuntimeException("Force rollback");

        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                Database.inTransaction(em -> {
                    failedManager = em;
                    failedTransaction = em.getTransaction();
                    Event managed = em.find(Event.class, event.getId());
                    managed.setTitle("Uncommitted title");
                    em.persist(added);
                    em.flush();
                    assertTrue(failedTransaction.isActive());
                    assertTrue(em.contains(added));
                    insertedId = added.getId();
                    assertNotNull(insertedId);
                    assertEquals("Uncommitted title", managed.getTitle());
                    throw deliberate;
                }));

        assertSame(deliberate, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertFalse(failedTransaction.isActive());
        assertFalse(failedManager.isOpen());
        Database.withEntityManager(em -> {
            assertNotSame(failedManager, em);
            assertEquals("Java Workshop", em.find(Event.class, event.getId()).getTitle());
            assertNull(em.find(Attendee.class, insertedId));
            assertEquals(1L, em.createQuery("SELECT COUNT(a) FROM Attendee a", Long.class)
                    .getSingleResult());
            return null;
        });
    }
}
