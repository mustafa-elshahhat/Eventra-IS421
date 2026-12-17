package com.eventra.controller;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import com.eventra.model.Attendee;
import com.eventra.service.AttendeeService;
import com.eventra.service.BusinessException;
import com.eventra.util.AppSession;

import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;

public final class AttendeeFormController implements FormDrawer {
    private static final PseudoClass INVALID = PseudoClass.getPseudoClass("invalid");
    @FXML private StackPane attendeeDrawer, confirmation;
    @FXML private VBox panel, contactFields, contactState;
    @FXML private ScrollPane contactScroll;
    @FXML private Label contactTitle, nameError, emailError, phoneError, contactError, loadMessage;
    @FXML private TextField nameInput, emailInput, phoneInput;
    @FXML private Button saveContact, closeContact, cancelContact, retryContact;
    @FXML private ProgressIndicator progress;
    private final AttendeeService service = new AttendeeService();
    private AppSession session;
    private Long id, savedId;
    @FXML private Label emailHint, phoneHint;

    Long savedId() { return savedId; }
    private EventOverlay dialog;
    private Consumer<Boolean> finish;
    private Task<AttendeeService.Details> loading;
    private AttendeeService.Details editSnapshot;
    private List<String> initial;
    private TextField firstError;
    private boolean saving;

    @FXML private void initialize() {
        dialog = new EventOverlay(attendeeDrawer, panel, confirmation);
        for (Label label : List.of(nameError, emailError, phoneError, contactError)) {
            label.setWrapText(true);
            label.managedProperty().bind(label.textProperty().isNotEmpty());
            label.visibleProperty().bind(label.managedProperty());
        }
        emailHint.managedProperty().bind(emailError.textProperty().isEmpty());
        phoneHint.managedProperty().bind(phoneError.textProperty().isEmpty());
        emailHint.visibleProperty().bind(emailHint.managedProperty());
        phoneHint.visibleProperty().bind(phoneHint.managedProperty());
        connect(nameInput, nameError);
        connect(emailInput, emailError);
        connect(phoneInput, phoneError);
        attendeeDrawer.setOnMouseClicked(e -> { if (e.getTarget() == attendeeDrawer) close(); });
        panel.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                e.consume();
                close();
            } else if (e.getCode() == KeyCode.ENTER && e.getTarget() instanceof Button button) {
                e.consume();
                button.fire();
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.S) {
                e.consume();
                saveContact.fire();
            }
        });
    }

    private void connect(TextField input, Label error) {
        input.textProperty().addListener(obs -> {
            error.setText("");
            input.pseudoClassStateChanged(INVALID, false);
        });
        input.setOnAction(e -> saveContact.fire());
    }

    @Override public void start(AppSession session, Long id, Consumer<Boolean> finish) {
        this.session = session;
        this.id = id;
        this.finish = finish;
        contactTitle.setText(id == null ? "Add attendee" : "Edit attendee");
        closeContact.requestFocus();
        load();
    }

    @FXML private void load() {
        contactScroll.setVisible(false);
        contactState.setVisible(true);
        loadMessage.setText("Loading attendee…");
        retryContact.setVisible(false);
        progress.setVisible(true);
        setSaving(false);
        loading = new Task<>() {
            @Override protected AttendeeService.Details call() throws Exception {
                session.ensureReady();
                return id == null ? null : service.get(id);
            }
        };
        loading.setOnSucceeded(e -> {
            var item = loading.getValue();
            editSnapshot = item;
            if (item != null) {
                nameInput.setText(item.fullName());
                emailInput.setText(item.email());
                phoneInput.setText(item.phone() == null ? "" : item.phone());
            }
            initial = values();
            contactState.setVisible(false);
            contactScroll.setVisible(true);
            setSaving(false);
            nameInput.requestFocus();
        });
        loading.setOnFailed(e -> {
            progress.setVisible(false);
            retryContact.setVisible(true);
            loadMessage.setText(loading.getException() instanceof BusinessException ex ? ex.getMessage()
                    : "Could not load attendee information. Try again.");
        });
        session.submit(loading);
    }

    private List<String> values() {
        return List.of(nameInput.getText(), emailInput.getText(), phoneInput.getText());
    }

    @FXML private void close() { requestClose(() -> finish.accept(false)); }

    @Override public void requestClose(Runnable leave) {
        if (saving || confirmation.isVisible()) return;
        loading.cancel(false);
        if (initial != null && !initial.equals(values())) {
            dialog.prompt("Discard changes?", "Your unsaved attendee information will be lost.",
                    "Discard changes", true, leave);
        } else leave.run();
    }

    private void setSaving(boolean value) {
        saving = value;
        saveContact.setDisable(value || initial == null);
        saveContact.setText(value ? "Saving…" : id == null ? "Add attendee" : "Save changes");
        closeContact.setDisable(value);
        cancelContact.setDisable(value);
        contactFields.setDisable(value);
        if (value) panel.requestFocus();
    }

    private void invalid(TextField input, Label error, String reason) {
        input.pseudoClassStateChanged(INVALID, true);
        error.setText(reason);
        if (firstError != null) return;
        firstError = input;
        input.requestFocus();
        Platform.runLater(() -> {
            if (input.getScene() == null) return;
            panel.applyCss();
            panel.layout();
            double range = contactFields.getHeight() - contactScroll.getViewportBounds().getHeight();
            if (range > 0) contactScroll.setVvalue(Math.clamp((input.getParent().getLayoutY() - 10) / range, 0, 1));
        });
    }

    private void check(TextField input, Label error, UnaryOperator<String> normalize) {
        try {
            normalize.apply(input.getText());
        } catch (IllegalArgumentException ex) {
            invalid(input, error, ex.getMessage());
        }
    }

    @FXML private void save() {
        if (saving || initial == null || confirmation.isVisible()) return;
        firstError = null;
        contactError.setText("");
        check(nameInput, nameError, Attendee::normalizeFullName);
        check(emailInput, emailError, Attendee::normalizeEmail);
        check(phoneInput, phoneError, Attendee::normalizePhone);
        if (firstError != null) return;
        String name = nameInput.getText(), email = emailInput.getText(), phone = phoneInput.getText();
        setSaving(true);
        var task = new Task<AttendeeService.Details>() {
            @Override protected AttendeeService.Details call() {
                return id == null ? service.create(name, email, phone) : service.update(id, name, email, phone, editSnapshot);
            }
        };
        task.setOnSucceeded(e -> {
            savedId = task.getValue().id();
            finish.accept(true);
        });
        task.setOnFailed(e -> {
            setSaving(false);
            if (task.getException() instanceof BusinessException ex && ex.getCode() == BusinessException.Code.STALE_EDIT) {
                dialog.conflict(ex.getMessage(), () -> {
                    initial = null;
                    load();
                });
            } else if (task.getException() instanceof BusinessException ex && ex.getCode() == BusinessException.Code.DUPLICATE) {
                invalid(emailInput, emailError, ex.getMessage());
            } else {
                contactError.setText(task.getException() instanceof BusinessException ex ? ex.getMessage()
                        : "Could not save this attendee. Check your connection and try again.");
                saveContact.requestFocus();
            }
        });
        session.submit(task);
    }
}
