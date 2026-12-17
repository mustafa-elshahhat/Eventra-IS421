package com.eventra.controller;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import com.eventra.model.enums.RegistrationStatus;
import com.eventra.report.ReportData.AttendeeMatch;
import com.eventra.report.ReportData.Booking;
import com.eventra.report.ReportData.Occupancy;
import com.eventra.report.ReportFilters.Registrations;
import com.eventra.service.RegistrationService;
import com.eventra.service.ReportService;
import com.eventra.service.ReportService.Registry;
import com.eventra.util.AppSession;

import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;

public final class RegistrationFormController implements FormDrawer {
    private record Options(Registry registry, List<AttendeeMatch> people) {}
    @FXML private StackPane registrationDrawer, dialogLayer;
    @FXML private VBox panel, fields, bookingState, eventPickerBox, attendeePickerBox, eventInfo, attendeeInfo;
    @FXML private ScrollPane bookingFormScroll;
    @FXML private Button retry, closeRegistration, abortBooking, confirmBooking, changeEvent, changeAttendee,
            inspectExisting, createAttendee, reloadOptions;
    @FXML private Label loadStatus, selectedEvent, selectedAttendee, eventMeta, eventWhen, seatInfo, availableSeats,
            unavailable, contact, summaryText, pairMessage, bookingError;
    @FXML private ProgressBar occupancyBar;
    @FXML private ProgressIndicator loading;
    private SearchPicker<Occupancy> eventPicker;
    private SearchPicker<AttendeeMatch> personPicker;
    private MainController main;
    private AppSession session;
    private Runnable add;
    private EventOverlay dialog;
    private Consumer<Boolean> finish;
    private Task<Options> pending;
    private Options options;
    private Long initialEvent, initialPerson;
    private Occupancy event;
    private AttendeeMatch person;
    private Booking existing;
    private boolean saving;

    @FXML private void initialize() {
        dialog = new EventOverlay(registrationDrawer, panel, dialogLayer);
        eventPicker = SearchPicker.events(value -> {
            event = value;
            bookingError.setText("");
            render();
            if (person == null) personPicker.search.requestFocus();
            else focusSummary();
        });
        personPicker = SearchPicker.attendees(value -> {
            person = value;
            bookingError.setText("");
            render();
            if (event == null) eventPicker.search.requestFocus();
            else focusSummary();
        });
        eventPickerBox.getChildren().add(eventPicker);
        attendeePickerBox.getChildren().add(personPicker);
        bookingError.managedProperty().bind(bookingError.textProperty().isNotEmpty());
        bookingError.visibleProperty().bind(bookingError.managedProperty());
        registrationDrawer.setOnMouseClicked(e -> { if (e.getTarget() == registrationDrawer) close(); });
        panel.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                e.consume();
                if (eventPicker.results.isVisible()) { eventPicker.hide(); eventPicker.search.requestFocus(); }
                else if (personPicker.results.isVisible()) { personPicker.hide(); personPicker.search.requestFocus(); }
                else close();
            } else if (e.getCode() == KeyCode.ENTER && e.getTarget() instanceof Button button) {
                e.consume();
                button.fire();
            } else if (e.getCode() == KeyCode.F5) {
                e.consume();
                reloadOptions.fire();
            }
        });
    }

    private void focusSummary() {
        if (existing != null) inspectExisting.requestFocus();
        else if (confirmBooking.isDisabled()) changeEvent.requestFocus();
        else confirmBooking.requestFocus();
        bookingFormScroll.setVvalue(1);
    }

    void connect(MainController main, Long attendeeId, Runnable add) {
        this.main = main;
        this.initialPerson = attendeeId;
        this.add = add;
    }

    @Override public void start(AppSession session, Long eventId, Consumer<Boolean> finish) {
        this.session = session;
        this.finish = finish;
        initialEvent = eventId;
        closeRegistration.requestFocus();
        load(eventId, initialPerson);
    }

    @FXML private void create() {
        if (saving || pending != null) return;
        personPicker.hide();
        eventPicker.hide();
        add.run();
    }

    void resume(Long savedId) {
        if (savedId == null) createAttendee.requestFocus();
        else load(eventId(), savedId);
    }

    private Long eventId() { return event == null ? null : event.eventId(); }
    private Long personId() { return person == null ? null : person.id(); }

    @FXML private void reload() {
        bookingError.setText("");
        load(eventId(), personId());
    }

    private static void show(Node node, boolean value) {
        node.setVisible(value);
        node.setManaged(value);
    }

    private void load(Long eventId, Long personId) {
        if (saving) return;
        if (pending != null) pending.cancel(false);
        bookingState.setVisible(true);
        bookingFormScroll.setVisible(false);
        loadStatus.setText("Checking registration availability…");
        show(loading, true);
        show(retry, false);
        confirmBooking.setDisable(true);
        reloadOptions.setDisable(true);
        var task = new Task<Options>() {
            @Override protected Options call() throws Exception {
                session.ensureReady();
                var reports = new ReportService(session.clock());
                return new Options(reports.registry(Registrations.ALL), reports.searchAttendees(null));
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (task != pending) return;
            pending = null;
            options = task.getValue();
            var events = SearchPicker.orderedEvents(options.registry().events());
            eventPicker.setItems(events);
            personPicker.setItems(options.people());
            event = events.stream().filter(value -> Objects.equals(eventId, value.eventId())).findFirst().orElse(null);
            person = options.people().stream().filter(value -> Objects.equals(personId, value.id())).findFirst().orElse(null);
            if (eventId != null && event == null) bookingError.setText("The event was removed. Choose another event.");
            if (personId != null && person == null) bookingError.setText("The attendee was removed. Choose another attendee.");
            bookingState.setVisible(false);
            bookingFormScroll.setVisible(true);
            reloadOptions.setDisable(false);
            render();
            if (event == null) eventPicker.search.requestFocus();
            else if (person == null) personPicker.search.requestFocus();
            else focusSummary();
        });
        task.setOnFailed(e -> {
            if (task != pending) return;
            pending = null;
            show(loading, false);
            loadStatus.setText("Could not load registration information.");
            show(retry, true);
            retry.setOnAction(action -> load(eventId, personId));
            retry.requestFocus();
        });
        session.submit(task);
    }

    private boolean eligible() {
        return event != null && "Upcoming".equals(event.displayStatus()) && event.availableSeats() > 0;
    }

    private void render() {
        show(eventPickerBox, event == null);
        show(attendeePickerBox, person == null);
        show(changeEvent, event != null);
        show(changeAttendee, person != null);
        show(createAttendee, person == null);
        show(eventInfo, event != null);
        show(attendeeInfo, person != null);
        boolean empty = options.registry().events().isEmpty();
        show(unavailable, empty || event != null && !eligible());
        unavailable.setText(empty ? "No events yet. Create an upcoming event before registering an attendee."
                : event == null ? "" : SearchPicker.availability(event));
        eventPicker.search.setDisable(empty);
        personPicker.search.setDisable(options.people().isEmpty());
        personPicker.search.setPromptText(options.people().isEmpty() ? "Add the first attendee to continue" : "Search by name, email or phone");
        if (event != null) {
            selectedEvent.setText(event.title());
            eventMeta.setText(event.categoryName() + " · " + event.venueName());
            eventWhen.setText(EventCells.schedule(event) + " · Cairo");
            seatInfo.setText(event.confirmed() + " confirmed · " + event.capacity() + " total seats");
            availableSeats.setText(event.availableSeats() + " remaining");
            occupancyBar.setProgress(event.occupancyPercentage() / 100);
            EventCells.fullWarning(event.availableSeats() == 0, availableSeats, occupancyBar);
            show(availableSeats, !"Cancelled".equals(event.displayStatus()));
        }
        if (person != null) {
            selectedAttendee.setText(person.fullName());
            contact.setText(person.email() + (person.phone() == null ? " · No phone number" : " · " + person.phone()));
        }
        existing = null;
        EventCells.fullWarning(false, summaryText);
        if (event != null && person != null) {
            existing = options.registry().rows().stream().map(ReportService.RegistrationRow::booking)
                    .filter(b -> b.eventId() == event.eventId() && b.attendeeId() == person.id()).findFirst().orElse(null);
            boolean reserving = eligible() && (existing == null || existing.status() == RegistrationStatus.CANCELLED);
            long after = event.availableSeats() - 1;
            String outcome = reserving ? "\n" + after + (after == 1 ? " seat" : " seats") + " left after confirmation" : "";
            summaryText.setText(person.fullName() + " · " + event.title() + "\n" + EventCells.schedule(event)
                    + " · " + event.venueName() + outcome);
            EventCells.fullWarning(reserving && after == 0, summaryText);
        } else summaryText.setText(event == null ? "Select an event to review availability."
                : "Select an attendee to review this registration.");
        boolean cancelled = existing != null && existing.status() == RegistrationStatus.CANCELLED;
        show(pairMessage, existing != null);
        show(inspectExisting, existing != null);
        if (existing != null) {
            pairMessage.setText(cancelled ? eligible() ? "This registration was cancelled. Reactivate the existing record to reserve a seat."
                    : "This registration was cancelled and cannot be reactivated right now."
                    : "Already confirmed. View the existing registration to manage it.");
        }
        confirmBooking.setText(cancelled ? "Reactivate registration" : "Confirm registration");
        confirmBooking.setDisable(!eligible() || person == null || existing != null && !cancelled);
    }

    @FXML private void chooseEvent() {
        event = null;
        bookingError.setText("");
        render();
        eventPicker.search.requestFocus();
        eventPicker.filter();
        bookingFormScroll.setVvalue(0);
    }

    @FXML private void chooseAttendee() {
        person = null;
        bookingError.setText("");
        render();
        personPicker.search.requestFocus();
        personPicker.filter();
    }

    @FXML private void inspect() {
        if (existing == null || saving) return;
        finish.accept(false);
        main.openRegistration(existing.id());
    }

    @FXML private void submit() {
        if (saving || pending != null || confirmBooking.isDisabled() || dialogLayer.isVisible()) return;
        if (existing == null) write(null);
        else {
            long id = existing.id();
            dialog.confirmRegistration("Reactivate registration?", person.fullName(), event.title(),
                    EventCells.schedule(event), RegistrationActions.restoreNote(event.availableSeats()),
                    "Reactivate registration", false, () -> { dialog.close(); write(id); });
        }
    }

    private void write(Long restore) {
        Long eventId = eventId(), personId = personId();
        saving = true;
        panel.setDisable(true);
        confirmBooking.setDisable(true);
        confirmBooking.setText("Saving…");
        var task = new Task<RegistrationService.Details>() {
            @Override protected RegistrationService.Details call() {
                var service = new RegistrationService(session.clock());
                return restore == null ? service.registerNew(eventId, personId) : service.reactivate(restore);
            }
        };
        task.setOnSucceeded(e -> {
            finish.accept(false);
            main.changed(restore == null ? "Registration confirmed" : "Registration reactivated");
        });
        task.setOnFailed(e -> {
            saving = false;
            panel.setDisable(false);
            bookingError.setText(RegistrationActions.failure(task.getException()));
            main.refreshViews();
            load(eventId, personId);
        });
        session.submit(task);
    }

    @FXML private void close() { requestClose(() -> finish.accept(false)); }

    @Override public void requestClose(Runnable leave) {
        if (saving || dialogLayer.isVisible()) return;
        Runnable discard = () -> {
            if (pending != null) pending.cancel(false);
            leave.run();
        };
        if (options != null && (!Objects.equals(eventId(), initialEvent) || !Objects.equals(personId(), initialPerson))) {
            dialog.prompt("Discard registration?", "The selection will be lost. No seat has been reserved.",
                    "Discard changes", true, discard);
        } else discard.run();
    }
}
