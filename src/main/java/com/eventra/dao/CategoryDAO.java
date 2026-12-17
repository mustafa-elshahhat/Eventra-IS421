package com.eventra.dao;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.persistence.EntityManager;

import com.eventra.model.Category;

/** One instance per unit of work. The caller owns the manager and its transaction. */
public final class CategoryDAO {
    private final EntityManager em;

    public CategoryDAO(EntityManager em) {
        this.em = Objects.requireNonNull(em);
    }

    public void create(Category category) {
        em.persist(category);
    }

    public Optional<Category> findById(long id) {
        return Optional.ofNullable(em.find(Category.class, id));
    }

    public List<Category> findAll() {
        return em.createQuery("SELECT c FROM Category c ORDER BY c.name, c.id", Category.class)
                .getResultList();
    }

    public Optional<Category> findByName(String name) {
        return DaoSupport.single(em.createQuery("SELECT c FROM Category c WHERE LOWER(c.name) = :name", Category.class)
                .setParameter("name", DaoSupport.normalize(name)));
    }

    public boolean nameExists(String name, Long excludedId) {
        return em.createQuery("""
                SELECT COUNT(c) FROM com.eventra.model.Category c WHERE LOWER(c.name) = :name
                  AND (:excludedId IS NULL OR c.id <> :excludedId)
                """, Long.class)
                .setParameter("name", DaoSupport.normalize(name))
                .setParameter("excludedId", excludedId)
                .getSingleResult() > 0;
    }

    public boolean hasEvents(long categoryId) {
        return em.createQuery("SELECT COUNT(e) FROM com.eventra.model.Event e WHERE e.category.id = :categoryId", Long.class)
                .setParameter("categoryId", categoryId)
                .getSingleResult() > 0;
    }

    /** Requires a managed Category in the caller's write transaction. */
    public void delete(Category category) {
        DaoSupport.requireManaged(em, category);
        if (hasEvents(category.getId())) {
            throw new IllegalStateException("Cannot delete a category with associated events.");
        }
        em.remove(category);
    }
}
