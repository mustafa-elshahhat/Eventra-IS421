package com.eventra.model;

import java.time.LocalDateTime;
import java.time.ZoneId;

final class ModelValues {
    private ModelValues() {
    }

    static LocalDateTime nowInCairo() {
        return LocalDateTime.now(ZoneId.of("Africa/Cairo"));
    }

    static String text(String value, String field, int min, int max) {
        if (value == null || (min > 0 && value.isBlank())) {
            throw new IllegalArgumentException(field + " is required.");
        }
        String trimmed = value.strip();
        if (trimmed.length() < min || trimmed.length() > max) {
            throw new IllegalArgumentException(field + " must contain " + min + " to " + max + " characters.");
        }
        return trimmed;
    }

    static String description(String value, int max) {
        return value == null ? null : text(value, "Description", 0, max);
    }

    static int capacity(int value) {
        if (value <= 0) {
            throw new IllegalArgumentException("Capacity must be positive.");
        }
        return value;
    }
}
