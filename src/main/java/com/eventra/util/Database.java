package com.eventra.util;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.EntityTransaction;
import javax.persistence.FlushModeType;
import javax.persistence.Persistence;

public final class Database {
    public static final Path FILE = Path.of("data", "eventra.odb");
    private static EntityManagerFactory factory;

    private Database() {
    }

    public static synchronized void initialize() {
        if (factory != null && factory.isOpen()) {
            return;
        }
        initialize(FILE);
    }

    // Tests supply a temporary file without changing the application's default path.
    static synchronized void initialize(Path file) {
        if (factory != null && factory.isOpen()) {
            throw new IllegalStateException("Close the current database before opening another file.");
        }
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot create the database directory", failure);
        }
        factory = Persistence.createEntityManagerFactory(file.toString());
    }

    private static synchronized EntityManager openManager() {
        if (factory == null || !factory.isOpen()) {
            throw new IllegalStateException("Initialize the database before starting work.");
        }
        return factory.createEntityManager();
    }

    /** One manager per unit of work. Finish loading any required data before returning. */
    public static <T> T withEntityManager(Function<EntityManager, T> work) {
        EntityManager manager = openManager();
        try {
            return work.apply(manager);
        } finally {
            manager.close();
        }
    }

    /** Keep a multi-query report together with respect to writes from this application. */
    public static synchronized <T> T readSnapshot(Function<EntityManager, T> work) {
        return withEntityManager(work);
    }

    /** The service passes this manager to every DAO involved in the same operation. */
    public static synchronized <T> T inTransaction(Function<EntityManager, T> work) {
        return withEntityManager(manager -> {
            // Queries in this unit of work must see earlier writes before commit.
            manager.setFlushMode(FlushModeType.AUTO);
            EntityTransaction transaction = manager.getTransaction();
            try {
                transaction.begin();
                T result = work.apply(manager);
                transaction.commit();
                return result;
            } catch (RuntimeException | Error failure) {
                try {
                    if (transaction.isActive()) {
                        transaction.rollback();
                    }
                } catch (RuntimeException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        });
    }

    /** Call after the application has finished all units of work. */
    public static synchronized void shutdown() {
        if (factory != null && factory.isOpen()) {
            factory.close();
        }
        factory = null;
    }
}
