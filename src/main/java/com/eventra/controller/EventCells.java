package com.eventra.controller;

import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Function;

import com.eventra.report.ReportData.EventListing;
import com.eventra.report.ReportData.Occupancy;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.scene.layout.HBox;
import javafx.scene.shape.Circle;

final class EventCells {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    private EventCells() {
    }

    static String schedule(Occupancy event) {
        return DATE.format(event.start()) + " · " + TIME.format(event.start()) + " – "
                + (sameDay(event) ? "" : DATE.format(event.end()) + " · ") + TIME.format(event.end());
    }

    private static boolean sameDay(Occupancy event) {
        return event.start().toLocalDate().equals(event.end().toLocalDate());
    }

    static Node date(Occupancy event) {
        LocalDateTime start = event.start(), end = event.end();
        String days = DATE.format(start);
        if (!sameDay(event)) {
            days = start.getYear() == end.getYear()
                    ? DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH).format(start) + " – " + DATE.format(end)
                    : DATE.format(start) + " – " + DATE.format(end);
        }
        var cell = lines(days, TIME.format(start) + " – " + TIME.format(end), "event-date");
        Tooltip.install(cell, new Tooltip(schedule(event)));
        return cell;
    }

    static VBox lines(String first, String second, String style) {
        var top = new Label(first);
        top.getStyleClass().add(style);
        var lower = new Label(second);
        lower.getStyleClass().add("detail-text");
        for (Label label : new Label[] {top, lower}) {
            label.setMinWidth(0);
            label.setMaxWidth(Double.MAX_VALUE);
            if (label.getText() != null && !label.getText().isBlank()) {
                label.setTooltip(new Tooltip(label.getText()));
            }
        }
        VBox box = new VBox(top, lower);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("two-line");
        return box;
    }

    static String seats(Occupancy event) {
        var format = NumberFormat.getIntegerInstance(Locale.US);
        return format.format(event.confirmed()) + " / " + format.format(event.capacity());
    }

    static HBox fullLine(Label value) {
        var full = new Label("Full");
        full.getStyleClass().add("full-tag");
        full.setMinWidth(Label.USE_PREF_SIZE);
        var line = new HBox(5, value, full);
        line.setAlignment(Pos.CENTER_LEFT);
        return line;
    }

    static void fullWarning(boolean full, Node... nodes) {
        for (var node : nodes) node.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("full"), full);
    }

    static Node capacity(Occupancy event) {
        if ("Cancelled".equals(event.displayStatus())) {
            return lines("Closed", event.capacity() + " seats", "closed");
        }
        var value = new Label(seats(event));
        value.setMinWidth(0);
        var bar = new ProgressBar(event.occupancyPercentage() / 100);
        fullWarning(event.availableSeats() == 0, bar, value);
        bar.setMinWidth(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        VBox box = new VBox(event.availableSeats() == 0 && "Upcoming".equals(event.displayStatus()) ? fullLine(value) : value, bar);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("seat-meter");
        Tooltip.install(box, new Tooltip(seats(event) + String.format(Locale.US, " · %.1f%%", event.occupancyPercentage())));
        return box;
    }

    static Label badge(Occupancy event) {
        var badge = new Label(event.displayStatus(), new Circle(3));
        badge.getStyleClass().addAll("badge", event.displayStatus().toLowerCase(Locale.ROOT));
        return badge;
    }

    static Button actions(EventListing item, BiConsumer<Button, EventListing> show) {
        var button = new Button("", new Icon("more"));
        button.getStyleClass().add("action-button");
        button.setAccessibleText("Actions for " + item.event().title());
        button.setTooltip(new Tooltip("Event actions"));
        button.setOnAction(e -> show.accept(button, item));
        return button;
    }

    static <T> TableCell<T, T> cell(Function<T, Node> graphic) {
        return new TableCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    return;
                }
                Node node = graphic.apply(item);
                if (node instanceof VBox box) {
                    box.prefWidthProperty().bind(widthProperty().subtract(22));
                    box.setMinWidth(0);
                }
                setGraphic(node);
            }
        };
    }
}
