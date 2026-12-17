package com.eventra.dao;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.persistence.EntityManager;

import com.eventra.model.Venue;

/** One instance per unit of work. The caller owns the manager and its transaction. */
public final class VenueDAO {
    private final EntityManager em;

    public VenueDAO(EntityManager em) {
        this.em = Objects.requireNonNull(em);
    }

    public void create(Venue venue) {
        em.persist(venue);
    }

    public Optional<Venue> findById(long id) {
        return Optional.ofNullable(em.find(Venue.class, id));
    }

    public List<Venue> findAll() {
        return em.createQuery("SELECT v FROM Venue v ORDER BY v.name, v.id", Venue.class)
                .getResultList();
    }

    public boolean exists(String name, String address, String city, Long excludedId) {
        return em.createQuery("""
                SELECT COUNT(v) FROM com.eventra.model.Venue v
                WHERE LOWER(v.name) = :name AND LOWER(v.address) = :address AND LOWER(v.city) = :city
                  AND (:excludedId IS NULL OR v.id <> :excludedId)
                """, Long.class)
                .setParameter("name", DaoSupport.normalize(name))
                .setParameter("address", DaoSupport.normalize(address))
                .setParameter("city", DaoSupport.normalize(city))
                .setParameter("excludedId", excludedId)
                .getSingleResult() > 0;
    }

    public boolean hasEvents(long venueId) {
        return em.createQuery("SELECT COUNT(e) FROM com.eventra.model.Event e WHERE e.venue.id = :venueId", Long.class)
                .setParameter("venueId", venueId)
                .getSingleResult() > 0;
    }

    /** Requires a managed Venue in the caller's write transaction. */
    public void delete(Venue venue) {
        DaoSupport.requireManaged(em, venue);
        if (hasEvents(venue.getId())) {
            throw new IllegalStateException("Cannot delete a venue with associated events.");
        }
        em.remove(venue);
    }
}
