package com.eventra.service;

import static com.eventra.service.BusinessException.Code.*;
import static com.eventra.service.ServiceChecks.*;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.eventra.dao.AttendeeDAO;
import com.eventra.model.Attendee;
import com.eventra.util.Database;

public final class AttendeeService {
    private final Clock clock;

    public AttendeeService() {
        this(Clock.systemUTC());
    }

    public AttendeeService(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public record Details(long id, String fullName, String email, String phone, LocalDateTime createdAt) {
        static Details from(Attendee item) {
            return new Details(item.getId(), item.getFullName(), item.getEmail(), item.getPhone(), item.getCreatedAt());
        }
    }

    public Details create(String fullName, String email, String phone) {
        return Database.inTransaction(em -> {
            AttendeeDAO dao = new AttendeeDAO(em);
            Attendee item = validate(() -> new Attendee(fullName, email, phone, now(clock)));
            checkUnique(dao, item, null);
            dao.create(item);
            em.flush();
            return Details.from(item);
        });
    }

    public Details get(Long id) {
        return Database.withEntityManager(em ->
                Details.from(require(id, "Attendee", new AttendeeDAO(em)::findById)));
    }

    public List<Details> list() {
        return Database.withEntityManager(em ->
                new AttendeeDAO(em).findAll().stream().map(Details::from).toList());
    }

    public Details update(Long id, String fullName, String email, String phone) {
        return update(id, fullName, email, phone, null);
    }

    public Details update(Long id, String fullName, String email, String phone, Details original) {
        return Database.inTransaction(em -> {
            AttendeeDAO dao = new AttendeeDAO(em);
            Attendee item = require(id, "Attendee", dao::findById);
            if (original != null) {
                record Contact(long id, String name, String email, String phone) {}
                checkSnapshot(new Contact(original.id(), original.fullName(), original.email(), original.phone()),
                        new Contact(item.getId(), item.getFullName(), item.getEmail(), item.getPhone()));
            }
            validate(() -> {
                item.setFullName(fullName);
                item.setEmail(email);
                item.setPhone(phone);
                return item;
            });
            checkUnique(dao, item, id);
            return Details.from(item);
        });
    }

    private static void checkUnique(AttendeeDAO dao, Attendee item, Long excludedId) {
        if (dao.emailExists(item.getEmail(), excludedId)) {
            throw new BusinessException(DUPLICATE, "This email address belongs to another attendee.");
        }
    }

    public void delete(Long id) {
        Database.inTransaction(em -> {
            AttendeeDAO dao = new AttendeeDAO(em);
            Attendee item = require(id, "Attendee", dao::findById);
            if (dao.hasRegistrations(id)) {
                throw new BusinessException(DELETE_RESTRICTED, "This attendee still has registrations.");
            }
            dao.delete(item);
            return null;
        });
    }
}
