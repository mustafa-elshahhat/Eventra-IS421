package com.eventra.service;

import static com.eventra.service.BusinessException.Code.*;
import static com.eventra.service.ServiceChecks.*;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

import com.eventra.dao.EventDAO;
import com.eventra.dao.VenueDAO;
import com.eventra.model.Venue;
import com.eventra.util.Database;

public final class VenueService {
    private final Clock clock;

    public VenueService() {
        this(Clock.systemUTC());
    }

    public VenueService(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public record Details(long id, String name, String address, String city, int capacity) {
        static Details from(Venue item) {
            return new Details(item.getId(), item.getName(), item.getAddress(), item.getCity(), item.getCapacity());
        }
    }

    public Details create(String name, String address, String city, Integer capacity) {
        return Database.inTransaction(em -> {
            VenueDAO dao = new VenueDAO(em);
            Venue item = validate(() -> new Venue(name, address, city, positiveCapacity(capacity)));
            checkUnique(dao, item, null);
            dao.create(item);
            em.flush();
            return Details.from(item);
        });
    }

    public Details get(Long id) {
        return Database.withEntityManager(em ->
                Details.from(require(id, "Venue", new VenueDAO(em)::findById)));
    }

    public List<Details> list() {
        return Database.withEntityManager(em ->
                new VenueDAO(em).findAll().stream().map(Details::from).toList());
    }

    public Details update(Long id, String name, String address, String city, Integer capacity) {
        return update(id, name, address, city, capacity, null);
    }

    public Details update(Long id, String name, String address, String city, Integer capacity, Details original) {
        return Database.inTransaction(em -> {
            VenueDAO dao = new VenueDAO(em);
            Venue item = require(id, "Venue", dao::findById);
            ServiceChecks.checkSnapshot(original, Details.from(item));
            int oldCapacity = item.getCapacity();
            validate(() -> {
                item.setName(name);
                item.setAddress(address);
                item.setCity(city);
                item.setCapacity(positiveCapacity(capacity));
                return item;
            });
            checkUnique(dao, item, id);
            if (item.getCapacity() < oldCapacity) {
                int minimum = new EventDAO(em).minimumVenueCapacity(id, now(clock));
                if (capacity < minimum) {
                    throw new BusinessException(CAPACITY, "Keep at least " + minimum
                            + " seats for the largest upcoming or ongoing event.");
                }
            }
            return Details.from(item);
        });
    }

    private static void checkUnique(VenueDAO dao, Venue item, Long excludedId) {
        if (dao.exists(item.getName(), item.getAddress(), item.getCity(), excludedId)) {
            throw new BusinessException(DUPLICATE, "A venue with this name, address and city already exists.");
        }
    }

    public void delete(Long id) {
        Database.inTransaction(em -> {
            VenueDAO dao = new VenueDAO(em);
            Venue item = require(id, "Venue", dao::findById);
            if (dao.hasEvents(id)) {
                throw new BusinessException(DELETE_RESTRICTED, "This venue still has events.");
            }
            dao.delete(item);
            return null;
        });
    }
}
