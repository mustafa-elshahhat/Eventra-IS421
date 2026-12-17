package com.eventra.controller;

import java.util.List;
import java.util.function.Function;

import com.eventra.model.enums.RegistrationStatus;
import com.eventra.service.AttendeeService;
import com.eventra.service.BusinessException;
import com.eventra.service.RegistrationService;
import com.eventra.service.RegistrationService.Details;
import com.eventra.util.AppSession;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;

public final class AttendeeDetailsController implements DetailPage {
    @FXML private VBox profile;
    @FXML private Label historyTotalLabel;
    @FXML private Button registerPerson;
    @FXML private TableColumn<Details, Details> registrationLink;
    private final javafx.scene.layout.StackPane overlay = new javafx.scene.layout.StackPane();
    private EventOverlay popup;
    @Override public javafx.scene.layout.StackPane layer() { return overlay; }
    private record Profile(AttendeeService.Details person, List<Details> history) {}
    @FXML private VBox profileState;
    @FXML private ScrollPane profileScroll;
    @FXML private Label personName, personEmail, personPhone, totalHistory, confirmedHistory,
            cancelledHistory, profileMessage;
    @FXML private Button backToPeople, editAttendee, deleteAttendee, retryProfile;
    @FXML private ProgressIndicator profileBusy;
    @FXML private TableView<Details> history;
    @FXML private TableColumn<Details, Details> event, date, venue, registered, status;
    private Task<Profile> pending;
    private long id;
    private MainController main;
    private AppSession session;

    @FXML private void initialize() {
        overlay.setVisible(false);
        overlay.setManaged(false);
        popup = new EventOverlay(profile, profile, overlay);
        RegistrationActions.countHelp(historyTotalLabel);
        RegistrationActions.countHelp(totalHistory);
        registerPerson.setOnAction(e -> main.newRegistration(null, id));
        column(registrationLink, row -> RegistrationActions.link(main, row.id()));
        registrationLink.setMinWidth(54);
        registrationLink.setMaxWidth(54);
        history.setAccessibleHelp("Enter opens the event. Shift+Enter opens full registration details.");
        personEmail.maxWidthProperty().bind(((javafx.scene.layout.Region) personEmail.getParent()).widthProperty());
        history.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        column(event, item -> {
            var link = new Button(item.eventTitle());
            link.getStyleClass().add("link");
            link.setMinWidth(0);
            link.setTooltip(new Tooltip(item.eventTitle()));
            link.setOnAction(e -> main.openDetails(item.eventId()));
            return link;
        });
        column(date, item -> timestamp(item.eventStart()));
        column(venue, item -> value(item.venueName()));
        column(registered, item -> timestamp(item.registeredAt()));
        column(status, item -> {
            boolean active = item.status() == RegistrationStatus.CONFIRMED;
            var badge = new Label(active ? "Confirmed" : "Cancelled", new Circle(3));
            badge.getStyleClass().addAll("badge", active ? "confirmed" : "cancelled");
            return badge;
        });
        history.widthProperty().addListener((o, old, width) -> {
            double space = width.doubleValue() - 206;
            status.setPrefWidth(140);
            event.setPrefWidth(space * 0.31);
            date.setPrefWidth(space * 0.24);
            venue.setPrefWidth(space * 0.21);
            registered.setPrefWidth(space * 0.24);
        });
        history.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && e.getTarget() == history) {
                var selected = history.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    e.consume();
                    if (e.isShiftDown()) main.openRegistration(selected.id());
                    else main.openDetails(selected.eventId());
                }
            }
        });
    }

    private static Label timestamp(java.time.LocalDateTime time) {
        String text = EventDetailsController.DATE.format(time);
        Label label = value(text);
        label.textProperty().bind(javafx.beans.binding.Bindings.when(label.maxWidthProperty().lessThan(192))
                .then(text.replace(" · ", "\n")).otherwise(text));
        return label;
    }

    private static Label value(String text) {
        var value = new Label(text);
        value.setMinWidth(0);
        value.setTooltip(new Tooltip(text));
        return value;
    }

    private void column(TableColumn<Details, Details> column, Function<Details, Node> render) {
        column.setCellValueFactory(data -> new ReadOnlyObjectWrapper<>(data.getValue()));
        column.setSortable(false);
        column.setReorderable(false);
        column.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(Details item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    return;
                }
                Node node = render.apply(item);
                if (column != status && column != registrationLink && node instanceof Control control) {
                    control.maxWidthProperty().bind(widthProperty().subtract(22));
                }
                setGraphic(node);
            }
        });
    }

    @Override public void start(AppSession session, MainController main, long id, String origin) {
        this.session = session;
        this.main = main;
        backToPeople.setText("Back to " + origin);
        this.id = id;
        backToPeople.requestFocus();
        refresh();
    }

    @FXML public void refresh() {
        stop();
        profileState.setVisible(true);
        profileScroll.setVisible(false);
        editAttendee.setVisible(false);
        deleteAttendee.setVisible(false);
        profileBusy.setVisible(true);
        retryProfile.setVisible(false);
        profileMessage.setText("Loading attendee…");
        var task = new Task<Profile>() {
            @Override protected Profile call() {
                return new Profile(new AttendeeService().get(id), new RegistrationService().listByAttendee(id));
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (pending != task) return;
            var person = task.getValue().person();
            var records = task.getValue().history();
            long confirmed = records.stream().filter(r -> r.status() == RegistrationStatus.CONFIRMED).count();
            personName.setText(person.fullName());
            personEmail.setText(person.email());
            personPhone.setText(person.phone() == null ? "No phone number" : person.phone());
            totalHistory.setText(Integer.toString(records.size()));
            confirmedHistory.setText(Long.toString(confirmed));
            cancelledHistory.setText(Long.toString(records.size() - confirmed));
            var selected = history.getSelectionModel().getSelectedItem();
            history.getItems().setAll(records.reversed());
            if (selected != null) {
                history.getItems().stream().filter(row -> row.id() == selected.id()).findFirst()
                        .ifPresent(history.getSelectionModel()::select);
            }
            deleteAttendee.setText(records.isEmpty() ? "Delete permanently" : "Why can’t I delete?");
            deleteAttendee.getStyleClass().removeAll("destructive", "history-help");
            deleteAttendee.getStyleClass().add(records.isEmpty() ? "destructive" : "history-help");
            editAttendee.setVisible(true);
            deleteAttendee.setVisible(true);
            profileState.setVisible(false);
            profileScroll.setVisible(true);
        });
        task.setOnFailed(e -> {
            if (pending != task) return;
            profileBusy.setVisible(false);
            retryProfile.setVisible(true);
            profileMessage.setText(task.getException() instanceof BusinessException ex ? ex.getMessage()
                    : "Could not load attendee details. Try again.");
        });
        session.submit(task);
    }

    @FXML private void edit() { main.openAttendeeForm(id); }
    @FXML private void back() { main.back(); }
    @FXML private void remove() { AttendeesController.remove(id, personName.getText(), history.getItems().size(), popup, session, main, true); }
    @Override public void stop() {
        if (pending != null) pending.cancel(false);
        pending = null;
    }
}
