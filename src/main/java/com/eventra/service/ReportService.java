package com.eventra.service;

import static com.eventra.service.ServiceChecks.now;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.eventra.dao.ReportDAO;
import com.eventra.dao.ReportDAO.BookingCount;
import com.eventra.dao.ReportDAO.CategoryTotals;
import com.eventra.dao.ReportDAO.EventRow;
import com.eventra.model.Event;
import com.eventra.model.enums.RegistrationStatus;
import com.eventra.report.ReportData.AttendeeListing;
import com.eventra.report.ReportData.AttendeeMatch;
import com.eventra.report.ReportData.Booking;
import com.eventra.report.ReportData.CategoryAnalysis;
import com.eventra.report.ReportData.CategoryMatch;
import com.eventra.report.ReportData.Dashboard;
import com.eventra.report.ReportData.EventListing;
import com.eventra.report.ReportData.Occupancy;
import com.eventra.report.ReportData.VenueMatch;
import com.eventra.report.ReportData.VenueUsage;
import com.eventra.report.ReportFilters.Dates;
import com.eventra.report.ReportFilters.Events;
import com.eventra.report.ReportFilters.Registrations;
import com.eventra.util.Database;

public final class ReportService {
    private final Clock clock;

    public ReportService() {
        this(Clock.systemUTC());
    }

    public ReportService(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public Dashboard dashboard() {
        return dashboard(4, 3);
    }

    public Dashboard dashboard(int upcomingLimit, int recentLimit) {
        if (upcomingLimit < 1 || recentLimit < 1) {
            throw new IllegalArgumentException("Dashboard list sizes must be positive.");
        }
        return Database.readSnapshot(em -> {
            ReportDAO dao = new ReportDAO(em);
            LocalDateTime time = now(clock);
            var overview = dao.upcomingOverview(time);
            var groups = dao.bookingCounts(Events.UPCOMING, time);
            long confirmed = 0;
            long nearlyFull = 0;
            long full = 0;
            // One confirmed group per occupied event, independent of the preview limit.
            for (BookingCount group : groups) {
                if (group.status() == RegistrationStatus.CONFIRMED) {
                    confirmed += group.count();
                    if (group.count() == group.capacity()) {
                        full++;
                    } else if (group.count() < group.capacity() && group.count() * 100 >= group.capacity() * 80L) {
                        nearlyFull++;
                    }
                }
            }
            long capacity = overview.capacity();
            return new Dashboard(time, dao.countActiveEvents(), overview.events(), dao.countAttendees(),
                    confirmed, capacity, capacity - confirmed, percentage(confirmed, capacity), nearlyFull, full,
                    overview.firstStart(), overview.lastStart(),
                    occupancy(dao.eventRows(Events.UPCOMING, time, upcomingLimit), groups, time),
                    dao.bookings(Registrations.ALL, recentLimit), dao.upcomingByCategory(null, Dates.ALL, time));
        });
    }

    private static double percentage(long confirmed, long capacity) {
        return capacity == 0 ? 0 : 100.0 * confirmed / capacity;
    }

    public List<Occupancy> eventOccupancy(Events filter) {
        return eventListings(filter).stream().map(EventListing::event).toList();
    }

    public List<EventListing> eventListings(Events filter) {
        return Database.readSnapshot(em -> {
            ReportDAO dao = new ReportDAO(em);
            LocalDateTime time = now(clock);
            return listings(dao.eventRows(filter, time, Integer.MAX_VALUE), dao.bookingCounts(filter, time), time);
        });
    }

    private static List<Occupancy> occupancy(List<EventRow> events, List<BookingCount> groups, LocalDateTime time) {
        return listings(events, groups, time).stream().map(EventListing::event).toList();
    }

    private static List<EventListing> listings(List<EventRow> events, List<BookingCount> groups, LocalDateTime time) {
        Map<Long, Long> confirmed = new HashMap<>();
        Map<Long, Long> cancelled = new HashMap<>();
        for (BookingCount group : groups) {
            var counts = group.status() == RegistrationStatus.CONFIRMED ? confirmed : cancelled;
            counts.put(group.eventId(), group.count());
        }
        return events.stream().map(e -> {
            long count = confirmed.getOrDefault(e.id(), 0L);
            var event = new Occupancy(e.id(), e.title(), e.category(), e.venue(), e.start(), e.end(), e.capacity(),
                    count, cancelled.getOrDefault(e.id(), 0L), e.capacity() - count, percentage(count, e.capacity()),
                    Event.displayStatus(e.status(), e.start(), e.end(), time));
            return new EventListing(event, e.city(), EventService.canDelete(e.start(), time,
                    event.confirmed() + event.cancelled() > 0));
        }).toList();
    }

    public record RegistrationRow(Booking booking, Occupancy event) {}

    public record Registry(List<Occupancy> events, List<RegistrationRow> rows) {}

    /** Two event projections plus one filtered booking projection, independent of row count. */
    public Registry registry(Registrations filter) {
        return attendeeRegistrations(filter, "");
    }

    /** The report needs the event start, picker options and the matching registrations together. */
    public Registry attendeeRegistrations(Registrations filter, String attendee) {
        String term = attendee == null ? "" : attendee.strip().toLowerCase(java.util.Locale.ROOT);
        return Database.readSnapshot(em -> {
            var dao = new ReportDAO(em);
            var time = now(clock);
            var events = occupancy(dao.eventRows(Events.ALL, time, Integer.MAX_VALUE),
                    dao.bookingCounts(Events.ALL, time), time);
            Map<Long, Occupancy> index = new HashMap<>();
            events.forEach(event -> index.put(event.eventId(), event));
            var rows = attendeeRegistrations(dao, filter).stream()
                    .filter(b -> term.isEmpty() || b.attendeeName().toLowerCase(java.util.Locale.ROOT).contains(term)
                            || b.email().toLowerCase(java.util.Locale.ROOT).contains(term))
                    .map(b -> new RegistrationRow(b, index.get(b.eventId()))).toList();
            return new Registry(events, rows);
        });
    }

    public List<Booking> attendeeRegistrations(Registrations filter) {
        return Database.withEntityManager(em -> attendeeRegistrations(new ReportDAO(em), filter));
    }

    private static List<Booking> attendeeRegistrations(ReportDAO dao, Registrations filter) {
        return dao.bookings(filter, Integer.MAX_VALUE);
    }

    public List<CategoryAnalysis> categoryAnalysis(String search, Dates dates) {
        return Database.readSnapshot(em -> {
            ReportDAO dao = new ReportDAO(em);
            var time = now(clock);
            Map<Long, CategoryTotals> totals = new HashMap<>();
            Map<Long, Long> upcoming = new HashMap<>();
            Map<Long, Long> confirmed = new HashMap<>();
            dao.categoryTotals(search, dates).forEach(t -> totals.put(t.id(), t));
            dao.upcomingByCategory(search, dates, time).forEach(t -> upcoming.put(t.categoryId(), t.count()));
            dao.confirmedByCategory(search, dates).forEach(t -> confirmed.put(t.id(), t.count()));
            return dao.categories(search).stream().map(c -> {
                var values = totals.getOrDefault(c.id(), new CategoryTotals(c.id(), 0, 0));
                return new CategoryAnalysis(c.id(), c.name(), values.events(), upcoming.getOrDefault(c.id(), 0L),
                        confirmed.getOrDefault(c.id(), 0L), values.average());
            }).toList();
        });
    }

    private static final class Usage {
        long upcoming, ongoing, completed, cancelled;

        void add(String status) {
            switch (status) {
                case "Upcoming" -> upcoming++;
                case "Ongoing" -> ongoing++;
                case "Completed" -> completed++;
                case "Cancelled" -> cancelled++;
                default -> throw new IllegalArgumentException("Unknown event status: " + status);
            }
        }

        VenueUsage forVenue(VenueMatch venue) {
            return new VenueUsage(venue.id(), venue.name(), venue.city(), venue.capacity(),
                    upcoming + ongoing + completed + cancelled, upcoming, ongoing, completed, cancelled);
        }
    }

    public List<VenueUsage> venueUtilization(String search, Dates dates) {
        return Database.readSnapshot(em -> {
            ReportDAO dao = new ReportDAO(em);
            var time = now(clock);
            Map<Long, Usage> usage = new HashMap<>();
            for (var slot : dao.venueSchedule(search, dates)) {
                usage.computeIfAbsent(slot.venueId(), id -> new Usage())
                        .add(Event.displayStatus(slot.status(), slot.start(), slot.end(), time));
            }
            return dao.venues(search).stream()
                    .map(v -> usage.getOrDefault(v.id(), new Usage()).forVenue(v)).toList();
        });
    }

    public record Availability(LocalDateTime start, LocalDateTime end, int minimum) {
        public Availability {
            if (start == null || end == null || !end.isAfter(start))
                throw new IllegalArgumentException("Choose an end after the start.");
            CairoSchedule.check(start, "Start");
            CairoSchedule.check(end, "End");
            if (minimum < 1) throw new IllegalArgumentException("Enter a positive minimum capacity.");
        }
    }

    public record CatalogItem(long id, String name, String address, String city, int capacity,
            String description, long total, long upcoming) {
        public boolean venue() { return city != null; }
    }

    /** Read every slot once. A venue is busy only if the two half-open intervals overlap. */
    public List<CatalogItem> venues(Availability window) {
        return Database.readSnapshot(em -> {
            var dao = new ReportDAO(em);
            var time = now(clock);
            Map<Long, Usage> usage = new HashMap<>();
            var busy = new java.util.HashSet<Long>();
            for (var slot : dao.venueSchedule(null, Dates.ALL)) {
                usage.computeIfAbsent(slot.venueId(), id -> new Usage())
                        .add(Event.displayStatus(slot.status(), slot.start(), slot.end(), time));
                if (window != null && slot.status() != com.eventra.model.enums.EventStatus.CANCELLED
                        && slot.start().isBefore(window.end()) && slot.end().isAfter(window.start())) {
                    busy.add(slot.venueId());
                }
            }
            return dao.venues(null).stream()
                    .filter(v -> window == null || v.capacity() >= window.minimum() && !busy.contains(v.id()))
                    .map(v -> {
                        var totals = usage.getOrDefault(v.id(), new Usage()).forVenue(v);
                        return new CatalogItem(v.id(), v.name(), v.address(), v.city(), v.capacity(), null,
                                totals.total(), totals.upcoming());
                    }).toList();
        });
    }

    public List<CatalogItem> categories() {
        return Database.readSnapshot(em -> {
            var dao = new ReportDAO(em);
            Map<Long, Long> totals = new HashMap<>(), upcoming = new HashMap<>();
            dao.allCategoryCounts().forEach(c -> totals.put(c.categoryId(), c.count()));
            dao.upcomingByCategory(null, Dates.ALL, now(clock)).forEach(c -> upcoming.put(c.categoryId(), c.count()));
            return dao.categories(null).stream().map(c -> new CatalogItem(c.id(), c.name(), null, null, 0,
                    c.description(), totals.getOrDefault(c.id(), 0L), upcoming.getOrDefault(c.id(), 0L))).toList();
        });
    }

    public List<AttendeeListing> attendeeListings(String search) {
        return Database.readSnapshot(em -> {
            var dao = new ReportDAO(em);
            Map<Long, Long> counts = new HashMap<>();
            for (var count : dao.attendeeCounts()) counts.put(count.attendeeId(), count.total());
            return dao.attendees(search).stream()
                    .map(person -> new AttendeeListing(person, counts.getOrDefault(person.id(), 0L))).toList();
        });
    }

    public List<AttendeeMatch> searchAttendees(String search) {
        return Database.withEntityManager(em -> new ReportDAO(em).attendees(search));
    }

    public List<VenueMatch> searchVenues(String search) {
        return Database.withEntityManager(em -> new ReportDAO(em).venues(search));
    }

    public List<CategoryMatch> searchCategories(String search) {
        return Database.withEntityManager(em -> new ReportDAO(em).categories(search));
    }
}
