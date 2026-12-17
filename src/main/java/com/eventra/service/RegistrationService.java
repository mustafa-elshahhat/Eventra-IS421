package com.eventra.service;

import static com.eventra.service.BusinessException.Code.*;
import static com.eventra.service.ServiceChecks.*;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.eventra.dao.AttendeeDAO;
import com.eventra.dao.EventDAO;
import com.eventra.dao.RegistrationDAO;
import com.eventra.model.Attendee;
import com.eventra.model.Event;
import com.eventra.model.Registration;
import com.eventra.model.enums.EventStatus;
import com.eventra.model.enums.RegistrationStatus;
import com.eventra.util.Database;

public final class RegistrationService {
    private final Clock clock;

    public RegistrationService() {
        this(Clock.systemUTC());
    }

    public RegistrationService(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public record Details(long id, long eventId, String eventTitle, LocalDateTime eventStart, String venueName,
            long attendeeId, String attendeeName, String email, RegistrationStatus status,
            LocalDateTime registeredAt, LocalDateTime cancelledAt) {
        static Details from(Registration link) {
            Event event = link.getEvent();
            Attendee attendee = link.getAttendee();
            return new Details(link.getId(), event.getId(), event.getTitle(), event.getStartDateTime(), event.getVenue().getName(),
                    attendee.getId(), attendee.getFullName(), attendee.getEmail(), link.getStatus(),
                    link.getRegisteredAt(), link.getCancelledAt());
        }
    }

    public Details get(Long id) {
        return Database.withEntityManager(em ->
                Details.from(require(id, "Registration", new RegistrationDAO(em)::findById)));
    }

    public List<Details> list() {
        return Database.withEntityManager(em -> snapshots(new RegistrationDAO(em).findAll()));
    }

    public List<Details> listByEvent(Long eventId) {
        return Database.withEntityManager(em -> {
            require(eventId, "Event", new EventDAO(em)::findById);
            return snapshots(new RegistrationDAO(em).findByEvent(eventId));
        });
    }

    public List<Details> listByAttendee(Long attendeeId) {
        return Database.withEntityManager(em -> {
            require(attendeeId, "Attendee", new AttendeeDAO(em)::findById);
            return snapshots(new RegistrationDAO(em).findByAttendee(attendeeId));
        });
    }

    private static List<Details> snapshots(List<Registration> links) {
        return links.stream().map(Details::from).toList();
    }

    public record Inspection(Details registration, EventService.Details event, AttendeeService.Details attendee) {}

    public Inspection inspect(Long id) {
        return Database.readSnapshot(em -> {
            var link = require(id, "Registration", new RegistrationDAO(em)::findById);
            return new Inspection(Details.from(link), EventService.Details.from(link.getEvent(), now(clock)),
                    AttendeeService.Details.from(link.getAttendee()));
        });
    }

    public Details register(Long eventId, Long attendeeId) {
        return register(eventId, attendeeId, true);
    }

    /** A new booking from the UI must never silently reactivate a record found at commit time. */
    public Details registerNew(Long eventId, Long attendeeId) {
        return register(eventId, attendeeId, false);
    }

    private Details register(Long eventId, Long attendeeId, boolean allowReactivation) {
        return Database.inTransaction(em -> {
            LocalDateTime time = now(clock);
            Event event = require(eventId, "Event", new EventDAO(em)::findById);
            Attendee attendee = require(attendeeId, "Attendee", new AttendeeDAO(em)::findById);
            Registration link = reserve(new RegistrationDAO(em), event, attendee, time, allowReactivation);
            em.flush();
            return Details.from(link);
        });
    }

    public Details reactivate(Long id) {
        return Database.inTransaction(em -> {
            LocalDateTime time = now(clock);
            RegistrationDAO links = new RegistrationDAO(em);
            Registration link = require(id, "Registration", links::findById);
            if (link.getStatus() != RegistrationStatus.CANCELLED) {
                throw new BusinessException(INVALID_STATE, "Only a cancelled registration can be reactivated.");
            }
            return Details.from(reserve(links, link.getEvent(), link.getAttendee(), time, true));
        });
    }

    // Both entry points check the pair and the last seat under the shared JVM write lock.
    private Registration reserve(RegistrationDAO links, Event event, Attendee attendee, LocalDateTime time, boolean allowReactivation) {
        requireUpcoming(event, time);
        Registration existing = links.findByEventAndAttendee(event.getId(), attendee.getId()).orElse(null);
        if (existing != null && existing.getStatus() == RegistrationStatus.CONFIRMED) {
            throw new BusinessException(DUPLICATE, "This attendee is already registered for the event.");
        }
        if (existing != null && !allowReactivation) {
            throw new BusinessException(CONFIRMATION_REQUIRED, "Review the cancelled registration before reactivating it.");
        }
        if (links.countConfirmedByEvent(event.getId()) >= event.getCapacity()) {
            throw new BusinessException(CAPACITY, "This event is full.");
        }
        if (existing != null) {
            if (time.isBefore(existing.getCancelledAt())) {
                throw new BusinessException(INVALID_STATE, "The current time precedes the cancellation time.");
            }
            existing.setStatus(RegistrationStatus.CONFIRMED, time);
            return existing;
        }
        Registration created = new Registration(event, attendee, time);
        links.create(created);
        return created;
    }

    public Details cancel(Long id) {
        return Database.inTransaction(em -> {
            LocalDateTime time = now(clock);
            Registration link = require(id, "Registration", new RegistrationDAO(em)::findById);
            requireUpcoming(link.getEvent(), time);
            cancelConfirmed(link, time);
            return Details.from(link);
        });
    }

    // Event cancellation calls this directly inside its own transaction.
    static void cancelConfirmed(Registration link, LocalDateTime time) {
        if (link.getStatus() != RegistrationStatus.CONFIRMED) {
            throw new BusinessException(INVALID_STATE, "This registration has already been cancelled.");
        }
        if (time.isBefore(link.getRegisteredAt())) {
            throw new BusinessException(INVALID_STATE, "The current time precedes the registration time.");
        }
        link.setStatus(RegistrationStatus.CANCELLED, time);
    }

    public void delete(Long id) {
        Database.inTransaction(em -> {
            RegistrationDAO links = new RegistrationDAO(em);
            Registration link = require(id, "Registration", links::findById);
            Event event = link.getEvent();
            if (link.getStatus() != RegistrationStatus.CANCELLED || event.getStatus() == EventStatus.CANCELLED
                    || !now(clock).isBefore(event.getStartDateTime())) {
                throw new BusinessException(DELETE_RESTRICTED,
                        "Only cancelled registrations for upcoming, active events can be deleted.");
            }
            links.delete(link);
            return null;
        });
    }
}
