package com.eventra.dao;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.persistence.EntityManager;

import com.eventra.model.Attendee;

/** One instance per unit of work. The caller owns the manager and its transaction. */
public final class AttendeeDAO {
    private final EntityManager em;

    public AttendeeDAO(EntityManager em) {
        this.em = Objects.requireNonNull(em);
    }

    public void create(Attendee attendee) {
        em.persist(attendee);
    }

    public Optional<Attendee> findById(long id) {
        return Optional.ofNullable(em.find(Attendee.class, id));
    }

    public List<Attendee> findAll() {
        return em.createQuery("SELECT a FROM Attendee a ORDER BY a.fullName, a.id", Attendee.class)
                .getResultList();
    }

    public Optional<Attendee> findByEmail(String email) {
        return DaoSupport.single(em.createQuery("SELECT a FROM Attendee a WHERE a.email = :email", Attendee.class)
                .setParameter("email", DaoSupport.normalize(email)));
    }

    public boolean emailExists(String email, Long excludedId) {
        return em.createQuery("""
                SELECT COUNT(a) FROM com.eventra.model.Attendee a WHERE a.email = :email
                  AND (:excludedId IS NULL OR a.id <> :excludedId)
                """, Long.class)
                .setParameter("email", DaoSupport.normalize(email))
                .setParameter("excludedId", excludedId)
                .getSingleResult() > 0;
    }

    public boolean hasRegistrations(long attendeeId) {
        return em.createQuery("SELECT COUNT(r) FROM com.eventra.model.Registration r WHERE r.attendee.id = :attendeeId", Long.class)
                .setParameter("attendeeId", attendeeId)
                .getSingleResult() > 0;
    }

    /** Requires a managed Attendee in the caller's write transaction. */
    public void delete(Attendee attendee) {
        DaoSupport.requireManaged(em, attendee);
        if (hasRegistrations(attendee.getId())) {
            throw new IllegalStateException("Cannot delete an attendee with associated registrations.");
        }
        em.remove(attendee);
    }
}
