package com.eventra.dao;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import javax.persistence.EntityManager;
import javax.persistence.Query;
import javax.persistence.TypedQuery;

import com.eventra.model.Event;
import com.eventra.model.enums.EventStatus;
import com.eventra.model.enums.RegistrationStatus;
import com.eventra.report.ReportData.AttendeeMatch;
import com.eventra.report.ReportData.Booking;
import com.eventra.report.ReportData.CategoryCount;
import com.eventra.report.ReportData.CategoryMatch;
import com.eventra.report.ReportData.VenueMatch;
import com.eventra.report.ReportFilters.Dates;
import com.eventra.report.ReportFilters.Events;
import com.eventra.report.ReportFilters.Registrations;

/** Scalar projections only. Each method issues one JPQL statement. */
public final class ReportDAO {
    private final EntityManager em;

    public ReportDAO(EntityManager em) {
        this.em = Objects.requireNonNull(em);
    }

    public long countActiveEvents() {
        // Resolve the annotated entity even when no Event has been stored yet.
        em.getMetamodel().entity(Event.class);
        TypedQuery<Long> query = em.createNamedQuery("Event.countActive", Long.class);
        return query.setParameter(1, EventStatus.CANCELLED).getSingleResult();
    }

    public record Overview(long events, long capacity, LocalDateTime firstStart, LocalDateTime lastStart) {
    }

    public Overview upcomingOverview(LocalDateTime now) {
        em.getMetamodel().entity(Event.class);
        Query query = em.createNamedQuery("Event.upcomingOverview");
        query.setParameter("scheduled", EventStatus.SCHEDULED);
        query.setParameter("now", now);
        Object[] row = (Object[]) query.getSingleResult();
        return new Overview((Long) row[0], row[1] == null ? 0L : ((Number) row[1]).longValue(),
                (LocalDateTime) row[2], (LocalDateTime) row[3]);
    }

    public long countAttendees() {
        return em.createQuery("SELECT COUNT(a) FROM com.eventra.model.Attendee a", Long.class).getSingleResult();
    }

    // ObjectDB 2.9.6 evaluates LOCATE(field, term). Empty text matches every non-null field.
    private static String term(String text) {
        return text == null ? "" : DaoSupport.normalize(text);
    }

    private static TypedQuery<Object[]> range(TypedQuery<Object[]> query, Dates dates) {
        Dates bounds = dates == null ? Dates.ALL : dates;
        return query.setParameter("since", bounds.start()).setParameter("until", bounds.until());
    }

    private static final String EVENT_FILTER = """
            WHERE LOCATE(LOWER(e.title), :title) > 0
              AND (:categoryId IS NULL OR e.category.id = :categoryId)
              AND (:venueId IS NULL OR e.venue.id = :venueId)
              AND (:since IS NULL OR e.startDateTime >= :since)
              AND (:until IS NULL OR e.startDateTime < :until)
              AND (:display IS NULL OR (:display = 'CANCELLED' AND e.status = :cancelled)
                OR (e.status <> :cancelled AND (
                    (:display = 'UPCOMING' AND e.startDateTime > :now)
                 OR (:display = 'ONGOING' AND e.startDateTime <= :now AND e.endDateTime > :now)
                 OR (:display = 'COMPLETED' AND e.endDateTime <= :now))))
            """;

    private TypedQuery<Object[]> filtered(String jpql, Events filter, LocalDateTime time) {
        return range(em.createQuery(jpql, Object[].class), filter.dates())
                .setParameter("title", term(filter.title()))
                .setParameter("categoryId", filter.categoryId())
                .setParameter("venueId", filter.venueId())
                .setParameter("display", filter.status() == null ? null : filter.status().name())
                .setParameter("cancelled", EventStatus.CANCELLED)
                .setParameter("now", time);
    }

    public record EventRow(long id, String title, String category, String venue, LocalDateTime start,
            LocalDateTime end, int capacity, EventStatus status, String city) {
    }

    public List<EventRow> eventRows(Events filter, LocalDateTime time, int limit) {
        return filtered("""
                SELECT e.id, e.title, e.category.name, e.venue.name, e.startDateTime,
                       e.endDateTime, e.capacity, e.status, e.venue.city
                FROM com.eventra.model.Event e
                """ + EVENT_FILTER + " ORDER BY e.startDateTime, e.id", filter, time)
                .setMaxResults(limit).getResultList().stream()
                .map(r -> new EventRow((Long) r[0], (String) r[1], (String) r[2], (String) r[3],
                        (LocalDateTime) r[4], (LocalDateTime) r[5], (Integer) r[6], (EventStatus) r[7], (String) r[8]))
                .toList();
    }

    public record BookingCount(long eventId, int capacity, RegistrationStatus status, long count) {
    }

    public List<BookingCount> bookingCounts(Events filter, LocalDateTime time) {
        return filtered("""
                SELECT e.id, e.capacity, r.status, COUNT(r)
                FROM com.eventra.model.Registration r JOIN r.event e
                """ + EVENT_FILTER + " GROUP BY e.id, e.capacity, r.status", filter, time)
                .getResultList().stream()
                .map(r -> new BookingCount((Long) r[0], (Integer) r[1], (RegistrationStatus) r[2], (Long) r[3]))
                .toList();
    }

    public List<Booking> bookings(Registrations filter, int limit) {
        return range(em.createQuery("""
                SELECT r.id, r.attendee.id, r.attendee.fullName, r.attendee.email, r.event.id,
                       r.event.title, r.registeredAt, r.status, r.cancelledAt
                FROM com.eventra.model.Registration r
                WHERE (:eventId IS NULL OR r.event.id = :eventId)
                  AND (:attendeeId IS NULL OR r.attendee.id = :attendeeId)
                  AND (:state IS NULL OR r.status = :state)
                  AND (:since IS NULL OR r.registeredAt >= :since)
                  AND (:until IS NULL OR r.registeredAt < :until)
                ORDER BY r.registeredAt DESC, r.id DESC
                """, Object[].class), filter.dates())
                .setParameter("eventId", filter.eventId())
                .setParameter("attendeeId", filter.attendeeId())
                .setParameter("state", filter.status())
                .setMaxResults(limit).getResultList().stream()
                .map(r -> new Booking((Long) r[0], (Long) r[1], (String) r[2], (String) r[3],
                        (Long) r[4], (String) r[5], (LocalDateTime) r[6],
                        (RegistrationStatus) r[7], (LocalDateTime) r[8]))
                .toList();
    }

    private static final String CATEGORY_FILTER = """
            WHERE e.status = :scheduled AND LOCATE(LOWER(e.category.name), :term) > 0
              AND (:since IS NULL OR e.startDateTime >= :since)
              AND (:until IS NULL OR e.startDateTime < :until)
            """;

    private TypedQuery<Object[]> categoryQuery(String jpql, String search, Dates dates) {
        return range(em.createQuery(jpql, Object[].class), dates)
                .setParameter("scheduled", EventStatus.SCHEDULED)
                .setParameter("term", term(search));
    }

    public List<CategoryCount> upcomingByCategory(String search, Dates dates, LocalDateTime now) {
        return categoryQuery("""
                SELECT e.category.id, e.category.name, COUNT(e)
                FROM com.eventra.model.Event e
                """ + CATEGORY_FILTER + """
                AND e.startDateTime > :now
                GROUP BY e.category.id, e.category.name
                ORDER BY COUNT(e) DESC, e.category.name, e.category.id
                """, search, dates).setParameter("now", now).getResultList().stream()
                .map(r -> new CategoryCount((Long) r[0], (String) r[1], (Long) r[2]))
                .toList();
    }

    public record CategoryTotals(long id, long events, double average) {
    }

    public List<CategoryTotals> categoryTotals(String search, Dates dates) {
        return categoryQuery("""
                SELECT e.category.id, COUNT(e), AVG(e.capacity)
                FROM com.eventra.model.Event e
                """ + CATEGORY_FILTER + " GROUP BY e.category.id", search, dates)
                .getResultList().stream()
                .map(r -> new CategoryTotals((Long) r[0], (Long) r[1], r[2] == null ? 0 : (Double) r[2]))
                .toList();
    }

    public record ConfirmedTotal(long id, long count) {
    }

    public List<ConfirmedTotal> confirmedByCategory(String search, Dates dates) {
        return categoryQuery("""
                SELECT e.category.id, COUNT(r)
                FROM com.eventra.model.Registration r JOIN r.event e
                """ + CATEGORY_FILTER + " AND r.status = :confirmed GROUP BY e.category.id", search, dates)
                .setParameter("confirmed", RegistrationStatus.CONFIRMED).getResultList().stream()
                .map(r -> new ConfirmedTotal((Long) r[0], (Long) r[1]))
                .toList();
    }

    public record Slot(long venueId, EventStatus status, LocalDateTime start, LocalDateTime end) {
    }

    public List<Slot> venueSchedule(String search, Dates dates) {
        return range(em.createQuery("""
                SELECT e.venue.id, e.status, e.startDateTime, e.endDateTime
                FROM com.eventra.model.Event e
                WHERE (LOCATE(LOWER(e.venue.name), :term) > 0 OR LOCATE(LOWER(e.venue.city), :term) > 0)
                  AND (:since IS NULL OR e.startDateTime >= :since)
                  AND (:until IS NULL OR e.startDateTime < :until)
                """, Object[].class), dates).setParameter("term", term(search)).getResultList().stream()
                .map(r -> new Slot((Long) r[0], (EventStatus) r[1], (LocalDateTime) r[2], (LocalDateTime) r[3]))
                .toList();
    }

    /** All registration records contribute, including cancellations. */
    public record AttendeeCount(long attendeeId, long total) {}

    public List<AttendeeCount> attendeeCounts() {
        return em.createQuery("""
                SELECT r.attendee.id, COUNT(r)
                FROM com.eventra.model.Registration r
                GROUP BY r.attendee.id
                """, Object[].class).getResultList().stream()
                .map(row -> new AttendeeCount((Long) row[0], (Long) row[1])).toList();
    }

    public List<AttendeeMatch> attendees(String search) {
        String phone = term(search).replaceAll("[ ()-]", "");
        return em.createQuery("""
                SELECT a.id, a.fullName, a.email, a.phone
                FROM com.eventra.model.Attendee a
                WHERE LOCATE(LOWER(a.fullName), :term) > 0 OR LOCATE(LOWER(a.email), :term) > 0
                   OR (a.phone IS NOT NULL AND LOCATE(a.phone, :phone) > 0)
                ORDER BY a.fullName, a.id
                """, Object[].class).setParameter("term", term(search))
                .setParameter("phone", phone.isEmpty() ? term(search) : phone).getResultList().stream()
                .map(r -> new AttendeeMatch((Long) r[0], (String) r[1], (String) r[2], (String) r[3]))
                .toList();
    }

    public List<VenueMatch> venues(String search) {
        return em.createQuery("""
                SELECT v.id, v.name, v.city, v.capacity, v.address
                FROM com.eventra.model.Venue v
                WHERE LOCATE(LOWER(v.name), :term) > 0 OR LOCATE(LOWER(v.city), :term) > 0
                ORDER BY v.name, v.id
                """, Object[].class).setParameter("term", term(search)).getResultList().stream()
                .map(r -> new VenueMatch((Long) r[0], (String) r[1], (String) r[2], (Integer) r[3], (String) r[4]))
                .toList();
    }

    /** Unlike category analysis, deletion eligibility includes cancelled events. */
    public List<CategoryCount> allCategoryCounts() {
        return em.createQuery("""
                SELECT e.category.id, e.category.name, COUNT(e)
                FROM com.eventra.model.Event e GROUP BY e.category.id, e.category.name
                """, Object[].class).getResultList().stream()
                .map(r -> new CategoryCount((Long) r[0], (String) r[1], (Long) r[2])).toList();
    }

    public List<CategoryMatch> categories(String search) {
        return em.createQuery("""
                SELECT c.id, c.name, c.description
                FROM com.eventra.model.Category c
                WHERE LOCATE(LOWER(c.name), :term) > 0
                ORDER BY c.name, c.id
                """, Object[].class).setParameter("term", term(search)).getResultList().stream()
                .map(r -> new CategoryMatch((Long) r[0], (String) r[1], (String) r[2]))
                .toList();
    }
}
