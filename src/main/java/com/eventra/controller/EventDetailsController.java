package com.eventra.controller;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import com.eventra.report.ReportData.Booking;
import com.eventra.report.ReportFilters.Registrations;
import com.eventra.service.BusinessException;
import com.eventra.service.EventService;
import com.eventra.service.ReportService;
import com.eventra.service.VenueService;
import com.eventra.util.AppSession;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Circle;

public final class EventDetailsController implements DetailPage {
    @FXML private Button registerEvent;
    @FXML private Label availability;
    @FXML private TableColumn<Booking, String> registrationLink;
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy · h:mm a", Locale.ENGLISH);
    private record Data(EventService.Details event, String city, List<Booking> bookings) {}

    @FXML private StackPane detailsRoot;
    @FXML private VBox detailsPage, loadingDetails;
    @FXML private ScrollPane detailsScroll;
    @FXML private Button goBack, removeEvent, stopEvent, editEvent, retryDetails;
    @FXML private Label eventName, eventCategory, descriptionText, starts, ends, venueLocation, occupancy,
            seats, confirmed, remaining, full, registrationCount, detailMessage, emptyHint;
    @FXML private HBox labels, remainingRow;
    @FXML private Label registrationClosed;
    @FXML private ProgressBar seatBar;
    @FXML private ProgressIndicator busy;
    @FXML private TableView<Booking> bookings;
    @FXML private TableColumn<Booking, String> person, email, registered, bookingStatus;
    private final StackPane layer = new StackPane();
    private final EventService events = new EventService();
    private MainController main;
    private EventOverlay popup;
    private AppSession session;
    private Task<Data> pending;
    private EventService.Details event;
    private long id;

    @FXML private void initialize() {
        layer.setVisible(false);
        layer.setManaged(false);
        popup = new EventOverlay(detailsRoot, detailsPage, layer);
        RegistrationActions.countHelp(registrationCount);
        registerEvent.setOnAction(e -> main.newRegistration(id, null));
        registrationLink.setMinWidth(54);
        registrationLink.setMaxWidth(54);
        column(registrationLink, row -> Long.toString(row.id()), 0);
        registrationLink.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                setGraphic(empty || value == null ? null : RegistrationActions.link(main, Long.parseLong(value)));
            }
        });
        bookings.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            var row = bookings.getSelectionModel().getSelectedItem();
            if (row != null && e.getTarget() == bookings && e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                e.consume();
                main.openRegistration(row.id());
            }
        });
        bookings.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        column(person, Booking::attendeeName, 0.25);
        column(email, Booking::email, 0.32);
        column(registered, row -> DATE.format(row.registeredAt()), 0.25);
        column(bookingStatus, row -> row.status().name(), 0.18);
        bookingStatus.setMinWidth(132);
        bookingStatus.setCellFactory(column -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                setGraphic(empty || value == null ? null : badge("CONFIRMED".equals(value) ? "Confirmed" : "Cancelled"));
            }
        });
    }

    private void column(TableColumn<Booking, String> column, Function<Booking, String> read, double fraction) {
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(read.apply(cell.getValue())));
        column.setReorderable(false);
        column.setSortable(false);
        bookings.widthProperty().addListener((obs, old, width) -> column.setPrefWidth((width.doubleValue() - 66) * fraction));
        column.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty ? null : value);
                setTooltip(empty ? null : new Tooltip(value));
            }
        });
    }

    private static Label badge(String text) {
        var label = new Label(text, new Circle(3));
        label.getStyleClass().addAll("badge", text.toLowerCase(Locale.ROOT));
        return label;
    }

    @Override public StackPane layer() { return layer; }

    @Override public void start(AppSession session, MainController main, long id, String origin) {
        this.session = session;
        this.main = main;
        this.id = id;
        goBack.setText("Back to " + origin);
        goBack.requestFocus();
        refresh();
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    @FXML public void refresh() {
        stop();
        for (var button : List.of(removeEvent, stopEvent, editEvent, retryDetails)) show(button, false);
        detailsScroll.setVisible(false);
        loadingDetails.setVisible(true);
        detailMessage.setText("Loading event…");
        show(busy, true);
        var task = new Task<Data>() {
            @Override protected Data call() throws Exception {
                session.ensureReady();
                var current = events.get(id);
                String city = new VenueService().get(current.venueId()).city();
                var rows = new ReportService().attendeeRegistrations(new Registrations(null, id, null, null));
                return new Data(current, city, rows);
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (task == pending) render(task.getValue());
        });
        task.setOnFailed(e -> {
            if (task != pending) return;
            show(busy, false);
            show(retryDetails, true);
            detailMessage.setText(task.getException() instanceof BusinessException ex ? ex.getMessage()
                    : "Could not load the event. Check your connection and retry.");
        });
        session.submit(task);
    }

    private void render(Data data) {
        event = data.event();
        boolean upcoming = "Upcoming".equals(event.displayStatus());
        boolean available = upcoming && event.availableSeats() > 0;
        show(registerEvent, available);
        show(availability, !available);
        availability.setText(upcoming ? "Full · No seats available" : event.displayStatus() + " · Registration closed");
        show(editEvent, upcoming);
        show(stopEvent, upcoming);
        show(removeEvent, event.canDelete());
        labels.getChildren().setAll(badge(event.displayStatus()), eventCategory);
        eventCategory.setText(event.categoryName());
        eventCategory.setTooltip(new Tooltip(event.categoryName()));
        eventName.setText(event.title());
        descriptionText.setText(event.description() == null || event.description().isBlank()
                ? "No description provided." : event.description());
        starts.setText(DATE.format(event.start()));
        ends.setText(DATE.format(event.end()));
        venueLocation.setText(event.venueName() + ", " + data.city());
        occupancy.setText(String.format(Locale.US, "%.1f%%", event.occupancyPercentage()));
        seatBar.setProgress(event.occupancyPercentage() / 100);
        EventCells.fullWarning(event.availableSeats() == 0, remaining, seatBar, occupancy);
        show(full, upcoming && event.availableSeats() == 0);
        seats.setText(Integer.toString(event.capacity()));
        confirmed.setText(Integer.toString(event.confirmedCount()));
        boolean closed = "Cancelled".equals(event.displayStatus());
        show(registrationClosed, closed);
        show(remainingRow, !closed);
        remaining.setText(Integer.toString(event.availableSeats()));
        registrationCount.setText(Integer.toString(data.bookings().size()));
        emptyHint.setText(upcoming ? "New registrations will appear here." : "Registration is closed.");
        bookings.getItems().setAll(data.bookings());
        loadingDetails.setVisible(false);
        detailsScroll.setVisible(true);
    }

    @FXML private void back() { main.back(); }
    @FXML private void edit() { main.openForm(id); }
    @FXML private void cancel() { confirm(false); }
    @FXML private void delete() { confirm(true); }

    private void confirm(boolean delete) {
        popup.confirm(event.title(), event.confirmedCount(), delete, () -> {
            var task = new Task<Void>() {
                @Override protected Void call() {
                    if (delete) events.delete(id);
                    else events.cancel(id);
                    return null;
                }
            };
            task.setOnSucceeded(e -> {
                popup.close();
                if (delete) main.back();
                main.changed(delete ? "Event deleted" : "Event cancelled");
            });
            task.setOnFailed(e -> popup.failure(task.getException() instanceof BusinessException ex
                    ? ex.getMessage() : "Could not save changes. Try again.", this::refresh));
            session.submit(task);
        });
    }

    @Override public void stop() {
        if (pending != null) pending.cancel(false);
        pending = null;
    }
}
