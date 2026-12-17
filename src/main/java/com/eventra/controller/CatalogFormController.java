package com.eventra.controller;

import java.util.List;
import java.util.function.Consumer;

import com.eventra.service.BusinessException;
import com.eventra.service.CategoryService;
import com.eventra.service.VenueService;
import com.eventra.util.AppSession;

import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;

public final class CatalogFormController implements FormDrawer {
    private static final PseudoClass INVALID = PseudoClass.getPseudoClass("invalid");
    private record Draft(String name, String address, String city, String seats, String description) {}

    @FXML private StackPane catalogDrawer, confirmation;
    @FXML private VBox panel, recordFields, recordState, addressBox, cityBox, seatsBox, descriptionBox;
    @FXML private ScrollPane recordScroll;
    @FXML private TextField recordName, cityInput, seatsInput;
    @FXML private TextArea addressInput, recordDescription;
    @FXML private Label recordTitle, recordLabel, characterCount, recordError, recordNameError, addressError,
            cityError, seatsError, recordDescriptionError, loadMessage;
    @FXML private Button saveRecord, closeRecord, cancelRecord, retryRecord;
    @FXML private ProgressIndicator progress;
    private EventOverlay dialog;
    private boolean venue, saving;
    private Long id, savedId;
    private Task<Draft> pending;
    private VenueService.Details venueSnapshot;
    private CategoryService.Details categorySnapshot;
    private Draft initial;
    private AppSession session;
    private Consumer<Boolean> finish;
    private TextInputControl first;

    void configure(boolean venue) { this.venue = venue; }
    Long savedId() { return savedId; }

    @FXML private void initialize() {
        dialog = new EventOverlay(catalogDrawer, panel, confirmation);
        for (var label : List.of(recordError, recordNameError, addressError, cityError, seatsError, recordDescriptionError)) {
            label.setWrapText(true);
            label.setMinWidth(0);
            label.managedProperty().bind(label.textProperty().isNotEmpty());
            label.visibleProperty().bind(label.managedProperty());
        }
        watch(recordName, recordNameError);
        watch(addressInput, addressError);
        watch(cityInput, cityError);
        watch(seatsInput, seatsError);
        watch(recordDescription, recordDescriptionError);
        recordDescription.textProperty().addListener((o, old, text) -> characterCount.setText(text.length() + " / 250"));
        catalogDrawer.setOnMouseClicked(e -> { if (e.getTarget() == catalogDrawer) close(); });
        panel.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) { e.consume(); close(); }
            else if (e.isShortcutDown() && e.getCode() == KeyCode.S) { e.consume(); saveRecord.fire(); }
            else if (e.getCode() == KeyCode.ENTER && e.getTarget() instanceof Button button) {
                e.consume();
                button.fire();
            } else if (e.getCode() == KeyCode.TAB && e.getTarget() instanceof TextArea) {
                e.consume();
                if (e.isShiftDown()) recordName.requestFocus();
                else if (venue) cityInput.requestFocus();
                else cancelRecord.requestFocus();
            }
        });
    }

    private void watch(TextInputControl field, Label error) {
        field.accessibleHelpProperty().bind(error.textProperty());
        field.textProperty().addListener(obs -> {
            field.pseudoClassStateChanged(INVALID, false);
            error.setText("");
            recordError.setText("");
            if (venue && field != seatsInput) {
                recordNameError.setText("");
                recordName.pseudoClassStateChanged(INVALID, false);
            }
        });
    }

    @Override public void start(AppSession session, Long id, Consumer<Boolean> finish) {
        this.session = session;
        this.id = id;
        this.finish = finish;
        String type = venue ? "venue" : "category";
        recordLabel.setText(venue ? "Venue name" : "Category name");
        recordName.setPromptText("Enter " + type + " name");
        recordTitle.setText((id == null ? "Add " : "Edit ") + type);
        for (Node box : List.of(addressBox, cityBox, seatsBox, descriptionBox)) {
            boolean visible = box == descriptionBox ? !venue : venue;
            box.setManaged(visible);
            box.setVisible(visible);
        }
        load();
    }

    @FXML private void load() {
        recordScroll.setVisible(false);
        recordState.setVisible(true);
        progress.setVisible(true);
        retryRecord.setVisible(false);
        loadMessage.setText("Loading form…");
        saveRecord.setDisable(true);
        closeRecord.requestFocus();
        pending = new Task<>() {
            @Override protected Draft call() throws Exception {
                session.ensureReady();
                if (id == null) return new Draft("", "", "", "", "");
                if (venue) {
                    var v = new VenueService().get(id);
                    venueSnapshot = v;
                    return new Draft(v.name(), v.address(), v.city(), Integer.toString(v.capacity()), "");
                }
                var c = new CategoryService().get(id);
                categorySnapshot = c;
                return new Draft(c.name(), "", "", "", c.description() == null ? "" : c.description());
            }
        };
        pending.setOnSucceeded(e -> {
            initial = pending.getValue();
            recordName.setText(initial.name());
            addressInput.setText(initial.address());
            cityInput.setText(initial.city());
            seatsInput.setText(initial.seats());
            recordDescription.setText(initial.description());
            recordState.setVisible(false);
            recordScroll.setVisible(true);
            busy(false);
            recordName.requestFocus();
        });
        pending.setOnFailed(e -> {
            progress.setVisible(false);
            retryRecord.setVisible(true);
            loadMessage.setText(pending.getException() instanceof BusinessException ex ? ex.getMessage() : "Could not load. Try again.");
        });
        session.submit(pending);
    }

    private Draft draft() {
        return new Draft(recordName.getText(), addressInput.getText(), cityInput.getText(),
                seatsInput.getText(), recordDescription.getText());
    }

    @FXML private void close() { requestClose(() -> finish.accept(false)); }

    @Override public void requestClose(Runnable leave) {
        if (saving || confirmation.isVisible()) return;
        if (initial == null) pending.cancel(false);
        if (initial != null && !initial.equals(draft())) {
            dialog.prompt("Discard changes?", "Your unsaved changes will be lost.", "Discard changes", true, leave);
        } else leave.run();
    }

    private void busy(boolean value) {
        saving = value;
        panel.setDisable(value);
        saveRecord.setDisable(value);
        saveRecord.setText(value ? "Saving…" : id == null ? recordTitle.getText() : "Save changes");
    }

    private void error(TextInputControl field, Label message, String text) {
        field.pseudoClassStateChanged(INVALID, true);
        message.setText(text);
        if (first != null) return;
        first = field;
        field.requestFocus();
        Platform.runLater(() -> {
            if (field.getScene() == null) return;
            panel.applyCss();
            panel.layout();
            double range = recordFields.getHeight() - recordScroll.getViewportBounds().getHeight();
            if (range > 0) recordScroll.setVvalue(Math.clamp((field.getParent().getLayoutY() - 10) / range, 0, 1));
        });
    }

    private void check(TextInputControl field, Label label, int min, int max) {
        int length = field.getText().strip().length();
        if (length < min || length > max) error(field, label, min == 0 ? "Use up to " + max + " characters."
                : "Enter " + min + " to " + max + " characters.");
    }

    @FXML private void save() {
        if (saving || initial == null || confirmation.isVisible()) return;
        first = null;
        recordError.setText("");
        check(recordName, recordNameError, 2, venue ? 100 : 50);
        if (venue) {
            check(addressInput, addressError, 3, 200);
            check(cityInput, cityError, 2, 60);
            try {
                if (Integer.parseInt(seatsInput.getText().strip()) < 1) throw new NumberFormatException();
            } catch (NumberFormatException invalid) {
                error(seatsInput, seatsError, "Enter a positive whole number.");
            }
        } else check(recordDescription, recordDescriptionError, 0, 250);
        if (first != null) return;
        var data = draft();
        busy(true);
        var task = new Task<Long>() {
            @Override protected Long call() {
                if (venue) {
                    var service = new VenueService();
                    int seats = Integer.parseInt(data.seats().strip());
                    return id == null ? service.create(data.name(), data.address(), data.city(), seats).id()
                            : service.update(id, data.name(), data.address(), data.city(), seats, venueSnapshot).id();
                }
                var service = new CategoryService();
                String description = data.description().isBlank() ? null : data.description();
                return id == null ? service.create(data.name(), description).id()
                        : service.update(id, data.name(), description, categorySnapshot).id();
            }
        };
        task.setOnSucceeded(e -> { savedId = task.getValue(); finish.accept(true); });
        task.setOnFailed(e -> {
            busy(false);
            if (task.getException() instanceof BusinessException ex) {
                switch (ex.getCode()) {
                    case STALE_EDIT -> dialog.conflict(ex.getMessage(), () -> {
                        initial = null;
                        load();
                    });
                    case DUPLICATE -> error(recordName, recordNameError, ex.getMessage());
                    case CAPACITY -> error(seatsInput, seatsError, ex.getMessage());
                    default -> recordError.setText(ex.getMessage());
                }
            } else recordError.setText("Could not save. Check the connection and try again.");
        });
        session.submit(task);
    }
}
