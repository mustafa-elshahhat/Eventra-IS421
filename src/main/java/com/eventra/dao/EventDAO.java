package com.eventra.dao;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.persistence.EntityManager;

import com.eventra.model.Event;
import com.eventra.model.enums.EventStatus;

/** One instance per unit of work. The caller owns the manager and its transaction. */
public final class EventDAO {
    private final EntityManager em;

    public EventDAO(EntityManager em) {
        this.em = Objects.requireNonNull(em);
    }

    public void create(Event event) {
        DaoSupport.requireManaged(em, event.getVenue());
        DaoSupport.requireManaged(em, event.getCategory());
        em.persist(event);
    }

    public Optional<Event> findById(long id) {
        return Optional.ofNullable(em.find(Event.class, id));
    }

    public List<Event> findAll() {
        return em.createQuery("SELECT e FROM Event e ORDER BY e.startDateTime, e.id", Event.class)
                .getResultList();
    }

    public List<Event> findByVenue(long venueId) {
        return em.createQuery("""
                SELECT e FROM Event e WHERE e.venue.id = :venueId
                ORDER BY e.startDateTime, e.id
                """, Event.class)
                .setParameter("venueId", venueId)
                .getResultList();
    }

    public List<Event> findByCategory(long categoryId) {
        return em.createQuery("""
                SELECT e FROM Event e WHERE e.category.id = :categoryId
                ORDER BY e.startDateTime, e.id
                """, Event.class)
                .setParameter("categoryId", categoryId)
                .getResultList();
    }

    /** Half-open intervals allow adjacent bookings. Pass null for a new event. */
    public boolean hasVenueConflict(long venueId, LocalDateTime start, LocalDateTime end, Long excludedId) {
        return em.createQuery("""
                SELECT COUNT(e) FROM com.eventra.model.Event e
                WHERE e.venue.id = :venueId AND e.status <> :cancelled
                  AND e.startDateTime < :endTime AND e.endDateTime > :startTime
                  AND (:excludedId IS NULL OR e.id <> :excludedId)
                """, Long.class)
                .setParameter("venueId", venueId)
                .setParameter("cancelled", EventStatus.CANCELLED)
                .setParameter("startTime", start)
                .setParameter("endTime", end)
                .setParameter("excludedId", excludedId)
                .getSingleResult() > 0;
    }

    public boolean hasOversizedEvent(long venueId, int capacity, LocalDateTime now) {
        return minimumVenueCapacity(venueId, now) > capacity;
    }

    public int minimumVenueCapacity(long venueId, LocalDateTime now) {
        Integer maximum = em.createQuery("""
                SELECT MAX(e.capacity) FROM com.eventra.model.Event e
                WHERE e.venue.id = :venueId AND e.status <> :cancelled AND e.endDateTime > :now
                """, Integer.class)
                .setParameter("venueId", venueId)
                .setParameter("cancelled", EventStatus.CANCELLED)
                .setParameter("now", now)
                .getSingleResult();
        return maximum == null ? 1 : Math.max(1, maximum);
    }

    public boolean hasRegistrations(long eventId) {
        return em.createQuery("SELECT COUNT(r) FROM com.eventra.model.Registration r WHERE r.event.id = :eventId", Long.class)
                .setParameter("eventId", eventId)
                .getSingleResult() > 0;
    }

    /** Requires a managed Event in the caller's write transaction. */
    public void delete(Event event) {
        DaoSupport.requireManaged(em, event);
        if (hasRegistrations(event.getId())) {
            throw new IllegalStateException("Cannot delete an event with associated registrations.");
        }
        event.unlinkFromParentsForDeletion();
        em.remove(event);
    }
}
