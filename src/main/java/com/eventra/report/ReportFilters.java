package com.eventra.report;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.eventra.model.enums.RegistrationStatus;

/** Optional filters. Dates refer to Cairo calendar days, inclusive at both ends. */
public final class ReportFilters {
    private ReportFilters() {
    }

    public enum DisplayStatus {
        UPCOMING, ONGOING, COMPLETED, CANCELLED
    }

    public record Dates(LocalDate from, LocalDate through) {
        public static final Dates ALL = new Dates(null, null);

        public Dates {
            if (from != null && through != null && through.isBefore(from)) {
                throw new IllegalArgumentException("The end date must not precede the start date.");
            }
        }

        public LocalDateTime start() {
            return from == null ? null : from.atStartOfDay();
        }

        public LocalDateTime until() {
            return through == null || through.equals(LocalDate.MAX) ? null : through.plusDays(1).atStartOfDay();
        }
    }

    public record Events(String title, Long categoryId, Long venueId, Dates dates, DisplayStatus status) {
        public static final Events ALL = new Events(null, null, null, Dates.ALL, null);
        public static final Events UPCOMING = new Events(null, null, null, Dates.ALL, DisplayStatus.UPCOMING);

        public Events {
            dates = dates == null ? Dates.ALL : dates;
        }
    }

    public record Registrations(Long attendeeId, Long eventId, RegistrationStatus status, Dates dates) {
        public static final Registrations ALL = new Registrations(null, null, null, Dates.ALL);

        public Registrations {
            dates = dates == null ? Dates.ALL : dates;
        }
    }
}
