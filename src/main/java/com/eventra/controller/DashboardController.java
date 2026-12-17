package com.eventra.controller;

import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import com.eventra.model.enums.RegistrationStatus;
import com.eventra.report.ReportData.Booking;
import com.eventra.report.ReportData.CategoryCount;
import com.eventra.report.ReportData.Dashboard;
import com.eventra.report.ReportData.Occupancy;
import com.eventra.util.AppSession;

import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Circle;

public final class DashboardController {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH);
    private final NumberFormat number = NumberFormat.getIntegerInstance(Locale.US);

    @FXML private ScrollPane scroll;
    @FXML private VBox state, eventRows, recentRows, categoryRows, capacityPanel, categoryPanel, thirdMetric;
    @FXML private GridPane top, bottom, metrics;
    @FXML private HBox warning, occupancyLine;
    @FXML private Label total, upcoming, attendees, registrations, percentage, booked, available, warningText, message;
    @FXML private ProgressBar capacityBar;
    @FXML private ProgressIndicator spinner;
    @FXML private Button retry, viewEvents, createEvent, viewRegistrations;
    private MainController main;

    @FXML private Label totalCaption, metricHelp;

    void connect(MainController main) {
        metricHelp.setLabelFor(totalCaption);
        totalCaption.setOnMouseClicked(e -> totalCaption.requestFocus());
        this.main = main;
        viewRegistrations.setOnAction(e -> main.showRegistrations());
        createEvent.setOnAction(e -> main.openForm(null));
    }

    public void onViewEvents(Runnable action) {
        viewEvents.setOnAction(event -> action.run());
    }

    private AppSession session;
    private Task<Dashboard> pending;
    private boolean stacked;

    public void refresh(AppSession session) {
        this.session = session;
        cancel();
        showState(true);
        var task = new Task<Dashboard>() {
            @Override
            protected Dashboard call() throws Exception {
                return session.dashboard();
            }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            if (pending == task) {
                render(task.getValue());
            }
        });
        task.setOnFailed(event -> {
            if (pending == task) {
                System.err.println("Dashboard load failed: " + task.getException());
                showState(false);
            }
        });
        session.submit(task);
    }

    public void cancel() {
        if (pending != null) {
            pending.cancel(false);
            pending = null;
        }
    }

    @FXML
    private void retry() {
        refresh(session);
    }

    private void showState(boolean loading) {
        scroll.setVisible(false);
        state.setVisible(true);
        spinner.setVisible(loading);
        spinner.setManaged(loading);
        retry.setVisible(!loading);
        retry.setManaged(!loading);
        message.setText(loading ? "Loading dashboard…" : "Could not load the dashboard. Please try again.");
    }

    private void render(Dashboard data) {
        metric(total, data.totalEvents());
        metric(upcoming, data.upcomingCount());
        metric(attendees, data.attendees());
        metric(registrations, data.confirmed());
        boolean hasCapacity = data.capacity() > 0;
        occupancyLine.setVisible(hasCapacity);
        occupancyLine.setManaged(hasCapacity);
        capacityBar.setVisible(hasCapacity);
        capacityBar.setManaged(hasCapacity);
        percentage.setText(String.format(Locale.US, "%.1f%%", data.occupancyPercentage()));
        capacityBar.setProgress(data.occupancyPercentage() / 100);
        booked.setText(hasCapacity ? number.format(data.confirmed()) + " of " + number.format(data.capacity())
                + " seats booked" : "No upcoming seats to track");
        available.setVisible(hasCapacity);
        available.setManaged(hasCapacity);
        booked.setTooltip(new Tooltip(booked.getText()));
        available.setText(number.format(data.availableSeats()) + (data.availableSeats() == 1
                ? " seat available" : " seats available"));
        warning.setManaged(data.nearlyFull() > 0);
        warning.setVisible(warning.isManaged());
        warningText.setText(number.format(data.nearlyFull()) + (data.nearlyFull() == 1
                ? " event nearly full" : " events nearly full"));

        eventRows.getChildren().clear();
        for (Occupancy item : data.upcomingEvents()) {
            eventRows.getChildren().add(eventRow(item));
        }
        if (data.upcomingEvents().isEmpty()) {
            eventRows.getChildren().add(empty("calendar", "No upcoming events", "New events will appear here."));
        }
        showRegistrations(data.recentRegistrations());
        showCategories(data.byCategory());
        state.setVisible(false);
        scroll.setVisible(true);
    }

    private void metric(Label label, long value) {
        String full = number.format(value);
        label.setText(value < 1_000_000 ? full
                : NumberFormat.getCompactNumberInstance(Locale.US, NumberFormat.Style.SHORT).format(value));
        label.setTooltip(new Tooltip(label == total ? full + " events · Cancelled events excluded" : full));
        label.setMinWidth(0);
    }

    private HBox eventRow(Occupancy item) {
        var start = item.start();
        String month = MONTH.format(start).toUpperCase(Locale.ENGLISH);
        var date = new VBox(label(String.format(Locale.US, "%02d", start.getDayOfMonth()), "day"),
                label(String.join("\u2009", month.split("")), "month"));
        date.setAlignment(Pos.CENTER);
        date.setFillWidth(false);
        date.setMinWidth(Region.USE_PREF_SIZE);
        date.getStyleClass().add("date");
        Region divider = new Region();
        divider.getStyleClass().add("date-rule");
        var details = new VBox(label(item.title(), "event-title"),
                label(item.venueName() + " · " + TIME.format(start), "metadata"));
        details.setMinWidth(0);
        details.setAlignment(Pos.CENTER_LEFT);
        details.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(details, Priority.ALWAYS);
        var bar = new ProgressBar(item.occupancyPercentage() / 100);
        bar.setMinWidth(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        var seats = new VBox(label(number.format(item.confirmed()) + " / " + number.format(item.capacity()),
                "seats"), bar);
        seats.getStyleClass().add("event-progress");
        seats.setMinWidth(Region.USE_PREF_SIZE);
        var more = new Button("", new Icon("chevron-right"));
        more.setAccessibleText("Details for " + item.title());
        more.getStyleClass().add("details");
        more.setOnAction(e -> main.openDetails(item.eventId()));
        if (item.availableSeats() == 0) {
            seats.getChildren().set(0, EventCells.fullLine((Label) seats.getChildren().getFirst()));
        }
        HBox row = new HBox(date, divider, details, seats, more);
        row.getStyleClass().add("event-row");
        row.setOnMouseClicked(e -> {
            if (row.getScene() != null && e.isStillSincePress() && e.getButton() == javafx.scene.input.MouseButton.PRIMARY) {
                main.openDetails(item.eventId());
            }
        });
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private void showRegistrations(List<Booking> bookings) {
        var children = recentRows.getChildren();
        children.clear();
        if (bookings.isEmpty()) {
            children.add(empty("clipboard-list", "No registrations yet", "Recent sign-ups will appear here."));
            return;
        }
        children.add(tableRow(label("Attendee", "column"), label("Event", "column"), label("Status", "column")));
        for (Booking booking : bookings) {
            boolean confirmed = booking.status() == RegistrationStatus.CONFIRMED;
            Label badge = label(confirmed ? "Confirmed" : "Cancelled", "badge");
            badge.getStyleClass().add(confirmed ? "confirmed" : "cancelled");
            badge.setMaxWidth(Region.USE_PREF_SIZE);
            badge.setGraphic(new Circle(3.5));
            var row = tableRow(label(booking.attendeeName(), "cell-text"), label(booking.eventTitle(), "cell-text"), badge);
            row.getStyleClass().add("recent-link");
            row.setFocusTraversable(true);
            row.setAccessibleText(booking.attendeeName() + ", " + booking.eventTitle() + ", " + badge.getText());
            row.setOnMouseClicked(e -> main.openRegistration(booking.id()));
            row.setOnKeyPressed(e -> {
                if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                    e.consume();
                    main.openRegistration(booking.id());
                }
            });
            children.add(row);
        }
    }

    private static GridPane tableRow(Label attendee, Label event, Label status) {
        GridPane row = new GridPane();
        row.getStyleClass().add("registration-row");
        row.getColumnConstraints().addAll(column(33), column(41), column(26));
        row.addRow(0, attendee, event, status);
        return row;
    }

    private void showCategories(List<CategoryCount> categories) {
        var children = categoryRows.getChildren();
        children.clear();
        if (categories.isEmpty()) {
            children.add(empty("tag", "No categories to compare", "Schedule an event to see its category."));
            return;
        }
        long largest = categories.stream().mapToLong(CategoryCount::count).max().orElse(1);
        for (CategoryCount category : categories) {
            GridPane row = new GridPane();
            row.getStyleClass().add("category-row");
            row.getColumnConstraints().addAll(column(31), column(57), column(12));
            ProgressBar bar = new ProgressBar((double) category.count() / largest);
            bar.setMinWidth(0);
            bar.setMaxWidth(Double.MAX_VALUE);
            Label count = label(number.format(category.count()), "count");
            count.setTooltip(new Tooltip(count.getText()));
            count.setAlignment(Pos.CENTER_RIGHT);
            row.addRow(0, label(category.name(), "cell-text"), bar, count);
            children.add(row);
        }
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        label.setMinWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
        if (!text.isBlank()) {
            label.setTooltip(new Tooltip(text));
        }
        return label;
    }

    private static VBox empty(String icon, String title, String description) {
        var box = new VBox(new Icon(icon), label(title, "empty-title"), label(description, "secondary"));
        box.getStyleClass().add("empty");
        return box;
    }

    private static ColumnConstraints column(double percent) {
        var column = new ColumnConstraints();
        column.setPercentWidth(percent);
        return column;
    }

    public void setStacked(boolean value) {
        if (stacked == value) {
            return;
        }
        stacked = value;
        thirdMetric.getStyleClass().setAll(value ? List.of("kpi") : List.of("kpi", "divided"));
        for (GridPane grid : List.of(top, bottom)) {
            grid.getColumnConstraints().setAll(column(value ? 100 : 60), column(value ? 0 : 40));
            grid.pseudoClassStateChanged(PseudoClass.getPseudoClass("stacked"), value);
        }
        for (Node panel : List.of(capacityPanel, categoryPanel)) {
            GridPane.setConstraints(panel, value ? 0 : 1, value ? 1 : 0);
        }
        for (int i = 0; i < 4; i++) {
            GridPane.setConstraints(metrics.getChildren().get(i), value ? i % 2 : i, value ? i / 2 : 0);
            metrics.getColumnConstraints().get(i).setPercentWidth(value ? (i < 2 ? 50 : 0) : List.of(24,25,24,27).get(i));
        }
    }
}
