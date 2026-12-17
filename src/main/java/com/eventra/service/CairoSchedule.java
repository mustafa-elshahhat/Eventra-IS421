package com.eventra.service;

import java.time.LocalDateTime;
import java.time.ZoneId;

/** Only user-selected appointment endpoints need a unique instant. */
public final class CairoSchedule {
    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    private CairoSchedule() {}

    public static void check(LocalDateTime value, String field) {
        int offsets = CAIRO.getRules().getValidOffsets(value).size();
        if (offsets == 0) {
            throw new IllegalArgumentException(field + " time does not exist in Cairo due to daylight saving. Choose another time.");
        }
        if (offsets > 1) {
            throw new IllegalArgumentException(field + " time occurs twice in Cairo due to daylight saving. Choose an unambiguous time.");
        }
    }
}
