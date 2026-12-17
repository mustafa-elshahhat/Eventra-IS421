package com.eventra.dao;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.persistence.EntityManager;

import com.eventra.model.Registration;
import com.eventra.model.enums.RegistrationStatus;

/** One instance per unit of work. The caller owns the manager and its transaction. */
public final class RegistrationDAO {
    private final EntityManager em;

    public RegistrationDAO(EntityManager em) {
        this.em = Objects.requireNonNull(em);
    }

    public void create(Registration registration) {
        DaoSupport.requireManaged(em, registration.getEvent());
        DaoSupport.requireManaged(em, registration.getAttendee());
        em.persist(registration);
    }

    public Optional<Registration> findById(long id) {
        return Optional.ofNullable(em.find(Registration.class, id));
    }

    public List<Registration> findAll() {
        return em.createQuery("SELECT r FROM Registration r ORDER BY r.registeredAt, r.id", Registration.class)
                .getResultList();
    }

    public List<Registration> findByEvent(long eventId) {
        return em.createQuery("""
                SELECT r FROM Registration r WHERE r.event.id = :eventId
                ORDER BY r.registeredAt, r.id
                """, Registration.class)
                .setParameter("eventId", eventId)
                .getResultList();
    }

    public List<Registration> findByAttendee(long attendeeId) {
        return em.createQuery("""
                SELECT r FROM Registration r WHERE r.attendee.id = :attendeeId
                ORDER BY r.registeredAt, r.id
                """, Registration.class)
                .setParameter("attendeeId", attendeeId)
                .getResultList();
    }

    /** Includes cancelled registrations so the service can reuse an existing link. */
    public Optional<Registration> findByEventAndAttendee(long eventId, long attendeeId) {
        return DaoSupport.single(em.createQuery("""
                SELECT r FROM Registration r
                WHERE r.event.id = :eventId AND r.attendee.id = :attendeeId
                """, Registration.class)
                .setParameter("eventId", eventId)
                .setParameter("attendeeId", attendeeId));
    }

    public long countConfirmedByEvent(long eventId) {
        return em.createQuery("""
                SELECT COUNT(r) FROM com.eventra.model.Registration r
                WHERE r.event.id = :eventId AND r.status = :status
                """, Long.class)
                .setParameter("eventId", eventId)
                .setParameter("status", RegistrationStatus.CONFIRMED)
                .getSingleResult();
    }

    public List<Registration> findConfirmedByEvent(long eventId) {
        return em.createQuery("""
                SELECT r FROM Registration r
                WHERE r.event.id = :eventId AND r.status = :status
                ORDER BY r.registeredAt, r.id
                """, Registration.class)
                .setParameter("eventId", eventId)
                .setParameter("status", RegistrationStatus.CONFIRMED)
                .getResultList();
    }

    /** Requires a managed Registration in the caller's write transaction. */
    public void delete(Registration registration) {
        DaoSupport.requireManaged(em, registration);
        registration.unlinkFromParentsForDeletion();
        em.remove(registration);
    }
}
