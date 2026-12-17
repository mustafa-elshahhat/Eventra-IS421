package com.eventra.report;

import java.time.LocalDateTime;
import java.util.List;

import com.eventra.model.enums.RegistrationStatus;

/** Immutable snapshots, safe to consume after the reporting unit of work closes. */
public final class ReportData {
    private ReportData() {
    }

    public record AttendeeMatch(long id, String fullName, String email, String phone) {
    }

    public record AttendeeListing(AttendeeMatch attendee, long registrations) {}

    public record VenueMatch(long id, String name, String city, int capacity, String address) {
    }

    public record CategoryMatch(long id, String name, String description) {
    }

    public record Occupancy(long eventId, String title, String categoryName, String venueName,
            LocalDateTime start, LocalDateTime end, int capacity, long confirmed, long cancelled,
            long availableSeats, double occupancyPercentage, String displayStatus) {
    }

    public record EventListing(Occupancy event, String city, boolean canDelete) {
        public boolean canCancel() {
            return "Upcoming".equals(event.displayStatus());
        }
    }

    public record Booking(long id, long attendeeId, String attendeeName, String email, long eventId,
            String eventTitle, LocalDateTime registeredAt, RegistrationStatus status, LocalDateTime cancelledAt) {
    }

    public record VenueUsage(long venueId, String name, String city, int capacity, long total,
            long upcoming, long ongoing, long completed, long cancelled) {
    }

    public record CategoryAnalysis(long categoryId, String name, long activeEvents, long upcoming,
            long confirmed, double averageCapacity) {
    }

    public record CategoryCount(long categoryId, String name, long count) {
    }

    public record Dashboard(LocalDateTime asOf, long totalEvents, long upcomingCount, long attendees,
            long confirmed, long capacity, long availableSeats, double occupancyPercentage,
            long nearlyFull, long fullyBooked, LocalDateTime firstStart, LocalDateTime lastStart,
            List<Occupancy> upcomingEvents, List<Booking> recentRegistrations, List<CategoryCount> byCategory) {
        public Dashboard {
            upcomingEvents = List.copyOf(upcomingEvents);
            recentRegistrations = List.copyOf(recentRegistrations);
            byCategory = List.copyOf(byCategory);
        }
    }
}
