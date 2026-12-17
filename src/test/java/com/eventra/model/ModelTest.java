package com.eventra.model;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.eventra.model.enums.EventStatus;
import com.eventra.model.enums.RegistrationStatus;

class ModelTest {
    private final LocalDateTime start = LocalDateTime.of(2035, 4, 15, 10, 0);
    private final Venue venue = new Venue("Hall A", "Main campus", "Cairo", 100);
    private final Category category = new Category("Education", null);
    private final Event event = new Event("Design Lab", null, start, start.plusHours(1), 2, venue, category);
    private final Attendee attendee = new Attendee("Sara Ahmed", " Sara@Example.org ", null);

    @Test
    void displayStatusChangesAtStartAndEndWithoutChangingStoredStatus() {
        assertEquals("Upcoming", event.getDisplayStatus(start.minusNanos(1)));
        assertEquals("Ongoing", event.getDisplayStatus(start));
        assertEquals("Ongoing", event.getDisplayStatus(start.plusMinutes(59)));
        assertEquals("Completed", event.getDisplayStatus(start.plusHours(1)));
        assertEquals(EventStatus.SCHEDULED, event.getStatus());
        event.setStatus(EventStatus.CANCELLED);
        assertEquals("Cancelled", event.getDisplayStatus(start.plusHours(2)));
    }

    @Test
    void seatCountsFollowConfirmedLinksOnly() {
        assertEquals(2, event.getAvailableSeats());
        assertEquals(0.0, event.getOccupancyPercentage());
        Registration link = new Registration(event, attendee);
        new Registration(event, new Attendee("Ali Omar", "ali@example.org", null));
        assertTrue(event.isFull());
        assertEquals(100.0, event.getOccupancyPercentage());

        link.setStatus(RegistrationStatus.CANCELLED);
        assertNotNull(link.getCancelledAt());
        assertFalse(event.isFull());
        assertEquals(1, event.getAvailableSeats());
        assertEquals(50.0, event.getOccupancyPercentage());

        link.setStatus(RegistrationStatus.CONFIRMED);
        assertNull(link.getCancelledAt());
        assertTrue(event.isFull());
        assertEquals(2, event.getRegistrations().size());
        assertEquals(List.of(link), attendee.getRegistrations());
    }

    @Test
    void inverseCollectionsAreReadOnlyAndSameParentIsNotAddedTwice() {
        event.setCategory(category);
        event.setVenue(venue);
        Registration link = new Registration(event, attendee);
        assertEquals(List.of(event), venue.getEvents());
        assertEquals(List.of(event), category.getEvents());
        assertEquals(List.of(link), event.getRegistrations());
        assertEquals(List.of(link), attendee.getRegistrations());
        assertThrows(UnsupportedOperationException.class, () -> venue.getEvents().clear());
        assertThrows(UnsupportedOperationException.class, () -> category.getEvents().clear());
        assertThrows(UnsupportedOperationException.class, () -> event.getRegistrations().clear());
        assertThrows(UnsupportedOperationException.class, () -> attendee.getRegistrations().clear());
    }

    @Test
    void invalidInputsLeaveExistingDataAndLinksIntact() {
        assertEquals("sara@example.org", attendee.getEmail());
        assertThrows(IllegalArgumentException.class, () -> event.setCapacity(0));
        assertThrows(IllegalArgumentException.class, () -> event.setSchedule(start, start));
        assertThrows(NullPointerException.class, () -> event.setVenue(null));
        assertThrows(NullPointerException.class, () -> new Registration(event, null));
        assertEquals(2, event.getCapacity());
        assertEquals(start.plusHours(1), event.getEndDateTime());
        assertSame(venue, event.getVenue());
        assertEquals(List.of(event), venue.getEvents());
        assertTrue(event.getRegistrations().isEmpty());
    }
}
