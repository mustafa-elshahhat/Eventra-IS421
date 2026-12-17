package com.eventra.controller;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import com.eventra.report.ReportData.Occupancy;
import com.eventra.report.ReportFilters.Events;
import com.eventra.service.*;
import com.eventra.util.AppSession;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;

public final class CatalogDetailsController implements DetailPage {
    private record Data(String name, String text, int capacity, List<Occupancy> events) {}
    @FXML private VBox catalogProfile, profileState;
    @FXML private ScrollPane catalogScroll;
    @FXML private HBox nextBox;
    @FXML private Label detailName, detailText, firstMetric, firstNumber, totalEvents, upcomingEvents,
            nextDate, scheduleTitle, profileMessage;
    @FXML private Button recordBack, editRecord, deleteRecord, createHere, nextEvent, retryProfile;
    @FXML private TableView<Occupancy> scheduleTable;
    @FXML private ComboBox<String> eventState;
    @FXML private ProgressIndicator profileBusy;
    private final StackPane overlay = new StackPane();
    private boolean venue;
    private long id;
    private AppSession session;
    private MainController main;
    private EventOverlay popup;
    private Task<Data> pending;
    private List<Occupancy> events = List.of();

    void configure(boolean venue) { this.venue = venue; }
    @Override public StackPane layer() { return overlay; }

    @Override public void start(AppSession session, MainController main, long id, String origin) {
        this.session = session;
        this.main = main;
        this.id = id;
        overlay.setManaged(false);
        overlay.setVisible(false);
        popup = new EventOverlay(catalogProfile, catalogProfile, overlay);
        recordBack.setText("Back to " + origin);
        editRecord.setText(venue ? "Edit venue" : "Edit category");
        firstMetric.setText(venue ? "Maximum capacity" : "Completed events");
        scheduleTitle.setText(venue ? "Venue schedule" : "Related events");
        eventState.getItems().setAll("All statuses", "Upcoming", "Ongoing", "Completed", "Cancelled");
        eventState.getSelectionModel().selectFirst();
        eventState.valueProperty().addListener(obs -> filter());
        setupTable();
        recordBack.requestFocus();
        refresh();
    }

    private static Node date(LocalDateTime time) {
        return EventCells.lines(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).format(time),
                DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(time), "event-date");
    }

    private void column(String title, Function<Occupancy, Node> view) {
        var column = new TableColumn<Occupancy, Occupancy>(title);
        column.setSortable(false);
        column.setReorderable(false);
        column.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        column.setCellFactory(c -> EventCells.cell(view));
        scheduleTable.getColumns().add(column);
    }

    private void setupTable() {
        column(venue ? "Event / Category" : "Event / Venue", row ->
                EventCells.lines(row.title(), venue ? row.categoryName() : row.venueName(), "row-title"));
        column("Starts", row -> date(row.start()));
        column("Ends", row -> date(row.end()));
        column("Capacity", row -> new Label(Integer.toString(row.capacity())));
        column("Confirmed", row -> new Label(Long.toString(row.confirmed())));
        column("Status", EventCells::badge);
        scheduleTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        scheduleTable.widthProperty().addListener((o, old, width) -> {
            double room = width.doubleValue() - 16;
            double date = Math.clamp(room * 0.16, 106, 210);
            double number = Math.clamp(room * 0.12, 88, 155);
            double status = Math.clamp(room * 0.15, 110, 180);
            double[] sizes = {room - 2 * date - 2 * number - status, date, date, number, number, status};
            for (int i = 0; i < sizes.length; i++) scheduleTable.getColumns().get(i).setPrefWidth(sizes[i]);
        });
        scheduleTable.setRowFactory(table -> {
            var row = new TableRow<Occupancy>();
            row.setOnMouseClicked(e -> {
                if (!row.isEmpty() && e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2)
                    main.openDetails(row.getItem().eventId());
            });
            return row;
        });
        scheduleTable.setOnKeyPressed(e -> {
            var selected = scheduleTable.getSelectionModel().getSelectedItem();
            if (selected != null && e.getCode() == KeyCode.ENTER) {
                e.consume();
                main.openDetails(selected.eventId());
            }
        });
    }

    @Override @FXML public void refresh() {
        stop();
        catalogScroll.setVisible(false);
        profileState.setVisible(true);
        profileBusy.setVisible(true);
        retryProfile.setVisible(false);
        profileMessage.setText("Loading details…");
        for (var button : List.of(editRecord, deleteRecord, createHere)) button.setDisable(true);
        var task = new Task<Data>() {
            @Override protected Data call() {
                var criteria = new Events(null, venue ? null : id, venue ? id : null, null, null);
                var related = new ReportService().eventOccupancy(criteria);
                if (venue) {
                    var v = new VenueService().get(id);
                    return new Data(v.name(), v.address() + ", " + v.city(), v.capacity(), related);
                }
                var c = new CategoryService().get(id);
                return new Data(c.name(), c.description() == null || c.description().isBlank()
                        ? "No description provided." : c.description(), 0, related);
            }
        };
        pending = task;
        task.setOnSucceeded(e -> { if (pending == task) render(task.getValue()); });
        task.setOnFailed(e -> {
            if (pending != task) return;
            profileBusy.setVisible(false);
            retryProfile.setVisible(true);
            profileMessage.setText(task.getException() instanceof BusinessException ex ? ex.getMessage()
                    : "Could not load details. Please retry.");
        });
        session.submit(task);
    }

    private void render(Data data) {
        events = data.events();
        detailName.setText(data.name());
        detailText.setText(data.text());
        detailText.setTooltip(new Tooltip(data.text()));
        firstNumber.setText(venue ? Integer.toString(data.capacity()) : Long.toString(count("Completed")));
        totalEvents.setText(Integer.toString(events.size()));
        upcomingEvents.setText(Long.toString(count("Upcoming")));
        nextBox.setVisible(venue);
        nextBox.setManaged(venue);
        var next = events.stream().filter(e -> "Upcoming".equals(e.displayStatus())).findFirst();
        nextEvent.setVisible(next.isPresent());
        nextEvent.setManaged(next.isPresent());
        nextDate.setText("No upcoming events");
        next.ifPresent(item -> {
            nextEvent.setText(item.title());
            nextEvent.setTooltip(new Tooltip(item.title()));
            nextEvent.setOnAction(e -> main.openDetails(item.eventId()));
            nextDate.setText(EventDetailsController.DATE.format(item.start()) + " · Cairo");
        });
        deleteRecord.setText(events.isEmpty() ? "Delete permanently" : "Why can’t I delete?");
        deleteRecord.getStyleClass().setAll("button", "quiet", events.isEmpty() ? "destructive" : "history-help");
        for (var button : List.of(editRecord, deleteRecord, createHere)) button.setDisable(false);
        filter();
        profileState.setVisible(false);
        catalogScroll.setVisible(true);
    }

    private long count(String status) {
        return events.stream().filter(item -> status.equals(item.displayStatus())).count();
    }

    private void filter() {
        String status = eventState.getValue();
        var selected = scheduleTable.getSelectionModel().getSelectedItem();
        var order = List.of("Ongoing", "Upcoming", "Completed", "Cancelled");
        scheduleTable.getItems().setAll(events.stream()
                .filter(row -> eventState.getSelectionModel().getSelectedIndex() == 0 || status.equals(row.displayStatus()))
                .sorted(Comparator.comparingInt(row -> order.indexOf(row.displayStatus()))).toList());
        if (selected != null) scheduleTable.getItems().stream().filter(row -> row.eventId() == selected.eventId())
                .findFirst().ifPresent(scheduleTable.getSelectionModel()::select);
    }

    @FXML private void back() { main.back(); }
    @FXML private void edit() { main.catalogForm(venue, id); }
    @FXML private void create() { main.createFor(venue, id, venue ? main.availability() : null); }

    @FXML private void remove() {
        remove(venue, id, detailName.getText(), events.size(), popup, session, main, () -> {
            eventState.getSelectionModel().selectFirst();
            catalogScroll.setVvalue(1);
            scheduleTable.requestFocus();
        });
    }

    static void remove(boolean venue, long id, String name, long count, EventOverlay popup,
            AppSession session, MainController main, Runnable focusEvents) {
        if (count > 0) {
            popup.related(name, count, focusEvents == null ? () -> main.openCatalog(venue, id) : focusEvents);
            return;
        }
        String type = venue ? "venue" : "category";
        popup.deleteRecord(type, name, () -> {
            var task = new Task<Void>() {
                @Override protected Void call() {
                    if (venue) new VenueService().delete(id);
                    else new CategoryService().delete(id);
                    return null;
                }
            };
            task.setOnSucceeded(e -> {
                popup.close();
                if (focusEvents != null) main.back();
                main.changed(venue ? "Venue deleted" : "Category deleted");
            });
            task.setOnFailed(e -> popup.explain("Deletion unavailable",
                    task.getException() instanceof BusinessException ex ? ex.getMessage()
                            : "Could not delete this " + type + ". Try again.", main::refreshViews));
            session.submit(task);
        });
    }

    @Override public void stop() {
        if (pending != null) pending.cancel(false);
        pending = null;
    }
}
