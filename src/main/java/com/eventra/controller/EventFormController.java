package com.eventra.controller;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import com.eventra.report.ReportData.CategoryMatch;
import com.eventra.report.ReportData.VenueMatch;
import com.eventra.service.BusinessException;
import com.eventra.service.CairoSchedule;
import com.eventra.service.EventService;
import com.eventra.service.ReportService;
import com.eventra.service.ReportService.Availability;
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
import javafx.util.StringConverter;
import javafx.util.converter.LocalDateStringConverter;

public final class EventFormController implements FormDrawer {
    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm", Locale.US)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final PseudoClass INVALID = PseudoClass.getPseudoClass("invalid");
    private record Options(List<CategoryMatch> categories, List<VenueMatch> venues, EventService.Details event) {}

    @FXML private StackPane drawerLayer, promptLayer;
    @FXML private VBox drawer, fields, formState;
    @FXML private ScrollPane formScroll;
    @FXML private TextField titleInput, startTime, endTime, capacityInput;
    @FXML private TextArea descriptionInput;
    @FXML private DatePicker startDate, endDate;
    @FXML private ComboBox<CategoryMatch> categoryInput;
    @FXML private ComboBox<VenueMatch> venueInput;
    @FXML private Label formTitle, guidance, characters, venueHint, minimum, formMessage, saveError,
            titleError, descriptionError, categoryError, startError, endError, venueError, capacityError;
    @FXML private Button saveEvent, retryForm, closeForm, cancelForm;
    @FXML private ProgressIndicator formBusy;
    private EventService events;
    private AppSession session;
    @FXML private VBox prerequisites;
    @FXML private HBox missingActions;
    @FXML private Button addVenue, addCategory, inlineCategory, inlineVenue;
    private Consumer<Boolean> add;
    private Long id, selectedVenue, selectedCategory;
    private Availability slot;

    void configure(Long venue, Long category, Availability slot, Consumer<Boolean> add) {
        selectedVenue = venue;
        selectedCategory = category;
        this.slot = slot;
        this.add = add;
    }

    @FXML private void addCategory() { add.accept(false); }
    @FXML private void addVenue() { add.accept(true); }

    private void rememberSelections() {
        selectedVenue = venueInput.getValue() == null ? null : venueInput.getValue().id();
        selectedCategory = categoryInput.getValue() == null ? null : categoryInput.getValue().id();
    }

    void resume(boolean venue, Long savedId) {
        if (savedId == null) {
            if (venue && addVenue.isVisible()) addVenue.requestFocus();
            else if (!venue && addCategory.isVisible()) addCategory.requestFocus();
            else (venue ? venueInput : categoryInput).requestFocus();
            return;
        }
        saveError.setText("");
        rememberSelections();
        if (venue) selectedVenue = savedId;
        else selectedCategory = savedId;
        load();
    }
    private EventService.Details currentEvent, editSnapshot;
    private EventOverlay prompt;
    private Consumer<Boolean> finish;
    private Task<Options> loading;
    private List<?> initial;
    private boolean saving, ready;
    private Control firstError;

    @FXML private void initialize() {
        prompt = new EventOverlay(drawerLayer, drawer, promptLayer);
        for (Label label : List.of(guidance, titleError, descriptionError, categoryError, startError,
                endError, venueError, capacityError, saveError)) {
            label.setWrapText(true);
            label.setMinWidth(0);
            label.managedProperty().bind(label.textProperty().isNotEmpty());
            label.visibleProperty().bind(label.managedProperty());
        }
        categoryInput.setConverter(display(CategoryMatch::name));
        venueInput.setConverter(display(v -> v.name() + " · " + v.city()));
        venueInput.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(VenueMatch v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty || v == null ? null : v.name() + " · " + v.city() + " · " + v.address());
                setTooltip(getText() == null ? null : new Tooltip(getText()));
            }
        });
        categoryInput.valueProperty().addListener((o, old, c) ->
                categoryInput.setTooltip(c == null ? null : new Tooltip(c.name())));
        venueInput.valueProperty().addListener((o, old, venue) -> {
            venueHint.setText(venue == null ? "Select a venue to see its limit." : "Maximum " + venue.capacity() + " seats");
            venueInput.setTooltip(venue == null ? null : new Tooltip(venue.name() + ", " + venue.address() + ", " + venue.city()));
        });
        descriptionInput.textProperty().addListener((o, old, value) -> characters.setText(value.length() + " / 1000"));
        characters.setText("0 / 1000");
        venueHint.setText("Select a venue to see its limit.");
        for (DatePicker date : List.of(startDate, endDate)) {
            date.setConverter(new LocalDateStringConverter(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US), null));
            date.setOnMouseClicked(e -> {
                if (e.getTarget() instanceof TextField && !date.isShowing()) date.show();
            });
            date.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.SPACE && !date.isShowing()) {
                    e.consume();
                    date.show();
                }
            });
        }
        clearOnChange(titleError, titleInput);
        clearOnChange(descriptionError, descriptionInput);
        clearOnChange(categoryError, categoryInput);
        clearOnChange(startError, startDate, startTime);
        clearOnChange(endError, endDate, endTime);
        clearOnChange(venueError, venueInput);
        clearOnChange(capacityError, capacityInput);
        for (Control field : List.of(startDate, startTime, endDate, endTime)) {
            javafx.beans.Observable property = field instanceof DatePicker day
                    ? day.valueProperty() : ((TextField) field).textProperty();
            property.addListener(obs -> {
                if (venueInput.getValue() != null) {
                    venueError.setText("");
                    venueInput.pseudoClassStateChanged(INVALID, false);
                }
            });
        }
        venueInput.valueProperty().addListener(obs -> {
            capacityError.setText("");
            capacityInput.pseudoClassStateChanged(INVALID, false);
        });
        drawerLayer.setOnMouseClicked(e -> { if (e.getTarget() == drawerLayer) close(); });
        drawer.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (promptLayer.isVisible()) return;
            if (e.getCode() == KeyCode.ESCAPE) {
                for (ComboBoxBase<?> box : List.of(startDate, endDate, categoryInput, venueInput)) {
                    if (box.isShowing()) { box.hide(); e.consume(); return; }
                }
                e.consume();
                close();
            } else if (e.getCode() == KeyCode.ENTER && e.getTarget() instanceof Button button) {
                e.consume();
                button.fire();
            } else if (e.getCode() == KeyCode.TAB && e.getTarget() == descriptionInput) {
                e.consume();
                (e.isShiftDown() ? categoryInput : startDate).requestFocus();
            } else if (e.getCode() == KeyCode.F5 && !saving && formScroll.isVisible()) {
                e.consume();
                rememberSelections();
                saveError.setText("");
                load();
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.S) {
                e.consume();
                saveEvent.fire();
            }
        });
    }

    private static <T> StringConverter<T> display(java.util.function.Function<T, String> text) {
        return new StringConverter<>() {
            @Override public String toString(T value) { return value == null ? "" : text.apply(value); }
            @Override public T fromString(String value) { throw new UnsupportedOperationException(); }
        };
    }

    private void clearOnChange(Label error, Control... controls) {
        for (Control control : controls) {
            javafx.beans.Observable property = control instanceof TextInputControl input
                    ? input.textProperty() : ((ComboBoxBase<?>) control).valueProperty();
            property.addListener(obs -> {
                control.pseudoClassStateChanged(INVALID, false);
                error.setText("");
                for (Control other : controls) {
                    if (other.getPseudoClassStates().contains(INVALID)) {
                        error.setText(other instanceof DatePicker ? "Select a date." : "Enter a 24-hour time.");
                    }
                }
            });
        }
    }

    @Override public void start(AppSession session, Long id, Consumer<Boolean> finish) {
        this.session = session;
        events = new EventService(session.clock());
        this.id = id;
        this.finish = finish;
        formTitle.setText(id == null ? "Create event" : "Edit event");
        closeForm.requestFocus();
        load();
    }

    @FXML private void load() {
        ready = false;
        formScroll.setVisible(false);
        formState.setVisible(true);
        formBusy.setVisible(true);
        retryForm.setVisible(false);
        formMessage.setText("Loading event options…");
        saving(false);
        loading = new Task<>() {
            @Override protected Options call() throws Exception {
                session.ensureReady();
                var reports = new ReportService();
                return new Options(reports.searchCategories(null), reports.searchVenues(null),
                        id == null ? null : events.get(id));
            }
        };
        loading.setOnSucceeded(e -> populate(loading.getValue()));
        loading.setOnFailed(e -> {
            formBusy.setVisible(false);
            retryForm.setVisible(true);
            formMessage.setText(loading.getException() instanceof BusinessException ex ? ex.getMessage()
                    : "Could not load this form. Check your connection and retry.");
        });
        session.submit(loading);
    }

    private void populate(Options data) {
        categoryInput.getItems().setAll(data.categories());
        venueInput.getItems().setAll(data.venues());
        currentEvent = data.event();
        boolean first = initial == null;
        if (first && currentEvent != null) {
            editSnapshot = currentEvent;
            titleInput.setText(currentEvent.title());
            descriptionInput.setText(currentEvent.description() == null ? "" : currentEvent.description());
            selectedCategory = currentEvent.categoryId();
            selectedVenue = currentEvent.venueId();
            capacityInput.setText(Integer.toString(currentEvent.capacity()));
            startDate.setValue(currentEvent.start().toLocalDate());
            endDate.setValue(currentEvent.end().toLocalDate());
            startTime.setText(clockText(currentEvent.start()));
            endTime.setText(clockText(currentEvent.end()));
        }
        if (first && slot != null) {
            startDate.setValue(slot.start().toLocalDate());
            endDate.setValue(slot.end().toLocalDate());
            startTime.setText(clockText(slot.start()));
            endTime.setText(clockText(slot.end()));
            capacityInput.setText(Integer.toString(slot.minimum()));
        }
        categoryInput.setValue(data.categories().stream().filter(c -> selectedCategory != null
                && c.id() == selectedCategory).findFirst().orElse(null));
        venueInput.setValue(data.venues().stream().filter(v -> selectedVenue != null
                && v.id() == selectedVenue).findFirst().orElse(null));
        if (selectedVenue != null && venueInput.getValue() == null) venueError.setText("Venue removed. Select another.");
        if (selectedCategory != null && categoryInput.getValue() == null) categoryError.setText("Category removed. Select another.");
        limits();
        boolean categories = data.categories().isEmpty(), venues = data.venues().isEmpty();
        boolean locked = currentEvent != null && !"Upcoming".equals(currentEvent.displayStatus());
        show(prerequisites, categories || venues || locked);
        show(missingActions, !locked && (categories || venues));
        show(addCategory, categories);
        show(addVenue, venues);
        show(inlineCategory, !categories && !locked);
        show(inlineVenue, !venues && !locked);
        guidance.setText("");
        if (locked) guidance.setText("Only upcoming events can be edited. Close this form and refresh the event.");
        else if (categories || venues) {
            String missing = categories && venues ? "a category and a venue" : categories ? "a category" : "a venue";
            guidance.setText("Add " + missing + " to schedule this event. Your draft will be kept.");
        }
        ready = !locked && !categories && !venues;
        formState.setVisible(false);
        formScroll.setVisible(true);
        if (first) initial = values();
        saving(false);
        fields.setDisable(locked);
        if (categories || venues) {
            formScroll.setVvalue(0);
            (categories ? addCategory : addVenue).requestFocus();
        } else if (ready) titleInput.requestFocus();
        else cancelForm.requestFocus();
    }

    private void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    private void limits() {
        int confirmed = currentEvent == null ? 0 : currentEvent.confirmedCount();
        minimum.setText((currentEvent == null ? "" : confirmed + " confirmed · ") + "Min. " + Math.max(1, confirmed));
    }

    private List<?> values() {
        return Arrays.asList(titleInput.getText(), categoryInput.getValue(), descriptionInput.getText(),
                startDate.getValue(), startTime.getText(), endDate.getValue(), endTime.getText(),
                venueInput.getValue(), capacityInput.getText());
    }

    @FXML private void close() { requestClose(() -> finish.accept(false)); }

    @Override public void requestClose(Runnable leave) {
        if (saving || promptLayer.isVisible()) return;
        Runnable discard = () -> {
            if (loading != null) loading.cancel(false);
            leave.run();
        };
        if (initial != null && !initial.equals(values())) {
            prompt.prompt("Discard changes?", "Your unsaved changes will be lost if you leave this form.",
                    "Discard changes", true, discard);
        } else discard.run();
    }

    private void saving(boolean active) {
        saving = active;
        fields.setDisable(active);
        cancelForm.setDisable(active);
        closeForm.setDisable(active);
        saveEvent.setDisable(active || !ready);
        saveEvent.setText(active ? "Saving…" : id == null ? "Create event" : "Save changes");
        if (active) drawer.requestFocus();
    }

    private void invalid(Control control, Label label, String message) {
        label.setText(message);
        control.pseudoClassStateChanged(INVALID, true);
        if (firstError == null) firstError = control;
    }

    private void revealError() {
        Control field = firstError;
        field.requestFocus();
        Platform.runLater(() -> {
            if (field.getScene() == null) return;
            drawer.applyCss();
            drawer.layout();
            double range = fields.getHeight() - formScroll.getViewportBounds().getHeight();
            double y = fields.sceneToLocal(field.localToScene(field.getBoundsInLocal())).getMinY();
            if (range > 0) formScroll.setVvalue(Math.clamp((y - 52) / range, 0, 1));
        });
    }

    private static String clockText(LocalDateTime value) {
        return DateTimeFormatter.ofPattern("HH:mm", Locale.US).format(value);
    }

    private LocalDateTime dateTime(DatePicker date, TextField time, Label error, LocalDateTime previous) {
        boolean missingDate = date.getValue() == null;
        if (missingDate) invalid(date, error, "Select a date.");
        try {
            var parsed = LocalTime.parse(time.getText().strip(), TIME);
            if (missingDate) return null;
            // Keep stored sub-minute precision when editing unrelated fields.
            if (previous != null && time.getText().equals(clockText(previous))) parsed = previous.toLocalTime();
            var value = date.getValue().atTime(parsed);
            CairoSchedule.check(value, date == startDate ? "Start" : "End");
            return value;
        } catch (IllegalArgumentException ex) {
            invalid(time, error, ex.getMessage());
            return null;
        } catch (DateTimeParseException ex) {
            invalid(time, error, missingDate ? "Select a date and enter a 24-hour time."
                    : "Enter a 24-hour time, such as 14:30.");
            return null;
        }
    }

    @FXML private void save() {
        if (!ready || saving || promptLayer.isVisible()) return;
        firstError = null;
        saveError.setText("");
        for (Label error : List.of(titleError, descriptionError, categoryError, startError, endError, venueError, capacityError)) {
            error.setText("");
        }
        for (Control field : List.of(titleInput, descriptionInput, categoryInput, startDate, startTime,
                endDate, endTime, venueInput, capacityInput)) field.pseudoClassStateChanged(INVALID, false);
        String title = titleInput.getText().strip(), description = descriptionInput.getText().strip();
        var category = categoryInput.getValue();
        var venue = venueInput.getValue();
        if (title.length() < 3 || title.length() > 120) invalid(titleInput, titleError, "Use 3 to 120 characters.");
        if (category == null) invalid(categoryInput, categoryError, "Select a category.");
        if (description.length() > 1000) invalid(descriptionInput, descriptionError, "Use up to 1000 characters.");
        var start = dateTime(startDate, startTime, startError, editSnapshot == null ? null : editSnapshot.start());
        var end = dateTime(endDate, endTime, endError, editSnapshot == null ? null : editSnapshot.end());
        if (start != null && !start.isAfter(LocalDateTime.now(session.clock().withZone(CAIRO)))) {
            invalid(startDate, startError, "Choose a future start in Cairo time.");
        }
        if (start != null && end != null && !end.isAfter(start)) {
            invalid(endDate, endError, "Choose an end after the start.");
        }
        if (venue == null) invalid(venueInput, venueError, "Select a venue.");
        int capacity;
        try {
            capacity = Integer.parseInt(capacityInput.getText().strip());
        } catch (NumberFormatException ex) {
            capacity = 0;
        }
        if (capacity <= 0) invalid(capacityInput, capacityError, "Enter a positive whole number.");
        else if (venue != null && capacity > venue.capacity()) {
            invalid(capacityInput, capacityError, "Use at most " + venue.capacity() + " seats.");
        } else if (currentEvent != null && capacity < currentEvent.confirmedCount()) {
            invalid(capacityInput, capacityError, "Keep at least " + currentEvent.confirmedCount() + " seats.");
        }
        if (firstError != null) {
            revealError();
            return;
        }
        submit(new EventService.Input(title, description.isEmpty() ? null : description, start, end,
                capacity, venue.id(), category.id()), null);
    }

    private void submit(EventService.Input input, Integer acknowledged) {
        if (saving) return;
        saving(true);
        var task = new Task<Void>() {
            private EventService.Details latest;
            @Override protected Void call() {
                try {
                    if (id == null) events.create(input);
                    else events.update(id, input, acknowledged, editSnapshot);
                } catch (BusinessException ex) {
                    if (id != null && (ex.getCode() == BusinessException.Code.CONFIRMATION_REQUIRED
                            || ex.getCode() == BusinessException.Code.CAPACITY)) latest = events.get(id);
                    throw ex;
                }
                return null;
            }
        };
        task.setOnSucceeded(e -> finish.accept(true));
        task.setOnFailed(e -> {
            saving(false);
            firstError = null;
            if (task.latest != null) {
                currentEvent = task.latest;
                limits();
            }
            if (task.getException() instanceof BusinessException ex) {
                switch (ex.getCode()) {
                    case STALE_EDIT -> prompt.conflict(ex.getMessage(), () -> {
                        initial = null;
                        load();
                    });
                    case CONFIRMATION_REQUIRED -> {
                        saveEvent.requestFocus();
                        reschedule(input, currentEvent);
                    }
                    case SCHEDULE_CONFLICT -> invalid(venueInput, venueError, "Already booked. Change the venue or schedule.");
                    case NOT_FOUND, CAPACITY -> {
                        rememberSelections();
                        saveError.setText(ex.getMessage());
                        load();
                        return;
                    }
                    default -> saveError.setText(ex.getMessage());
                }
            } else {
                saveError.setText("Could not save. Check your connection and try again.");
            }
            if (firstError != null) revealError();
            else if (!promptLayer.isVisible()) saveEvent.requestFocus();
        });
        session.submit(task);
    }

    private void reschedule(EventService.Input input, EventService.Details current) {
        int affected = current.confirmedCount();
        String message = affected + (affected == 1 ? " confirmed registration" : " confirmed registrations")
                + " will move to the new schedule. All times are in Cairo.";
        var comparison = new HBox(12, schedule("Current", current.start(), current.end(), "current"),
                schedule("Proposed", input.start(), input.end(), "proposed"));
        prompt.prompt("Reschedule event?", message, "Reschedule", false, () -> submit(input, affected), comparison);
    }

    private static VBox schedule(String title, LocalDateTime start, LocalDateTime end, String style) {
        var date = EventDetailsController.DATE;
        var box = new VBox(7, new Label(title), new Label(date.format(start)), new Label(date.format(end)));
        box.getStyleClass().addAll("compare", style);
        box.setPrefWidth(1);
        HBox.setHgrow(box, Priority.ALWAYS);
        return box;
    }
}
