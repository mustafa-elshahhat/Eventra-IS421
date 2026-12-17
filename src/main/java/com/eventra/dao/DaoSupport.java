package com.eventra.dao;

import java.util.Locale;
import java.util.Optional;

import javax.persistence.EntityManager;
import javax.persistence.NoResultException;
import javax.persistence.TypedQuery;

final class DaoSupport {
    private DaoSupport() {
    }

    static String normalize(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }

    static void requireManaged(EntityManager em, Object entity) {
        if (!em.contains(entity)) {
            throw new IllegalArgumentException("The entity must be managed by this EntityManager.");
        }
    }

    // A missing result is expected. Duplicate matches and provider failures must propagate.
    static <T> Optional<T> single(TypedQuery<T> query) {
        try {
            return Optional.of(query.getSingleResult());
        } catch (NoResultException missing) {
            return Optional.empty();
        }
    }
}
