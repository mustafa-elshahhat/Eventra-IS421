package com.eventra.controller;

import static com.eventra.report.ReportFilters.DisplayStatus.*;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import com.eventra.report.ReportData.EventListing;
import com.eventra.report.ReportFilters.Dates;
import com.eventra.report.ReportFilters.DisplayStatus;
import com.eventra.report.ReportFilters.Events;
import com.eventra.service.BusinessException;
import com.eventra.service.EventService;
import com.eventra.service.ReportService;
import com.eventra.util.AppSession;

import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.util.Duration;

public final class EventsController {
    private record Choice(Long id, String name) {
        @Override public String toString() { return name; }
    }

    private record Results(List<EventListing> rows, List<Choice> categories, List<Choice> venues) {
    }

    private static final List<String> STATUSES = List.of("All statuses", "Upcoming", "Ongoing", "Completed", "Cancelled");
    private static final List<DisplayStatus> STATES = List.of(UPCOMING, ONGOING, COMPLETED, CANCELLED);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);

    @FXML private StackPane root;
    private final StackPane overlay = new StackPane();
    @FXML private VBox page, state;
    @FXML private HBox footer, searchBox;
    @FXML private FlowPane chips, toolbar;
    @FXML private Label resultCount, message, hint, rangeLabel, pageNumber;
    @FXML private Button clearSearch, clear, previous, next, recover, dateRange;
    @FXML private Icon stateIcon;
    @FXML private ProgressIndicator spinner;
    @FXML private TextField search;
    @FXML private ComboBox<Choice> category, venue;
    @FXML private ComboBox<String> status;
    @FXML private ComboBox<Integer> pageSize;
    @FXML private TableView<EventListing> table;
    @FXML private TableColumn<EventListing, EventListing> titleColumn, dateColumn, venueColumn,
            capacityColumn, statusColumn, actionsColumn;

    private final ReportService reports = new ReportService();
    private final EventService events = new EventService();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(250));
    private final List<EventListing> results = new ArrayList<>();
    private AppSession session;
    private MainController main;
    @FXML private Button createEvent;
    private boolean customSort, defaultSort;
    private EventOverlay popup;
    private Task<Results> pending;
    private Dates dates = Dates.ALL;
    private int index;
    private boolean setting, writing, loaded;

    @FXML
    private void initialize() {
        category.getItems().add(new Choice(null, "All categories"));
        venue.getItems().add(new Choice(null, "All venues"));
        status.getItems().setAll(STATUSES);
        for (ComboBox<?> box : List.of(category, venue, status)) {
            box.getSelectionModel().selectFirst();
            box.valueProperty().addListener((o, old, value) -> changed(false));
        }
        clearSearch.visibleProperty().bind(search.textProperty().isNotEmpty());
        search.focusedProperty().addListener((o, old, value) -> searchBox.pseudoClassStateChanged(
                javafx.css.PseudoClass.getPseudoClass("focused"), value));
        search.textProperty().addListener((o, old, value) -> changed(true));
        search.setOnAction(e -> refresh());
        debounce.setOnFinished(e -> refresh());
        pageSize.getItems().setAll(10, 15, 25, 50);
        pageSize.setValue(15);
        pageSize.setOnAction(event -> {
            index = 0;
            displayPage();
        });
        setupTable();
        overlay.setId("overlay");
        overlay.setVisible(false);
        overlay.setManaged(false);
        popup = new EventOverlay(root, page, overlay);
        toolbar.widthProperty().addListener((o, old, width) -> layoutFilters(width.doubleValue()));
    }

    void start(AppSession session, MainController main) {
        this.main = main;
        createEvent.setOnAction(e -> main.openForm(null));
        this.session = session;
    }

    StackPane layer() {
        return overlay;
    }

    public void setUpcoming() {
        status.getSelectionModel().select(1);
    }

    public void focusSearch() {
        if (!overlay.isVisible()) {
            search.requestFocus();
            search.selectAll();
        }
    }

    private void layoutFilters(double width) {
        // Reserve a second line for date and reset controls on narrower windows.
        double tail = category.prefWidth(-1) + venue.prefWidth(-1) + status.prefWidth(-1) + toolbar.getHgap() * 3;
        double all = tail + dateRange.prefWidth(-1) + clear.prefWidth(-1) + toolbar.getHgap() * 2;
        searchBox.setPrefWidth(Math.max(174, Math.min(480, width - (width >= all + 174 ? all : tail) - 10)));
    }

    private void setupTable() {
        configure(titleColumn, row -> EventCells.lines(row.event().title(), row.event().categoryName(), "row-title"),
                Comparator.comparing(row -> row.event().title(), String.CASE_INSENSITIVE_ORDER));
        configure(dateColumn, row -> EventCells.date(row.event()), Comparator.comparing(row -> row.event().start()));
        configure(venueColumn, row -> EventCells.lines(row.event().venueName(), row.city(), "venue-name"),
                Comparator.comparing(row -> row.event().venueName(), String.CASE_INSENSITIVE_ORDER));
        configure(capacityColumn, row -> EventCells.capacity(row.event()), Comparator.comparingInt(row -> row.event().capacity()));
        configure(statusColumn, row -> EventCells.badge(row.event()), Comparator.comparing(row -> row.event().displayStatus()));
        configure(actionsColumn, row -> EventCells.actions(row, this::menu), null);
        actionsColumn.getStyleClass().add("actions");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.widthProperty().addListener((o, old, width) -> sizeColumns(width.doubleValue()));
        table.setSortPolicy(view -> {
            index = 0;
            sort(true);
            return true;
        });
        dateColumn.setSortType(TableColumn.SortType.DESCENDING);
        table.getSortOrder().add(dateColumn);
        table.setOnSort(e -> {
            if (!defaultSort) customSort = true;
        });
        table.setRowFactory(view -> {
            var row = new TableRow<EventListing>();
            row.setOnMouseClicked(e -> {
                if (!row.isEmpty() && e.getClickCount() == 2
                        && e.getButton() == javafx.scene.input.MouseButton.PRIMARY) {
                    open(row.getItem());
                }
            });
            return row;
        });
        table.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, key -> {
            var item = table.getSelectionModel().getSelectedItem();
            if (item != null && key.getCode() == KeyCode.ENTER && key.getTarget() == table) {
                key.consume();
                open(item);
            } else if (item != null && (key.getCode() == KeyCode.CONTEXT_MENU
                    || key.isShiftDown() && key.getCode() == KeyCode.F10)) {
                key.consume();
                menu(table, item);
            }
        });
    }

    private void sizeColumns(double width) {
        double space = width - 14;
        double actions = width > 1250 ? 94 : 76;
        double statusWidth = width > 1250 ? 154 : 126;
        double fluid = Math.max(500, space - actions - statusWidth);
        double[] sizes = {fluid * 0.34, fluid * 0.257, fluid * 0.238, fluid * 0.165, statusWidth, actions};
        if (width < 790) {
            // Keep times, the status dot and the menu legible on scaled, narrow windows.
            double titles = Math.max(160, space - 411);
            sizes = new double[] {titles * 0.55, 145, titles * 0.45, 90, 106, 70};
        }
        for (int i = 0; i < sizes.length; i++) {
            table.getColumns().get(i).setPrefWidth(Math.floor(sizes[i]));
        }
    }

    private static void configure(TableColumn<EventListing, EventListing> column, Function<EventListing, Node> graphic,
            Comparator<EventListing> comparator) {
        column.setCellValueFactory(data -> new ReadOnlyObjectWrapper<>(data.getValue()));
        column.setCellFactory(c -> EventCells.cell(graphic));
        column.setReorderable(false);
        if (comparator != null) column.setComparator(comparator);
    }

    private void sort(boolean resetScroll) {
        var comparator = table.getComparator();
        Comparator<EventListing> byId = Comparator.comparingLong(row -> row.event().eventId());
        results.sort(comparator == null ? byId : comparator.thenComparing(byId));
        displayPage(resetScroll);
    }

    private void displayPage() {
        displayPage(true);
    }

    private void displayPage(boolean resetScroll) {
        int size = pageSize.getValue();
        int count = results.size();
        int pages = Math.max(1, (count + size - 1) / size);
        index = Math.clamp(index, 0, pages - 1);
        int first = index * size;
        int end = Math.min(count, first + size);
        table.getItems().setAll(results.subList(first, end));
        if (resetScroll && count > 0) table.scrollTo(0);
        rangeLabel.setText("Showing " + (count == 0 ? 0 : first + 1) + "–" + end + " of " + count
                + (count == 1 ? " event" : " events"));
        previous.setDisable(index == 0);
        next.setDisable(index >= pages - 1);
        pageNumber.setText("Page " + (index + 1) + " of " + pages);
    }

    @FXML private void previousPage() { index--; displayPage(); }
    @FXML private void nextPage() { index++; displayPage(); }
    @FXML private void clearSearch() { search.clear(); search.requestFocus(); }

    @FXML
    private void reset() {
        setting = true;
        search.clear();
        for (var box : List.of(category, venue, status)) box.getSelectionModel().selectFirst();
        dates = Dates.ALL;
        setting = false;
        changed(false);
    }

    @FXML
    private void chooseDates() {
        popup.dates(dates, selected -> {
            dates = selected;
            changed(false);
        });
    }

    private void changed(boolean delay) {
        if (setting || session == null || writing) return;
        index = 0;
        cancelRead();
        table.getSelectionModel().clearSelection();
        indicators();
        if (delay) debounce.playFromStart();
        else refresh();
    }

    private void indicators() {
        chips.getChildren().clear();
        for (ComboBox<?> box : List.of(category, venue, status)) {
            if (box.getSelectionModel().getSelectedIndex() > 0) {
                chip(box.getValue().toString(), () -> box.getSelectionModel().selectFirst());
            }
        }
        if (!dates.equals(Dates.ALL)) {
            String text = dates.from() == null ? "Through " + DAY.format(dates.through())
                    : dates.through() == null ? "From " + DAY.format(dates.from())
                    : DAY.format(dates.from()) + " – " + DAY.format(dates.through());
            chip(text, () -> { dates = Dates.ALL; changed(false); });
        }
        visible(chips, !chips.getChildren().isEmpty());
        clear.setDisable(chips.getChildren().isEmpty() && search.getText().isBlank());
    }

    private void chip(String text, Runnable remove) {
        Button chip = new Button(text, new Icon("close"));
        chip.getStyleClass().add("chip");
        chip.setContentDisplay(ContentDisplay.RIGHT);
        chip.setTooltip(new Tooltip("Remove filter: " + text));
        chip.setAccessibleText("Remove " + text);
        chip.setOnAction(e -> remove.run());
        chips.getChildren().add(chip);
    }

    @FXML
    public void refresh() {
        if (writing || overlay.isVisible()) return;
        cancelRead();
        indicators();
        var selection = table.getSelectionModel().getSelectedItem();
        var flow = (javafx.scene.control.skin.VirtualFlow<?>) table.lookup(".virtual-flow");
        double position = flow == null ? 0 : flow.getPosition();
        int selected = status.getSelectionModel().getSelectedIndex();
        if (!customSort) {
            defaultSort = true;
            dateColumn.setSortType(selected == 1 ? TableColumn.SortType.ASCENDING : TableColumn.SortType.DESCENDING);
            defaultSort = false;
        }
        var filter = new Events(search.getText().strip(), category.getValue().id(), venue.getValue().id(),
                dates, selected <= 0 ? null : STATES.get(selected - 1));
        boolean catalog = !loaded;
        showState("Loading events…", "", null, null);
        var task = new Task<Results>() {
            @Override protected Results call() throws Exception {
                session.ensureReady();
                var rows = reports.eventListings(filter);
                if (!catalog) return new Results(rows, List.of(), List.of());
                return new Results(rows,
                        reports.searchCategories(null).stream().map(c -> new Choice(c.id(), c.name())).toList(),
                        reports.searchVenues(null).stream().map(v -> new Choice(v.id(), v.name())).toList());
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (pending != task) return;
            var data = task.getValue();
            if (catalog) {
                setting = true;
                category.getItems().addAll(data.categories());
                venue.getItems().addAll(data.venues());
                setting = false;
                loaded = true;
            }
            results.clear();
            results.addAll(data.rows());
            resultCount.setText(Integer.toString(results.size()));
            sort(selection == null);
            if (results.isEmpty()) {
                if (clear.isDisabled()) showState("No events yet", "Your events will appear here.", null, null);
                else showState("No matching events", "Try another title or remove a filter.", "Clear filters", this::reset);
            } else {
                state.setVisible(false);
                table.setVisible(true);
                if (selection != null) {
                    table.getItems().stream().filter(row -> row.event().eventId() == selection.event().eventId())
                            .findFirst().ifPresent(table.getSelectionModel()::select);
                    if (flow != null) flow.setPosition(position);
                }
                visible(footer, true);
            }
        });
        task.setOnFailed(e -> {
            if (pending != task) return;
            System.err.println("Events load failed: " + task.getException());
            showState("Could not load events", "Check the database connection and try again.", "Retry", this::refresh);
        });
        session.submit(task);
    }

    private static void visible(Node node, boolean show) {
        node.setVisible(show);
        node.setManaged(show);
    }

    private void showState(String title, String text, String action, Runnable handler) {
        table.setVisible(false);
        visible(footer, false);
        state.setVisible(true);
        message.setText(title);
        hint.setText(text);
        boolean loading = text.isEmpty();
        if (loading || "Retry".equals(action)) resultCount.setText("");
        visible(spinner, loading);
        visible(stateIcon, !loading);
        stateIcon.setName("Retry".equals(action) ? "triangle-alert" : action == null ? "calendar" : "search");
        visible(recover, handler != null);
        recover.setText(action);
        recover.setOnAction(e -> handler.run());
    }

    private void open(EventListing item) {
        if (writing || overlay.isVisible()) return;
        table.getSelectionModel().select(item);
        table.requestFocus();
        main.openDetails(item.event().eventId());
    }

    private void menu(Node anchor, EventListing listing) {
        if (writing || overlay.isVisible()) return;
        table.getSelectionModel().select(listing);
        popup.menu(anchor, listing, () -> open(listing),
                delete -> popup.confirm(listing.event().title(), listing.event().confirmed(), delete,
                        () -> write(listing, delete)), this::refresh);
    }

    private void write(EventListing listing, boolean delete) {
        if (writing) return;
        writing = true;
        cancelRead();
        var task = new Task<Void>() {
            @Override protected Void call() {
                long id = listing.event().eventId();
                if (delete) events.delete(id);
                else events.cancel(id);
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            writing = false;
            popup.close();
            main.changed(delete ? "Event deleted" : "Event cancelled");
        });
        task.setOnFailed(e -> {
            writing = false;
            var cause = task.getException();
            popup.failure(cause instanceof BusinessException ? cause.getMessage() : "Unable to save changes. Try again.",
                    this::refresh);
        });
        session.submit(task);
    }

    private void cancelRead() {
        debounce.stop();
        if (pending != null) pending.cancel(false);
        pending = null;
    }

    public void stop() {
        cancelRead();
    }
}
