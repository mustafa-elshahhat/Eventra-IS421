package com.eventra.controller;

import static com.eventra.controller.RegistrationActions.Action.*;

import java.util.List;
import com.eventra.service.RegistrationService;
import com.eventra.service.RegistrationService.Inspection;
import com.eventra.util.AppSession;

import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

public final class RegistrationDetailsController implements DetailPage {
    @FXML private VBox bookingPage, detailState;
    @FXML private ScrollPane bookingScroll;
    @FXML private HBox bookingHeading;
    @FXML private Label bookingId, created, cancelledOn, bookingName, bookingEmail, bookingPhone,
            bookingEventStatus, bookingTitle, bookingSchedule, bookingVenue, bookingNote, detailText;
    @FXML private Button bookingBack, deleteBooking, cancelBooking, restoreBooking, openPerson, openBookedEvent, retryBooking;
    @FXML private ProgressIndicator loader;
    @FXML private ProgressBar bookingOccupancy;
    private final StackPane layer = new StackPane();
    private RegistrationActions actions;
    private AppSession session;
    private MainController main;
    private Task<Inspection> pending;
    private long id;

    @Override public StackPane layer() { return layer; }

    @Override public void start(AppSession session, MainController main, long id, String origin) {
        this.session = session;
        this.main = main;
        this.id = id;
        show(layer, false);
        actions = new RegistrationActions(main, session, new EventOverlay(bookingPage, bookingPage, layer));
        bookingBack.setText("Back to " + origin);
        bookingBack.setOnAction(e -> main.back());
        bookingBack.requestFocus();
        refresh();
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    @FXML @Override public void refresh() {
        stop();
        for (var button : List.of(deleteBooking, cancelBooking, restoreBooking, retryBooking)) show(button, false);
        detailState.setVisible(true);
        show(loader, true);
        detailText.setText("Loading registration…");
        bookingScroll.setVisible(false);
        var task = new Task<Inspection>() {
            @Override protected Inspection call() { return new RegistrationService().inspect(id); }
        };
        pending = task;
        task.setOnSucceeded(e -> { if (task == pending) render(task.getValue()); });
        task.setOnFailed(e -> {
            if (task != pending) return;
            show(loader, false);
            detailText.setText("Could not load this registration. Retry or return to the previous page.");
            show(retryBooking, true);
        });
        session.submit(task);
    }

    private void render(Inspection info) {
        var link = info.registration();
        var event = info.event();
        var target = RegistrationActions.Target.from(info);
        var time = EventDetailsController.DATE;
        bookingId.setText("Registration #" + id);
        bookingHeading.getChildren().setAll(bookingId, RegistrationActions.badge(link.status()));
        created.setText("Registered " + time.format(link.registeredAt()) + " · Cairo");
        show(cancelledOn, link.cancelledAt() != null);
        if (link.cancelledAt() != null) cancelledOn.setText("Cancelled " + time.format(link.cancelledAt()) + " · Cairo");
        bookingName.setText(link.attendeeName());
        bookingEmail.setText(link.email());
        bookingPhone.setText(info.attendee().phone() == null ? "No phone number" : info.attendee().phone());
        bookingEventStatus.setText("Event · " + event.displayStatus());
        bookingTitle.setText(event.title());
        bookingSchedule.setText(time.format(event.start()) + "  –  " + time.format(event.end()));
        bookingVenue.setText(event.venueName());
        boolean full = target.available() == 0;
        var percent = new java.text.DecimalFormat("0.#", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US));
        bookingNote.setText("Cancelled".equals(event.displayStatus()) ? "Registration closed"
                : (full ? "Full · " : "") + percent.format(event.occupancyPercentage()) + "% occupied · "
                        + target.available() + " of " + event.capacity() + " seats available");
        bookingOccupancy.setProgress(event.occupancyPercentage() / 100);
        show(bookingOccupancy, !"Cancelled".equals(event.displayStatus()));
        EventCells.fullWarning(full, bookingNote, bookingOccupancy);
        openPerson.setOnAction(e -> main.openPerson(link.attendeeId()));
        openBookedEvent.setOnAction(e -> main.openDetails(link.eventId()));
        show(cancelBooking, target.canCancel());
        show(restoreBooking, target.canRestore());
        show(deleteBooking, true);
        deleteBooking.setText(target.deletable() ? DELETE.text : "Why can’t I delete?");
        deleteBooking.getStyleClass().setAll("button", "quiet", target.deletable() ? "destructive" : "history-help");
        deleteBooking.setOnAction(e -> {
            if (target.deletable()) actions.confirm(target, DELETE, true);
            else actions.explain(target);
        });
        cancelBooking.setOnAction(e -> actions.confirm(target, CANCEL, true));
        restoreBooking.setOnAction(e -> actions.confirm(target, RESTORE, true));
        detailState.setVisible(false);
        bookingScroll.setVisible(true);
    }

    @Override public void stop() {
        if (pending != null) pending.cancel(false);
        pending = null;
    }
}
