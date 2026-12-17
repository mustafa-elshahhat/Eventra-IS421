package com.eventra.service;

import java.util.List;
import com.eventra.model.enums.RegistrationStatus;
import com.eventra.report.ReportData.*;
import com.eventra.service.ReportService.RegistrationRow;

/** Aggregate the complete filtered projection before the table orders or slices it. */
public final class ReportTotals {
    private ReportTotals() {}

    public record Seats(long matches, long capacity, long confirmed) {
        public long available() { return capacity - confirmed; }
        public double percentage() { return capacity == 0 ? 0 : 100.0 * confirmed / capacity; }
    }

    public static Seats occupancy(List<Occupancy> rows) {
        long capacity = 0, confirmed = 0;
        for (var row : rows) {
            if ("Cancelled".equals(row.displayStatus())) continue;
            capacity += row.capacity();
            confirmed += row.confirmed();
        }
        return new Seats(rows.size(), capacity, confirmed);
    }

    public record Signups(long total, long confirmed, long cancelled, long people) {}

    public static Signups registrations(List<RegistrationRow> rows) {
        long confirmed = rows.stream().filter(r -> r.booking().status() == RegistrationStatus.CONFIRMED).count();
        long people = rows.stream().mapToLong(r -> r.booking().attendeeId()).distinct().count();
        return new Signups(rows.size(), confirmed, rows.size() - confirmed, people);
    }

    public record Venues(long matches, long scheduled, long unused, long events, long cancelled, long largest) {}

    public static Venues venues(List<VenueUsage> rows) {
        long scheduled = rows.stream().filter(v -> v.total() > v.cancelled()).count();
        var events = rows.stream().mapToLong(VenueUsage::total).summaryStatistics();
        return new Venues(rows.size(), scheduled, rows.size() - scheduled, events.getSum(),
                rows.stream().mapToLong(VenueUsage::cancelled).sum(), Math.max(0, events.getMax()));
    }

    public record Categories(long matches, long active, long upcoming, long confirmed, long largest) {}

    public static Categories categories(List<CategoryAnalysis> rows) {
        var active = rows.stream().mapToLong(CategoryAnalysis::activeEvents).summaryStatistics();
        return new Categories(rows.size(), active.getSum(), rows.stream().mapToLong(CategoryAnalysis::upcoming).sum(),
                rows.stream().mapToLong(CategoryAnalysis::confirmed).sum(), Math.max(0, active.getMax()));
    }
}
