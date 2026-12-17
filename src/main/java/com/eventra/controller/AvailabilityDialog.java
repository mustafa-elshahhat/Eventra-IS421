package com.eventra.controller;

import java.time.*;
import java.time.format.*;
import java.util.Locale;
import java.util.function.Consumer;
import com.eventra.service.CairoSchedule;
import com.eventra.service.ReportService.Availability;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.converter.LocalDateStringConverter;

final class AvailabilityDialog {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm", Locale.US)
            .withResolverStyle(ResolverStyle.STRICT);

    private static DatePicker picker(String id, LocalDate value) {
        var date = new DatePicker(value);
        date.setEditable(false);
        date.setId(id);
        date.setAccessibleText(id.equals("slotFrom") ? "Start date" : "End date");
        date.setConverter(new LocalDateStringConverter(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US), null));
        date.setMaxWidth(Double.MAX_VALUE);
        return date;
    }

    private static TextField input(String id, String text, String label) {
        var field = new TextField(text);
        field.setId(id);
        field.setAccessibleText(label);
        field.setPromptText("HH:mm");
        field.setPrefColumnCount(7);
        return field;
    }

    private static VBox field(String title, Control control) {
        var box = new VBox(6, new Label(title), control);
        box.getStyleClass().add("field");
        HBox.setHgrow(box, Priority.ALWAYS);
        return box;
    }

    private static HBox dateRow(String name, DatePicker date, TextField time) {
        var clock = field(name + " time", time);
        HBox.setHgrow(clock, Priority.NEVER);
        return new HBox(14, field(name + " date", date), clock);
    }

    static void show(EventOverlay popup, Clock clock, Availability selected, String minimum, Consumer<Availability> filter) {
        var cairo = ZoneId.of("Africa/Cairo");
        var start = selected == null ? LocalDate.now(clock.withZone(cairo)).plusDays(1).atTime(10, 0) : selected.start();
        var end = selected == null ? start.plusHours(2) : selected.end();
        var from = picker("slotFrom", start.toLocalDate());
        var through = picker("slotThrough", end.toLocalDate());
        var begin = input("slotStart", start.toLocalTime().toString(), "Start time");
        var finish = input("slotEnd", end.toLocalTime().toString(), "End time");
        var seats = input("slotMinimum", minimum.isBlank() ? "1" : minimum, "Minimum capacity");
        seats.setPromptText("Seats");
        var error = new Label();
        error.setId("slotError");
        error.getStyleClass().add("field-error");
        error.setWrapText(true);
        error.managedProperty().bind(error.textProperty().isNotEmpty());
        var close = new Button("Cancel");
        close.setId("cancelSlot");
        close.getStyleClass().add("secondary-button");
        close.setOnAction(e -> popup.close());
        var find = new Button("Find venues");
        find.getStyleClass().add("primary");
        find.setId("findVenues");
        find.setOnAction(e -> {
            Node focus = from;
            try {
                if (from.getValue() == null || through.getValue() == null)
                    throw new IllegalArgumentException("Choose both dates.");
                focus = begin;
                var a = from.getValue().atTime(LocalTime.parse(begin.getText().strip(), TIME));
                CairoSchedule.check(a, "Start");
                if (!a.isAfter(LocalDateTime.now(clock.withZone(cairo)))) throw new IllegalArgumentException("Choose a future start in Cairo time.");
                focus = finish;
                var b = through.getValue().atTime(LocalTime.parse(finish.getText().strip(), TIME));
                CairoSchedule.check(b, "End");
                if (!b.isAfter(a)) throw new IllegalArgumentException("Choose an end after the start.");
                focus = seats;
                var value = new Availability(a, b, Integer.parseInt(seats.getText().strip()));
                popup.close();
                filter.accept(value);
                return;
            } catch (DateTimeParseException ex) {
                error.setText("Use 24-hour time, such as 14:30.");
            } catch (NumberFormatException ex) {
                error.setText("Enter a positive whole number.");
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
            }
            focus.requestFocus();
        });
        var title = new Label("Check availability");
        title.getStyleClass().add("heading");
        var help = new Label("Cairo time · 24-hour");
        help.getStyleClass().add("metadata");
        var actions = new HBox(10, close, find);
        actions.setAlignment(Pos.CENTER_RIGHT);
        var card = new VBox(title, help, dateRow("Start", from, begin), dateRow("End", through, finish),
                field("Minimum capacity", seats), error, actions);
        card.getStyleClass().addAll("fields", "availability-dialog");
        popup.show(card, false);
        from.requestFocus();
    }
}
