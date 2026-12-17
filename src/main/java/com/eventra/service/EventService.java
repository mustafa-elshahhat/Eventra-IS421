package com.eventra.service;

import static com.eventra.service.BusinessException.Code.*;
import static com.eventra.service.ServiceChecks.*;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.eventra.dao.CategoryDAO;
import com.eventra.dao.EventDAO;
import com.eventra.dao.RegistrationDAO;
import com.eventra.dao.VenueDAO;
import com.eventra.model.Category;
import com.eventra.model.Event;
import com.eventra.model.Registration;
import com.eventra.model.Venue;
import com.eventra.model.enums.EventStatus;
import com.eventra.util.Database;

public final class EventService {
    private final Clock clock;

    public EventService() {
        this(Clock.systemUTC());
    }

    public EventService(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public record Input(String title, String description, LocalDateTime start, LocalDateTime end,
            Integer capacity, Long venueId, Long categoryId) {
    }

    public record Details(long id, String title, String description, LocalDateTime start, LocalDateTime end,
            int capacity, long venueId, String venueName, long categoryId, String categoryName,
            EventStatus status, String displayStatus, LocalDateTime createdAt, int confirmedCount, boolean canDelete) {
        static Details from(Event event, LocalDateTime now) {
            Venue venue = event.getVenue();
            Category category = event.getCategory();
            return new Details(event.getId(), event.getTitle(), event.getDescription(), event.getStartDateTime(),
                    event.getEndDateTime(), event.getCapacity(), venue.getId(), venue.getName(),
                    category.getId(), category.getName(), event.getStatus(), event.getDisplayStatus(now),
                    event.getCreatedAt(), event.getConfirmedRegistrationCount(),
                    EventService.canDelete(event.getStartDateTime(), now, !event.getRegistrations().isEmpty()));
        }

        public int availableSeats() {
            return capacity - confirmedCount;
        }

        public double occupancyPercentage() {
            return 100.0 * confirmedCount / capacity;
        }
    }

    public Details create(Input input) {
        return save(null, input, null, null);
    }

    public Details get(Long id) {
        return Database.withEntityManager(em ->
                Details.from(require(id, "Event", new EventDAO(em)::findById), now(clock)));
    }

    public List<Details> list() {
        return Database.withEntityManager(em -> snapshots(new EventDAO(em).findAll()));
    }

    public List<Details> listByVenue(Long venueId) {
        return Database.withEntityManager(em -> {
            require(venueId, "Venue", new VenueDAO(em)::findById);
            return snapshots(new EventDAO(em).findByVenue(venueId));
        });
    }

    public List<Details> listByCategory(Long categoryId) {
        return Database.withEntityManager(em -> {
            require(categoryId, "Category", new CategoryDAO(em)::findById);
            return snapshots(new EventDAO(em).findByCategory(categoryId));
        });
    }

    private List<Details> snapshots(List<Event> events) {
        LocalDateTime time = now(clock);
        return events.stream().map(event -> Details.from(event, time)).toList();
    }

    public Details update(Long id, Input input) {
        return update(id, input, null);
    }

    /** On confirmation, resubmit the number of affected attendees shown to the user. */
    public Details update(Long id, Input input, Integer acknowledgedCount) {
        return update(id, input, acknowledgedCount, null);
    }

    public Details update(Long id, Input input, Integer acknowledgedCount, Details original) {
        if (id == null) {
            throw new BusinessException(INVALID_INPUT, "Select an event to edit.");
        }
        return save(id, input, acknowledgedCount, original);
    }

    private Details save(Long id, Input input, Integer acknowledgedCount, Details original) {
        return Database.inTransaction(em -> {
            LocalDateTime time = now(clock);
            EventDAO events = new EventDAO(em);
            Event event = id == null ? null : require(id, "Event", events::findById);
            if (event != null) {
                requireUpcoming(event, time);
                if (original != null) {
                    // Counts and parent labels can change independently of the schedule.
                    var expected = new Input(original.title(), original.description(), original.start(), original.end(),
                            original.capacity(), original.venueId(), original.categoryId());
                    var current = new Input(event.getTitle(), event.getDescription(), event.getStartDateTime(),
                            event.getEndDateTime(), event.getCapacity(), event.getVenue().getId(), event.getCategory().getId());
                    checkSnapshot(original.id(), event.getId());
                    checkSnapshot(expected, current);
                }
            }
            if (input == null || input.start() == null || input.end() == null) {
                throw new BusinessException(INVALID_INPUT, "Enter the event start and end times.");
            }
            validate(() -> {
                CairoSchedule.check(input.start(), "Start");
                CairoSchedule.check(input.end(), "End");
                return input;
            });
            if (!input.start().isAfter(time)) {
                throw new BusinessException(INVALID_INPUT, "The event must start in the future.");
            }
            Venue venue = require(input.venueId(), "Venue", new VenueDAO(em)::findById);
            Category category = require(input.categoryId(), "Category", new CategoryDAO(em)::findById);
            int seats = positiveCapacity(input.capacity());
            if (seats > venue.getCapacity()) {
                throw new BusinessException(CAPACITY, "This venue allows at most " + venue.getCapacity() + " seats.");
            }

            boolean rescheduled = event != null && (!event.getStartDateTime().equals(input.start())
                    || !event.getEndDateTime().equals(input.end()));
            long confirmed = event == null ? 0 : new RegistrationDAO(em).countConfirmedByEvent(id);
            if (seats < confirmed) {
                throw new BusinessException(CAPACITY, "At least " + confirmed + " seats are already booked.");
            }

            Event saved = validate(() -> {
                if (event == null) {
                    return new Event(input.title(), input.description(), input.start(), input.end(),
                            seats, venue, category, time);
                }
                event.setTitle(input.title());
                event.setDescription(input.description());
                event.setSchedule(input.start(), input.end());
                event.setCapacity(seats);
                event.setVenue(venue);
                event.setCategory(category);
                return event;
            });
            if (events.hasVenueConflict(venue.getId(), input.start(), input.end(), id)) {
                throw new BusinessException(SCHEDULE_CONFLICT, "The venue is already booked during this time.");
            }
            if (rescheduled && confirmed > 0 && (acknowledgedCount == null || acknowledgedCount != confirmed)) {
                throw new BusinessException(CONFIRMATION_REQUIRED,
                        "This schedule change affects " + confirmed
                                + (confirmed == 1 ? " confirmed registration." : " confirmed registrations.")
                                + " Continue?");
            }
            if (event == null) {
                events.create(saved);
                em.flush();
            }
            return Details.from(saved, time);
        });
    }

    public Details cancel(Long id) {
        return Database.inTransaction(em -> {
            LocalDateTime time = now(clock);
            Event event = require(id, "Event", new EventDAO(em)::findById);
            requireUpcoming(event, time);
            event.setStatus(EventStatus.CANCELLED);
            for (Registration link : new RegistrationDAO(em).findConfirmedByEvent(id)) {
                RegistrationService.cancelConfirmed(link, time);
            }
            return Details.from(event, time);
        });
    }

    static boolean canDelete(LocalDateTime start, LocalDateTime now, boolean hasRegistrations) {
        return start.isAfter(now) && !hasRegistrations;
    }

    public void delete(Long id) {
        Database.inTransaction(em -> {
            EventDAO events = new EventDAO(em);
            Event event = require(id, "Event", events::findById);
            if (!canDelete(event.getStartDateTime(), now(clock), events.hasRegistrations(id))) {
                throw new BusinessException(DELETE_RESTRICTED,
                        "Only events with no registrations can be deleted before their start.");
            }
            events.delete(event);
            return null;
        });
    }
}
