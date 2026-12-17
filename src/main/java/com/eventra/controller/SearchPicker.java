package com.eventra.controller;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

import com.eventra.report.ReportData.AttendeeMatch;
import com.eventra.report.ReportData.Occupancy;

import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.VBox;

/** Search an immutable catalog in the current scene, including keyboard-only selection. */
final class SearchPicker<T> extends VBox {
    final TextField search = new TextField();
    final ListView<T> results = new ListView<>();
    private final Function<T, String> key;
    private final Consumer<T> choose;
    private List<T> catalog = List.of();

    static SearchPicker<Occupancy> events(Consumer<Occupancy> choose) {
        return new SearchPicker<>("event", "Search by event or venue", Occupancy::title,
                event -> EventDetailsController.DATE.format(event.start()) + " · " + event.venueName()
                        + " · " + availability(event),
                event -> event.title() + " " + event.venueName(), choose);
    }

    static SearchPicker<AttendeeMatch> attendees(Consumer<AttendeeMatch> choose) {
        return new SearchPicker<>("attendee", "Search by name, email or phone", AttendeeMatch::fullName,
                person -> person.email() + (person.phone() == null ? "" : " · " + person.phone()),
                person -> person.fullName() + " " + person.email() + " " + (person.phone() == null ? "" : person.phone()), choose);
    }

    static List<Occupancy> orderedEvents(List<Occupancy> events) {
        return events.stream().sorted(Comparator
                .comparing((Occupancy event) -> !"Upcoming".equals(event.displayStatus()))
                .thenComparing(Occupancy::start).thenComparingLong(Occupancy::eventId)).toList();
    }

    static String availability(Occupancy event) {
        return switch (event.displayStatus()) {
            case "Cancelled" -> "Cancelled · Registration closed";
            case "Ongoing" -> "Already started · Registration closed";
            case "Completed" -> "Completed · Registration closed";
            default -> event.availableSeats() == 0 ? "Full · No seats available"
                    : event.availableSeats() + (event.availableSeats() == 1 ? " seat available" : " seats available");
        };
    }

    SearchPicker(String id, String prompt, Function<T, String> title, Function<T, String> subtitle,
            Function<T, String> key, Consumer<T> choose) {
        this.key = key;
        this.choose = choose;
        getStyleClass().add("picker");
        search.setId(id + "Search");
        search.setPromptText(prompt);
        search.setAccessibleText(prompt);
        search.setAccessibleHelp("Down arrow to browse. Enter to choose. Escape to close.");
        results.setId(id + "Choices");
        results.setAccessibleText("Matching " + id + " records");
        results.setPlaceholder(new Label("No matching " + id + "s"));
        results.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(T value, boolean empty) {
                super.updateItem(value, empty);
                if (empty || value == null) {
                    setGraphic(null);
                    setTooltip(null);
                    return;
                }
                String name = title.apply(value), detail = subtitle.apply(value);
                var lines = EventCells.lines(name, detail, "row-title");
                lines.prefWidthProperty().bind(widthProperty().subtract(26));
                lines.setMinWidth(0);
                setGraphic(lines);
                setTooltip(new Tooltip(name + "\n" + detail));
                setAccessibleText(name + ", " + detail);
            }
        });
        getChildren().addAll(search, results);
        hide();
        search.textProperty().addListener(obs -> filter());
        search.setOnMouseClicked(e -> filter());
        search.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.DOWN || e.getCode() == KeyCode.ENTER) {
                e.consume();
                if (!results.isVisible()) filter();
                if (!results.getItems().isEmpty()) {
                    if (e.getCode() == KeyCode.DOWN) results.requestFocus();
                    else select();
                }
            }
        });
        results.setOnMouseClicked(e -> {
            if (e.isStillSincePress() && e.getButton() == javafx.scene.input.MouseButton.PRIMARY) {
                for (javafx.scene.Node node = e.getPickResult().getIntersectedNode(); node != null; node = node.getParent()) {
                    if (node instanceof ListCell<?> cell && !cell.isEmpty()) { select(); break; }
                }
            }
        });
        results.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) { e.consume(); select(); }
        });
    }

    void setItems(List<T> items) {
        catalog = items;
        if (results.isVisible()) filter();
    }

    void filter() {
        String term = search.getText().strip().toLowerCase(Locale.ROOT);
        String phone = term.matches("[+0-9 ()-]+") ? term.replaceAll("[ ()-]", "") : term;
        results.getItems().setAll(catalog.stream().filter(item -> {
            String text = key.apply(item).toLowerCase(Locale.ROOT);
            return text.contains(term) || item instanceof AttendeeMatch && !phone.isEmpty() && text.contains(phone);
        }).toList());
        results.getSelectionModel().selectFirst();
        results.scrollTo(0);
        results.setManaged(true);
        results.setVisible(true);
    }

    void hide() {
        results.setVisible(false);
        results.setManaged(false);
    }

    private void select() {
        T item = results.getSelectionModel().getSelectedItem();
        if (item == null) return;
        search.clear();
        hide();
        choose.accept(item);
    }
}
