package com.eventra.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.GeneratedValue;
import javax.persistence.Id;
import javax.persistence.ManyToOne;
import javax.persistence.NamedQueries;
import javax.persistence.NamedQuery;
import javax.persistence.OneToMany;

import com.eventra.model.enums.EventStatus;
import com.eventra.model.enums.RegistrationStatus;

@Entity
@NamedQueries({
    @NamedQuery(name = "Event.countActive",
            query = "SELECT COUNT(e) FROM com.eventra.model.Event e WHERE e.status <> ?1"),
    @NamedQuery(name = "Event.upcomingOverview", query = """
            SELECT COUNT(e), SUM(e.capacity), MIN(e.startDateTime), MAX(e.startDateTime)
            FROM com.eventra.model.Event e
            WHERE e.status = :scheduled AND e.startDateTime > :now
            """)
})
public class Event {
    @Id
    @GeneratedValue
    private Long id;

    private String title;
    private String description;
    private LocalDateTime startDateTime;
    private LocalDateTime endDateTime;
    private int capacity;
    private LocalDateTime createdAt;

    @Enumerated(EnumType.STRING)
    private EventStatus status = EventStatus.SCHEDULED;

    @ManyToOne(optional = false)
    private Venue venue;

    @ManyToOne(optional = false)
    private Category category;

    @OneToMany(mappedBy = "event")
    private List<Registration> registrations = new ArrayList<>();

    protected Event() {
    }

    public Event(String title, String description, LocalDateTime startDateTime,
            LocalDateTime endDateTime, int capacity, Venue venue, Category category) {
        this(title, description, startDateTime, endDateTime, capacity, venue, category, ModelValues.nowInCairo());
    }

    public Event(String title, String description, LocalDateTime startDateTime,
            LocalDateTime endDateTime, int capacity, Venue venue, Category category, LocalDateTime createdAt) {
        this.createdAt = Objects.requireNonNull(createdAt);
        setTitle(title);
        setDescription(description);
        setSchedule(startDateTime, endDateTime);
        setCapacity(capacity);
        Objects.requireNonNull(category, "Category");
        setVenue(venue);
        setCategory(category);
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = ModelValues.text(title, "Title", 3, 120);
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = ModelValues.description(description, 1000);
    }

    public LocalDateTime getStartDateTime() {
        return startDateTime;
    }

    public LocalDateTime getEndDateTime() {
        return endDateTime;
    }

    public void setSchedule(LocalDateTime start, LocalDateTime end) {
        Objects.requireNonNull(start, "Start date and time");
        Objects.requireNonNull(end, "End date and time");
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("The event must end after it starts.");
        }
        startDateTime = start;
        endDateTime = end;
    }

    public int getCapacity() {
        return capacity;
    }

    public void setCapacity(int capacity) {
        this.capacity = ModelValues.capacity(capacity);
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public EventStatus getStatus() {
        return status;
    }

    public void setStatus(EventStatus status) {
        this.status = Objects.requireNonNull(status, "Event status");
    }

    public Venue getVenue() {
        return venue;
    }

    public void setVenue(Venue venue) {
        Objects.requireNonNull(venue, "Venue");
        if (this.venue == venue) {
            return;
        }
        if (this.venue != null) {
            this.venue.removeEvent(this);
        }
        this.venue = venue;
        venue.addEvent(this);
    }

    public Category getCategory() {
        return category;
    }

    public void setCategory(Category category) {
        Objects.requireNonNull(category, "Category");
        if (this.category == category) {
            return;
        }
        if (this.category != null) {
            this.category.removeEvent(this);
        }
        this.category = category;
        category.addEvent(this);
    }

    public List<Registration> getRegistrations() {
        return Collections.unmodifiableList(registrations);
    }

    void addRegistration(Registration registration) {
        if (!registrations.contains(registration)) {
            registrations.add(registration);
        }
    }

    void removeRegistration(Registration registration) {
        registrations.remove(registration);
    }

    /** Only for permanent removal. Keep the required owning references intact. */
    public void unlinkFromParentsForDeletion() {
        venue.removeEvent(this);
        category.removeEvent(this);
    }

    public int getConfirmedRegistrationCount() {
        int count = 0;
        for (Registration registration : registrations) {
            if (registration.getStatus() == RegistrationStatus.CONFIRMED) {
                count++;
            }
        }
        return count;
    }

    public int getAvailableSeats() {
        return capacity - getConfirmedRegistrationCount();
    }

    public double getOccupancyPercentage() {
        return 100.0 * getConfirmedRegistrationCount() / capacity;
    }

    public boolean isFull() {
        return getAvailableSeats() <= 0;
    }

    public String getDisplayStatus(LocalDateTime now) {
        return displayStatus(status, startDateTime, endDateTime, now);
    }

    public static String displayStatus(EventStatus status, LocalDateTime startDateTime,
            LocalDateTime endDateTime, LocalDateTime now) {
        if (status == EventStatus.CANCELLED) {
            return "Cancelled";
        }
        if (now.isBefore(startDateTime)) {
            return "Upcoming";
        }
        return now.isBefore(endDateTime) ? "Ongoing" : "Completed";
    }
}
