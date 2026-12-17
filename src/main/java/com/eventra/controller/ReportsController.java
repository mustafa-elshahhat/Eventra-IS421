package com.eventra.controller;

import static com.eventra.controller.ReportView.*;
import static java.util.Comparator.*;

import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

import com.eventra.model.enums.RegistrationStatus;
import com.eventra.report.ReportData.*;
import com.eventra.report.ReportFilters.*;
import com.eventra.service.ReportService;
import com.eventra.service.ReportService.RegistrationRow;
import com.eventra.service.ReportTotals;
import com.eventra.util.AppSession;

import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;

public final class ReportsController {
    @FXML private VBox reportsPage;
    @FXML private StackPane reportHost;
    @FXML private Button occupancyTab, registrationsTab, venuesTab, categoriesTab;
    private final StackPane layer = new StackPane();
    private final Map<Button, ReportView<?>> views = new HashMap<>();
    private final ReportService reports = new ReportService();
    private EventOverlay popup;
    private AppSession session;
    private MainController main;
    private Button active;
    private ReportView<?> current;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);

    StackPane layer() { return layer; }

    void start(AppSession session, MainController main) {
        this.session = session;
        this.main = main;
        layer.setManaged(false);
        layer.setVisible(false);
        popup = new EventOverlay(reportsPage, reportsPage, layer);
        var tabs = List.of(occupancyTab, registrationsTab, venuesTab, categoriesTab);
        for (var tab : tabs) {
            tab.setOnAction(e -> select(tab));
            tab.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.LEFT || e.getCode() == KeyCode.RIGHT) {
                    int delta = e.getCode() == KeyCode.LEFT ? -1 : 1;
                    Button next = tabs.get(Math.floorMod(tabs.indexOf(tab) + delta, tabs.size()));
                    select(next);
                    next.requestFocus();
                    e.consume();
                } else if (e.getCode() == KeyCode.ENTER) {
                    select(tab);
                    e.consume();
                }
            });
        }
        select(occupancyTab);
    }

    private void select(Button tab) {
        if (popup.isOpen() || active == tab) return;
        if (current != null) {
            current.remember();
            current.stop();
            active.getStyleClass().remove("selected");
            active.setAccessibleText(active.getText());
        }
        active = tab;
        active.getStyleClass().add("selected");
        active.setAccessibleText(active.getText() + ", selected");
        current = views.computeIfAbsent(tab, key -> {
            if (key == occupancyTab) return occupancy();
            if (key == registrationsTab) return registrations();
            if (key == venuesTab) return venues();
            return categories();
        });
        reportHost.getChildren().setAll(current.node());
        current.load();
    }

    @FXML void refresh() { if (!popup.isOpen()) current.refresh(); }
    void focusSearch() { current.focusSearch(); }
    void stop() { views.values().forEach(ReportView::stop); }

    private static String number(long value) { return NumberFormat.getIntegerInstance(Locale.US).format(value); }
    private static String percent(double value) { return String.format(Locale.US, "%.1f%%", value); }
    private static Metric metric(String title, long value) { return new Metric(title, number(value)); }
    private static Long id(Choice item) { return item == null ? null : item.id(); }

    private static Label text(String value) {
        var label = new Label(value);
        label.setMinWidth(0);
        label.setTooltip(new Tooltip(value));
        return label;
    }

    private static Node date(LocalDateTime time) {
        return EventCells.lines(DAY.format(time), TIME.format(time), "event-date");
    }

    private static Node meter(Occupancy event) {
        if (event.displayStatus().equals("Cancelled")) return text("Closed");
        var rate = text(percent(event.occupancyPercentage()));
        var bar = new ProgressBar(event.occupancyPercentage() / 100);
        bar.setMinWidth(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.setAccessibleText(rate.getText() + " occupied");
        var box = new VBox(rate, bar);
        box.getStyleClass().add("seat-meter");
        box.setAlignment(Pos.CENTER_LEFT);
        EventCells.fullWarning(event.availableSeats() == 0, rate, bar);
        return box;
    }

    private ReportView<Occupancy> occupancy() {
        var view = new ReportView<Occupancy>(session, popup, "events", "Search event titles",
                "Only upcoming seats can be booked. Unused = allocated − confirmed. Cancelled events are excluded from seat totals.",
                Occupancy::eventId, main::openDetails, filter -> {
                    var status = filter.status() == 0 ? null : DisplayStatus.values()[filter.status() - 1];
                    var rows = reports.eventOccupancy(new Events(filter.search(), id(filter.first()), id(filter.second()),
                            filter.dates(), status));
                    var totals = ReportTotals.occupancy(rows);
                    var categories = reports.searchCategories(null).stream().map(c -> new Choice(c.id(), c.name(),
                            Objects.toString(c.description(), "No description"))).toList();
                    var venues = reports.searchVenues(null).stream().map(v -> new Choice(v.id(), v.name(),
                            v.address() + ", " + v.city())).toList();
                    return new Result<>(rows, List.of(metric("Matching events", totals.matches()),
                            metric("Allocated seats", totals.capacity()), metric("Confirmed", totals.confirmed()),
                            metric(status == DisplayStatus.UPCOMING ? "Available seats" : "Unused seats", totals.available()), new Metric("Occupancy", percent(totals.percentage()))),
                            0, categories, venues);
                });
        view.filters("All categories", "All venues", "All statuses", "Upcoming", "Ongoing", "Completed", "Cancelled");
        var title = view.column("Event", comparing(Occupancy::title, String.CASE_INSENSITIVE_ORDER),
                e -> EventCells.lines(e.title(), view.narrow() ? e.venueName() : e.categoryName(), "row-title"));
        view.column("Venue", comparing(Occupancy::venueName, String.CASE_INSENSITIVE_ORDER), e -> text(e.venueName()));
        view.column("Event date", comparing(Occupancy::start), e -> date(e.start()));
        view.column("Capacity", comparingInt(Occupancy::capacity), e -> text(number(e.capacity())));
        view.column("Confirmed", comparingLong(Occupancy::confirmed), e -> text(number(e.confirmed())));
        view.column("Unused", comparingLong(e -> "Cancelled".equals(e.displayStatus()) ? -1 : e.availableSeats()),
                e -> text("Cancelled".equals(e.displayStatus()) ? "—" : number(e.availableSeats())));
        view.column("Occupancy", comparingDouble(Occupancy::occupancyPercentage), ReportsController::meter);
        view.column("Status", comparing(Occupancy::displayStatus), EventCells::badge);
        view.layout(2, true, width -> {
            title.setText(view.narrow() ? "Event / Venue" : "Event");
            if (width < 785) {
                return new double[] {width - 542, 0, 106, 75, 88, 78, 94, 101};
            }
            double unit = Math.clamp(width / 1050, 0.9, 1.38);
            double fixed = 681 * unit;
            double rest = width - fixed;
            return new double[] {rest * (view.narrow() ? 1 : 0.56), view.narrow() ? 0 : rest * 0.44,
                    131 * unit, 94 * unit, 108 * unit, 97 * unit, 122 * unit, 129 * unit};
        });
        return view;
    }

    private ReportView<RegistrationRow> registrations() {
        var view = new ReportView<RegistrationRow>(session, popup, "registrations", "Search names or emails",
                "Dates filter registration time in Cairo. Unique attendees include people with cancelled registrations.",
                r -> r.booking().id(), main::openRegistration, filter -> {
                    var status = switch (filter.status()) {
                        case 1 -> RegistrationStatus.CONFIRMED;
                        case 2 -> RegistrationStatus.CANCELLED;
                        default -> null;
                    };
                    var data = reports.attendeeRegistrations(new Registrations(null, id(filter.first()), status,
                            filter.dates()), filter.search());
                    var totals = ReportTotals.registrations(data.rows());
                    var options = SearchPicker.orderedEvents(data.events()).stream().map(e -> new Choice(e.eventId(),
                            e.title(), EventDetailsController.DATE.format(e.start()) + " · " + e.venueName())).toList();
                    return new Result<>(data.rows(), List.of(metric("Registrations", totals.total()),
                            metric("Confirmed", totals.confirmed()), metric("Cancelled", totals.cancelled()),
                            metric("Unique attendees", totals.people())), 0, options, List.of());
                });
        view.filters("All events", null, "All statuses", "Confirmed", "Cancelled");
        view.column("Attendee", comparing(r -> r.booking().attendeeName(), String.CASE_INSENSITIVE_ORDER),
                r -> view.narrow() ? EventCells.lines(r.booking().attendeeName(), r.booking().email(), "row-title")
                        : strong(r.booking().attendeeName()));
        view.column("Email", comparing(r -> r.booking().email(), String.CASE_INSENSITIVE_ORDER), r -> text(r.booking().email()));
        view.column("Event", comparing(r -> r.booking().eventTitle(), String.CASE_INSENSITIVE_ORDER),
                r -> text(r.booking().eventTitle()));
        view.column("Event date", comparing(r -> r.event().start()), r -> date(r.event().start()));
        view.column("Registered on", comparing(r -> r.booking().registeredAt()), r -> date(r.booking().registeredAt()));
        view.column("Status", comparing(r -> r.booking().status()), r -> RegistrationActions.badge(r.booking().status()));
        view.layout(4, true, width -> {
            double unit = Math.clamp(width / 1020, 0.92, 1.45);
            double rest = width - 415 * unit;
            return new double[] {rest * (view.narrow() ? 0.51 : 0.27), view.narrow() ? 0 : rest * 0.37,
                    rest * (view.narrow() ? 0.49 : 0.36), 133 * unit, 151 * unit, 131 * unit};
        });
        return view;
    }

    private static Label strong(String value) {
        var label = text(value);
        label.getStyleClass().add("row-title");
        return label;
    }

    /** The scale comes from all matching records and stays fixed across pages. */
    private static Node comparison(long count, long maximum) {
        var bar = new ProgressBar(maximum == 0 ? 0 : (double) count / maximum);
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.setMinWidth(0);
        bar.setAccessibleText(count + " events, largest group " + maximum);
        HBox.setHgrow(bar, Priority.ALWAYS);
        var value = text(number(count));
        value.setMinWidth(Region.USE_PREF_SIZE);
        var row = new HBox(10, bar, value);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("comparison");
        var box = new VBox(row);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private ReportView<VenueUsage> venues() {
        var view = new ReportView<VenueUsage>(session, popup, "venues", "Search venue names",
                "Total events include cancellations. A venue is unused if it has no non-cancelled events in the period.",
                VenueUsage::venueId, id -> main.openCatalog(true, id), filter -> {
                    var data = reports.venueUtilization(null, filter.dates());
                    var cities = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    data.forEach(v -> cities.add(v.city()));
                    String term = filter.search().toLowerCase(Locale.ROOT);
                    var rows = data.stream().filter(v -> v.name().toLowerCase(Locale.ROOT).contains(term))
                            .filter(v -> filter.first() == null || filter.first().label().equalsIgnoreCase(v.city())).toList();
                    var totals = ReportTotals.venues(rows);
                    return new Result<>(rows, List.of(metric("Matching venues", totals.matches()),
                            metric("With events", totals.scheduled()), metric("Unused venues", totals.unused()),
                            metric("Total events", totals.events()), metric("Cancelled", totals.cancelled())),
                            totals.largest(), cities.stream().map(city -> new Choice(null, city, "City")).toList(), List.of());
                });
        view.filters("All cities", null);
        view.column("Venue", comparing(VenueUsage::name, String.CASE_INSENSITIVE_ORDER),
                v -> EventCells.lines(v.name(), v.city(), "row-title"));
        view.column("Max. seats", comparingInt(VenueUsage::capacity), v -> text(number(v.capacity())));
        view.column("Total events", comparingLong(VenueUsage::total), v -> comparison(v.total(), view.maximum()));
        view.column("Upcoming", comparingLong(VenueUsage::upcoming), v -> text(number(v.upcoming())));
        view.column("Ongoing", comparingLong(VenueUsage::ongoing), v -> text(number(v.ongoing())));
        view.column("Completed", comparingLong(VenueUsage::completed), v -> text(number(v.completed())));
        view.column("Cancelled", comparingLong(VenueUsage::cancelled), v -> text(number(v.cancelled())));
        view.layout(2, true, width -> {
            if (width < 785) {
                return new double[] {width - 550, 85, 110, 90, 82, 96, 87};
            }
            double unit = Math.clamp(width / 1050, 0.89, 1.42);
            double rest = width - 563 * unit;
            return new double[] {rest * 0.55, 116 * unit, rest * 0.45, 112 * unit, 101 * unit, 119 * unit, 115 * unit};
        });
        return view;
    }

    private ReportView<CategoryAnalysis> categories() {
        var view = new ReportView<CategoryAnalysis>(session, popup, "categories", "Search category names",
                "Active events include upcoming, ongoing and completed events. Cancelled events are excluded.",
                CategoryAnalysis::categoryId, id -> main.openCatalog(false, id), filter -> {
                    var rows = reports.categoryAnalysis(filter.search(), filter.dates());
                    var totals = ReportTotals.categories(rows);
                    return new Result<>(rows, List.of(metric("Categories", totals.matches()),
                            metric("Active events", totals.active()), metric("Upcoming events", totals.upcoming()),
                            metric("Confirmed registrations", totals.confirmed())), totals.largest(), List.of(), List.of());
                });
        view.filters(null, null);
        view.column("Category", comparing(CategoryAnalysis::name, String.CASE_INSENSITIVE_ORDER), c -> strong(c.name()));
        view.column("Active events", comparingLong(CategoryAnalysis::activeEvents), c -> comparison(c.activeEvents(), view.maximum()));
        view.column("Upcoming", comparingLong(CategoryAnalysis::upcoming), c -> text(number(c.upcoming())));
        view.column("Confirmed", comparingLong(CategoryAnalysis::confirmed), c -> text(number(c.confirmed())));
        view.column("Avg. capacity", comparingDouble(CategoryAnalysis::averageCapacity),
                c -> text(c.activeEvents() == 0 ? "—" : String.format(Locale.US, "%,.1f", c.averageCapacity())));
        view.layout(1, true, w -> new double[] {w * .23, w * .295, w * .15, w * .15, w * .175});
        return view;
    }
}
