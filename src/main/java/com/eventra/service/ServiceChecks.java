package com.eventra.service;

import static com.eventra.service.BusinessException.Code.*;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;
import java.util.function.LongFunction;
import java.util.function.Supplier;

import com.eventra.model.Event;
import com.eventra.model.enums.EventStatus;

final class ServiceChecks {
    private ServiceChecks() {
    }

    static LocalDateTime now(Clock clock) {
        return LocalDateTime.ofInstant(clock.instant(), ZoneId.of("Africa/Cairo"));
    }

    static <T> T require(Long id, String label, LongFunction<Optional<T>> find) {
        if (id == null || id <= 0) {
            throw new BusinessException(INVALID_INPUT, "Select a valid " + label.toLowerCase(Locale.ROOT) + ".");
        }
        return find.apply(id).orElseThrow(() -> new BusinessException(NOT_FOUND, label + " was not found."));
    }

    static void checkSnapshot(Object original, Object current) {
        if (original != null && !original.equals(current)) {
            throw new BusinessException(STALE_EDIT, "This record was updated after you opened it. "
                    + "Reload the latest information before saving.");
        }
    }

    static int positiveCapacity(Integer value) {
        if (value == null || value <= 0) {
            throw new BusinessException(CAPACITY, "Capacity must be a positive number.");
        }
        return value;
    }

    static void requireUpcoming(Event event, LocalDateTime now) {
        if (event.getStatus() == EventStatus.CANCELLED) {
            throw new BusinessException(INVALID_STATE, "This event has been cancelled.");
        }
        if (!now.isBefore(event.getStartDateTime())) {
            throw new BusinessException(INVALID_STATE, "This event has already started.");
        }
    }

    // Translate only model input errors. Keep DAO calls outside this boundary.
    static <T> T validate(Supplier<T> modelOperation) {
        try {
            return modelOperation.get();
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(invalid);
        }
    }
}
