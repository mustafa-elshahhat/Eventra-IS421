package com.eventra.model;

import java.time.LocalDateTime;
import java.util.Objects;

import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.GeneratedValue;
import javax.persistence.Id;
import javax.persistence.ManyToOne;

import com.eventra.model.enums.RegistrationStatus;

@Entity
public class Registration {
    @Id
    @GeneratedValue
    private Long id;

    @ManyToOne(optional = false)
    private Event event;

    @ManyToOne(optional = false)
    private Attendee attendee;

    private LocalDateTime registeredAt;
    private LocalDateTime cancelledAt;

    @Enumerated(EnumType.STRING)
    private RegistrationStatus status = RegistrationStatus.CONFIRMED;

    protected Registration() {
    }

    public Registration(Event event, Attendee attendee) {
        this(event, attendee, ModelValues.nowInCairo());
    }

    public Registration(Event event, Attendee attendee, LocalDateTime registeredAt) {
        this.event = Objects.requireNonNull(event, "Event");
        this.attendee = Objects.requireNonNull(attendee, "Attendee");
        this.registeredAt = Objects.requireNonNull(registeredAt);
        event.addRegistration(this);
        attendee.addRegistration(this);
    }

    public Long getId() {
        return id;
    }

    public Event getEvent() {
        return event;
    }

    public Attendee getAttendee() {
        return attendee;
    }

    /** Only for permanent removal. Cancellation keeps both links. */
    public void unlinkFromParentsForDeletion() {
        event.removeRegistration(this);
        attendee.removeRegistration(this);
    }

    public LocalDateTime getRegisteredAt() {
        return registeredAt;
    }

    public LocalDateTime getCancelledAt() {
        return cancelledAt;
    }

    public RegistrationStatus getStatus() {
        return status;
    }

    // Change the status and its timestamps together. Eligibility is checked by the service.
    public void setStatus(RegistrationStatus status) {
        setStatus(status, ModelValues.nowInCairo());
    }

    public void setStatus(RegistrationStatus status, LocalDateTime changedAt) {
        Objects.requireNonNull(status, "Registration status");
        Objects.requireNonNull(changedAt, "Change time");
        if (this.status == status) {
            return;
        }
        this.status = status;
        if (status == RegistrationStatus.CANCELLED) {
            cancelledAt = changedAt;
        } else {
            registeredAt = changedAt;
            cancelledAt = null;
        }
    }
}
