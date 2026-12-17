package com.eventra.controller;

import java.time.LocalDateTime;
import java.util.Locale;

import com.eventra.model.enums.RegistrationStatus;
import com.eventra.service.BusinessException;
import com.eventra.service.RegistrationService;
import com.eventra.service.ReportService.RegistrationRow;
import com.eventra.util.AppSession;

import javafx.concurrent.Task;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;

final class RegistrationActions {
    enum Action {
        CANCEL("Cancel registration"), RESTORE("Reactivate registration"), DELETE("Delete permanently");
        final String text;
        Action(String text) { this.text = text; }
    }

    record Target(long id, String person, String event, LocalDateTime start, RegistrationStatus status,
                  String eventState, long available) {
        static Target from(RegistrationRow row) {
            var b = row.booking();
            return new Target(b.id(), b.attendeeName(), b.eventTitle(), row.event().start(), b.status(),
                    row.event().displayStatus(), row.event().availableSeats());
        }

        static Target from(RegistrationService.Inspection info) {
            var link = info.registration();
            return new Target(link.id(), link.attendeeName(), link.eventTitle(), link.eventStart(), link.status(),
                    info.event().displayStatus(), info.event().availableSeats());
        }

        boolean confirmed() { return status == RegistrationStatus.CONFIRMED; }
        boolean upcoming() { return "Upcoming".equals(eventState); }
        boolean deletable() { return !confirmed() && upcoming(); }
        boolean canRestore() { return deletable() && available > 0; }
        boolean canCancel() { return confirmed() && upcoming(); }
        String restriction() {
            if (!upcoming()) return "This event is " + eventState.toLowerCase(Locale.ROOT)
                    + ". Registration history must be retained.";
            return "Only cancelled registrations can be permanently deleted. Cancel this registration first to release its seat.";
        }
    }

    private final MainController main;
    private final AppSession session;
    private final EventOverlay popup;

    RegistrationActions(MainController main, AppSession session, EventOverlay popup) {
        this.main = main;
        this.session = session;
        this.popup = popup;
    }

    static void countHelp(Label label) {
        String message = "Total includes confirmed and cancelled registrations.";
        label.setTooltip(new Tooltip(message));
        label.setAccessibleHelp(message);
        label.setFocusTraversable(true);
        label.focusedProperty().addListener((obs, old, focused) -> {
            var bounds = label.localToScreen(label.getBoundsInLocal());
            if (focused && bounds != null) label.getTooltip().show(label, bounds.getMinX(), bounds.getMaxY());
            else label.getTooltip().hide();
        });
    }

    static Button link(MainController main, long id) {
        Button link = new Button("", new Icon("chevron-right"));
        link.getStyleClass().add("details");
        link.setAccessibleText("Open registration " + id);
        link.setTooltip(new Tooltip("Registration details"));
        link.setOnAction(e -> main.openRegistration(id));
        return link;
    }

    static Label badge(RegistrationStatus status) {
        boolean confirmed = status == RegistrationStatus.CONFIRMED;
        var label = new Label(confirmed ? "Confirmed" : "Cancelled", new Circle(3));
        label.getStyleClass().addAll("badge", confirmed ? "confirmed" : "cancelled");
        return label;
    }

    void menu(Node anchor, Target target) {
        var view = EventOverlay.option("viewRegistration", "Registration details", "open", () -> {
            popup.close();
            main.openRegistration(target.id());
        });
        var menu = new VBox(view);
        if (target.canCancel()) menu.getChildren().add(EventOverlay.option("cancelBooking", Action.CANCEL.text,
                "ban", () -> confirm(target, Action.CANCEL, false)));
        if (target.canRestore()) menu.getChildren().add(EventOverlay.option("restoreBooking", Action.RESTORE.text,
                "refresh", () -> confirm(target, Action.RESTORE, false)));
        menu.getChildren().add(new Separator());
        if (target.deletable()) {
            var delete = EventOverlay.option("deleteBooking", Action.DELETE.text, "trash",
                    () -> confirm(target, Action.DELETE, false));
            delete.getStyleClass().add("destructive");
            menu.getChildren().add(delete);
        } else {
            menu.getChildren().add(EventOverlay.option("explainDelete", "Why can’t I delete?", "info",
                    () -> explain(target)));
        }
        popup.showMenu(anchor, menu, view);
    }

    void explain(Target target) {
        popup.explain("Deletion unavailable", target.restriction(), () -> {});
    }

    static String restoreNote(long seats) {
        return seats + (seats == 1 ? " seat is" : " seats are")
                + " available. Reactivation reserves one seat and updates the registration time on the same record.";
    }

    void confirm(Target target, Action action, boolean fromDetails) {
        String reason = switch (action) {
            case CANCEL -> "One seat will be released. The cancelled registration will remain in the attendee’s history.";
            case RESTORE -> restoreNote(target.available());
            case DELETE -> "This permanently removes the cancelled registration from history. The attendee and event are kept. This cannot be undone.";
        };
        popup.confirmRegistration(action == Action.DELETE ? "Delete registration permanently?" : action.text + "?",
                target.person(), target.event(), EventDetailsController.DATE.format(target.start()) + " · Cairo",
                reason, action == Action.DELETE ? "Delete registration" : action.text, action != Action.RESTORE,
                () -> write(target.id(), action, fromDetails));
    }

    private void write(long id, Action action, boolean fromDetails) {
        var task = new Task<String>() {
            @Override protected String call() {
                var service = new RegistrationService();
                return switch (action) {
                    case CANCEL -> { service.cancel(id); yield "Registration cancelled"; }
                    case RESTORE -> { service.reactivate(id); yield "Registration reactivated"; }
                    case DELETE -> { service.delete(id); yield "Registration deleted"; }
                };
            }
        };
        task.setOnSucceeded(e -> {
            popup.close();
            if (fromDetails && action == Action.DELETE) main.back();
            main.changed(task.getValue());
        });
        task.setOnFailed(e -> popup.explain("Registration unchanged", failure(task.getException()), main::refreshViews));
        session.submit(task);
    }

    static String failure(Throwable cause) {
        if (!(cause instanceof BusinessException ex)) return "Could not save. Check the connection and try again.";
        return switch (ex.getCode()) {
            case CAPACITY -> "The last seat is no longer available. Choose another event or refresh availability.";
            case DUPLICATE -> "Already confirmed. Open the existing registration to review it.";
            case CONFIRMATION_REQUIRED -> "A cancelled record already exists. Review it before reactivating.";
            case NOT_FOUND -> ex.getMessage() + " Check your selections.";
            default -> ex.getMessage();
        };
    }
}
