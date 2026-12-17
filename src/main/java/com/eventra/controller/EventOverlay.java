package com.eventra.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

import com.eventra.report.ReportData.EventListing;
import com.eventra.report.ReportFilters.Dates;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;

/** Only one menu or modal is open at a time. All controls remain in the owner's scene. */
final class EventOverlay {
    private final VBox page;
    private final StackPane overlay;
    private Node opener;
    private boolean saving;
    private boolean menu;

    EventOverlay(Pane root, VBox page, StackPane overlay) {
        this.page = page;
        this.overlay = overlay;
        overlay.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (!overlay.isVisible()) return;
            if (e.getCode() == KeyCode.ESCAPE && !saving) {
                close();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER && e.getTarget() instanceof Button button) {
                e.consume();
                button.fire();
            } else if (e.getCode() == KeyCode.TAB || menu && (e.getCode() == KeyCode.UP || e.getCode() == KeyCode.DOWN)) {
                List<Node> controls = overlay.lookupAll("*").stream()
                        .filter(n -> n instanceof Button || n instanceof DatePicker || n instanceof TextInputControl || n instanceof ListView<?>)
                        .filter(n -> n.isFocusTraversable() && !n.isDisabled() && n.isVisible()).toList();
                if (!controls.isEmpty()) {
                    int current = controls.indexOf(root.getScene().getFocusOwner());
                    int delta = e.isShiftDown() || e.getCode() == KeyCode.UP ? -1 : 1;
                    controls.get(Math.floorMod(current + delta, controls.size())).requestFocus();
                }
                e.consume();
            }
        });
        overlay.setOnMousePressed(e -> {
            if (menu && e.getTarget() == overlay) close();
        });
        root.widthProperty().addListener((o, old, value) -> { if (menu) close(); });
        root.heightProperty().addListener((o, old, value) -> { if (menu) close(); });
    }

    private static Button button(String id, String title, String style, Runnable action) {
        Button button = new Button(title);
        button.setId(id);
        button.getStyleClass().add(style);
        button.setOnAction(e -> action.run());
        return button;
    }

    static Button option(String id, String title, String icon, Runnable action) {
        Button item = button(id, title, "menu-action", action);
        item.setGraphic(new Icon(icon));
        return item;
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add(style);
        return label;
    }

    void show(VBox card, boolean isMenu) {
        if (!overlay.isVisible()) opener = page.getScene().getFocusOwner();
        saving = false;
        menu = isMenu;
        page.setMouseTransparent(true);
        overlay.getStyleClass().setAll(isMenu ? "popup-layer" : "scrim");
        overlay.getChildren().setAll(card);
        overlay.setManaged(true);
        overlay.setVisible(true);
        card.getStyleClass().add(isMenu ? "row-menu" : "modal");
        card.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        overlay.applyCss();
    }

    boolean isOpen() { return overlay.isVisible(); }

    void close() {
        menu = false;
        saving = false;
        overlay.setVisible(false);
        overlay.setManaged(false);
        overlay.getChildren().clear();
        page.setMouseTransparent(false);
        if (opener != null) opener.requestFocus();
        opener = null;
    }

    void menu(Node anchor, EventListing listing, Runnable details, Consumer<Boolean> confirm, Runnable refresh) {
        Button summary = option("summary", "Quick summary", "info", () -> summary(listing));
        var view = option("viewDetails", "Event details", "open", () -> {
            close();
            details.run();
        });
        VBox card = new VBox(view, summary, option("reload", "Refresh events", "refresh", () -> {
            close();
            refresh.run();
        }));
        if (listing.canCancel() || listing.canDelete()) card.getChildren().add(new Separator());
        if (listing.canCancel()) {
            card.getChildren().add(option("cancelEvent", "Cancel event", "ban", () -> confirm.accept(false)));
        }
        if (listing.canDelete()) {
            var delete = option("deleteEvent", "Delete permanently", "trash", () -> confirm.accept(true));
            delete.getStyleClass().add("destructive");
            card.getChildren().add(delete);
        }
        showMenu(anchor, card, view);
    }

    void attendeeMenu(Node anchor, Runnable details, Runnable edit, boolean restricted, Runnable delete) {
        var view = option("viewAttendee", "Attendee details", "open", () -> { close(); details.run(); });
        var change = option("editPerson", "Edit attendee", "pencil", () -> { close(); edit.run(); });
        var remove = option("deletePerson", restricted ? "Why can’t I delete?" : "Delete permanently",
                restricted ? "info" : "trash", () -> { close(); delete.run(); });
        if (!restricted) remove.getStyleClass().add("destructive");
        showMenu(anchor, new VBox(view, change, new Separator(), remove), view);
    }

    void showMenu(Node anchor, VBox card, Button view) {
        card.setManaged(false);
        show(card, true);
        card.autosize();
        var bounds = overlay.sceneToLocal(anchor.localToScene(anchor.getBoundsInLocal()));
        double y = bounds.getMaxY() + 4;
        if (y + card.getHeight() > page.getHeight()) y = bounds.getMinY() - card.getHeight() - 4;
        card.relocate(Math.max(4, bounds.getMaxX() - card.getWidth()), Math.max(4, y));
        view.requestFocus();
    }

    private static HBox actions(Button... buttons) {
        HBox box = new HBox(buttons);
        box.getStyleClass().add("modal-actions");
        box.setAlignment(Pos.CENTER_RIGHT);
        return box;
    }

    private void summary(EventListing listing) {
        var event = listing.event();
        Button done = button("done", "Close", "secondary-button", this::close);
        String seats = "Cancelled".equals(event.displayStatus()) ? "Registration closed"
                : EventCells.seats(event) + " seats booked";
        show(new VBox(EventCells.badge(event), label(event.title(), "heading"),
                label(event.categoryName() + " · " + event.venueName() + ", " + listing.city(), "modal-text"),
                label(EventCells.schedule(event), "modal-text"), label(seats, "modal-text"), actions(done)), false);
        done.requestFocus();
    }

    void confirm(String title, long count, boolean delete, Runnable submit) {
        String consequence = delete ? "This event will be permanently removed. This action cannot be undone."
                : count == 0 ? "Registration will close. There are no confirmed registrations to cancel."
                : count + (count == 1 ? " confirmed registration will" : " confirmed registrations will")
                    + " be cancelled. The event will stay in your records and registration will close.";
        destructive(title, delete ? "Delete event permanently?" : "Cancel event?", consequence, "Keep event",
                delete ? "Delete event" : "Cancel event", delete, submit);
    }

    void confirmRegistration(String heading, String person, String event, String when, String reason,
            String action, boolean destructive, Runnable submit) {
        Button keep = button("keepRegistration", action.equals("Cancel registration") ? "Keep registration" : "Go back",
                "secondary-button", this::close);
        Button accept = button("applyRegistration", action, destructive ? "danger" : "primary", submit);
        accept.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            if (saving) { e.consume(); return; }
            saving = true;
            keep.setDisable(true);
            accept.setDisable(true);
            accept.setText("Saving…");
        });
        var card = new VBox(label(heading, "heading"), label(person, "modal-name"), label(event, "registration-event"),
                label(when, "modal-text"), label(reason, "modal-text"), actions(keep, accept));
        card.getStyleClass().add("registration-confirm");
        show(card, false);
        keep.requestFocus();
    }

    void deleteAttendee(String name, Runnable submit) {
        destructive(name, "Delete attendee permanently?", "This will permanently remove the attendee and their "
                + "contact details. This action cannot be undone.", "Keep attendee", "Delete attendee", true, submit);
    }

    void deleteRecord(String type, String name, Runnable submit) {
        destructive(name, "Delete " + type + " permanently?", "This " + type
                + " will be permanently removed. This action cannot be undone.", "Keep " + type, "Delete " + type, true, submit);
    }

    void related(String name, long count, Runnable view) {
        var close = button("dismiss", "Close", "secondary-button", this::close);
        var events = button("relatedEvents", "View events", "primary", () -> { close(); view.run(); });
        String reason = name + " has " + count + (count == 1 ? " related event." : " related events.")
                + " All event history, including completed and cancelled events, must be retained.";
        show(new VBox(label("Deletion unavailable", "heading"), label(reason, "modal-text"), actions(close, events)), false);
        close.requestFocus();
    }

    private void destructive(String title, String heading, String consequence, String safe, String action,
            boolean delete, Runnable submit) {
        Button keep = button("keep", safe, "secondary-button", this::close);
        Button accept = button("confirm", action, "danger", submit);
        accept.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            if (saving) {
                e.consume();
                return;
            }
            saving = true;
            keep.setDisable(true);
            accept.setDisable(true);
            accept.setText(delete ? "Deleting…" : "Cancelling…");
        });
        Icon icon = new Icon(delete ? "trash" : "ban");
        icon.getStyleClass().add("alert-icon");
        show(new VBox(icon, label(heading, "heading"),
                label(title, "modal-name"), label(consequence, "modal-text"), actions(keep, accept)), false);
        keep.requestFocus();
    }

    void conflict(String message, Runnable reload) {
        prompt("Record changed", message + " Reloading will discard your draft.", "Reload latest", true, reload);
    }

    void prompt(String title, String message, String action, boolean discard, Runnable accept) {
        prompt(title, message, action, discard, accept, null);
    }

    void prompt(String title, String message, String action, boolean discard, Runnable accept, Node comparison) {
        Button stay = button("stay", discard ? "Keep editing" : "Go back", "secondary-button", this::close);
        Button proceed = button("proceed", action, discard ? "danger" : "primary", () -> {
            close();
            accept.run();
        });
        var card = new VBox(label(title, "heading"), label(message, "modal-text"));
        if (comparison != null) {
            card.getStyleClass().add("compare-modal");
            card.getChildren().add(comparison);
        }
        card.getChildren().add(actions(stay, proceed));
        show(card, false);
        stay.requestFocus();
    }

    void failure(String reason, Runnable refresh) {
        explain("Event unchanged", reason, refresh);
    }

    void explain(String title, String reason, Runnable refresh) {
        Button done = button("dismiss", "Close", "secondary-button", () -> { close(); refresh.run(); });
        show(new VBox(label(title, "heading"), label(reason, "modal-text"), actions(done)), false);
        done.requestFocus();
    }

    void dates(Dates selected, Consumer<Dates> apply) {
        dates(selected, apply, false);
    }

    void dates(Dates selected, Consumer<Dates> apply, boolean registrations) {
        DatePicker from = picker("fromDate", selected.from(), "Start date");
        DatePicker through = picker("throughDate", selected.through(), "End date");
        var error = label("", "validation");
        error.setId("dateError");
        error.managedProperty().bind(error.textProperty().isNotEmpty());
        Button cancel = button("dismissDates", "Cancel", "secondary-button", this::close);
        Button confirm = button("applyDates", "Apply dates", "primary", () -> {
            try {
                Dates dates = new Dates(from.getValue(), through.getValue());
                close();
                apply.accept(dates);
            } catch (IllegalArgumentException invalid) {
                error.setText(invalid.getMessage());
            }
        });
        var controls = new HBox(12, new VBox(6, new Label("From"), from), new VBox(6, new Label("Through"), through));
        Button reset = button("removeDates", "Clear dates", "link", () -> {
            from.setValue(null);
            through.setValue(null);
            error.setText("");
        });
        show(new VBox(label(registrations ? "Registration dates" : "Event dates", "heading"),
                label(registrations ? "Filter by registration date in Cairo, including both days."
                        : "Filter by start date, including both days.", "modal-text"),
                controls, error, actions(reset, cancel, confirm)), false);
        from.requestFocus();
    }

    private static DatePicker picker(String id, LocalDate date, String prompt) {
        DatePicker picker = new DatePicker(date);
        picker.setId(id);
        picker.setAccessibleText(prompt);
        picker.setPromptText(prompt);
        picker.setEditable(false);
        picker.setConverter(new javafx.util.converter.LocalDateStringConverter(
                java.time.format.DateTimeFormatter.ofPattern("MMM d, uuuu", java.util.Locale.ENGLISH)
                        .withResolverStyle(java.time.format.ResolverStyle.STRICT), null));
        picker.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.SPACE && !picker.isShowing()) {
                picker.show();
                e.consume();
            }
        });
        picker.setOnMouseClicked(e -> {
            if (e.getTarget() instanceof TextField && !picker.isShowing()) picker.show();
        });
        return picker;
    }
}
