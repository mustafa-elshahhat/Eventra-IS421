package com.eventra.controller;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import com.eventra.model.enums.RegistrationStatus;
import com.eventra.report.ReportData.Occupancy;
import com.eventra.report.ReportFilters.Dates;
import com.eventra.report.ReportFilters.Registrations;
import com.eventra.service.ReportService;
import com.eventra.service.ReportService.RegistrationRow;
import com.eventra.service.ReportService.Registry;
import com.eventra.util.AppSession;

import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.util.Duration;

public final class RegistrationsController {
    @FXML private StackPane registryRoot;
    @FXML private VBox page, state;
    @FXML private FlowPane chips, toolbar;
    @FXML private HBox searchBox, footer;
    @FXML private TextField search;
    @FXML private ComboBox<String> status;
    @FXML private ComboBox<Integer> pageSize;
    @FXML private Button newRegistration, previous, next, clear, clearSearch, recover, dateRange, eventFilter;
    @FXML private Label resultCount, message, hint, rangeLabel, pageNumber;
    @FXML private Icon stateIcon;
    @FXML private ProgressIndicator spinner;
    @FXML private TableView<RegistrationRow> registryTable;
    @FXML private TableColumn<RegistrationRow, RegistrationRow> attendeeColumn, eventColumn, eventDateColumn,
            registeredColumn, statusColumn, actionsColumn;
    private final ReportService reports = new ReportService();
    private final StackPane overlay = new StackPane();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(250));
    private final List<RegistrationRow> rows = new ArrayList<>();
    private List<Occupancy> catalog = List.of();
    private MainController main;
    private AppSession session;
    private EventOverlay popup;
    private RegistrationActions actions;
    private Task<Registry> pending;
    private int index;
    private boolean resetting;
    private Long eventId;
    private Dates dates = Dates.ALL;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);

    @FXML private void initialize() {
        show(overlay, false);
        popup = new EventOverlay(registryRoot, page, overlay);
        status.getItems().setAll("All statuses", "Confirmed", "Cancelled");
        status.getSelectionModel().selectFirst();
        status.valueProperty().addListener(obs -> changed(false));
        search.focusedProperty().addListener((obs, old, focused) ->
                searchBox.pseudoClassStateChanged(PseudoClass.getPseudoClass("focused"), focused));
        clearSearch.visibleProperty().bind(search.textProperty().isNotEmpty());
        search.textProperty().addListener(obs -> changed(true));
        search.setOnAction(e -> refresh());
        debounce.setOnFinished(e -> refresh());
        pageSize.getItems().setAll(10, 15, 25, 50);
        pageSize.setValue(15);
        pageSize.valueProperty().addListener(obs -> { index = 0; display(true); });
        newRegistration.setOnAction(e -> main.newRegistration(eventId, null));
        search.setTooltip(new Tooltip("Search by attendee name, email or event title"));
        dateRange.setTooltip(new Tooltip("Filter by registration date, not event date"));
        toolbar.widthProperty().addListener((o, old, width) -> {
            double tail = eventFilter.prefWidth(-1) + status.prefWidth(-1) + dateRange.prefWidth(-1)
                    + clear.prefWidth(-1) + 4 * toolbar.getHgap() + 8;
            double space = Math.clamp(width.doubleValue() - tail, 156, 435);
            searchBox.setPrefWidth(space);
            search.setPromptText(space < 275 ? "Search…" : "Search attendees or events");
        });
        setupTable();
    }

    void start(AppSession session, MainController main) {
        this.session = session;
        this.main = main;
        actions = new RegistrationActions(main, session, popup);
        refresh();
    }

    StackPane layer() { return overlay; }
    void focusSearch() { search.requestFocus(); search.selectAll(); }

    private void size(double width) {
        double buttons = width > 950 ? 85 : 68;
        double badge = width > 950 ? 148 : 119;
        double space = width - buttons - badge - 15;
        double date = Math.clamp(space * 0.21, 110, 218);
        registeredColumn.setText(date < 133 ? "Registered" : "Registered on");
        double text = space - 2 * date;
        double[] sizes = { text * 0.51, text * 0.49, date, date, badge, buttons };
        for (int i = 0; i < sizes.length; i++) registryTable.getColumns().get(i).setPrefWidth(sizes[i]);
    }

    private static Node timestamp(LocalDateTime time) {
        return EventCells.lines(DATE.format(time), TIME.format(time), "event-date");
    }

    private void setupTable() {
        column(attendeeColumn, r -> EventCells.lines(r.booking().attendeeName(), r.booking().email(), "row-title"),
                Comparator.comparing(r -> r.booking().attendeeName(), String.CASE_INSENSITIVE_ORDER));
        column(eventColumn, r -> EventCells.lines(r.booking().eventTitle(), r.event().venueName(), "row-title"),
                Comparator.comparing(r -> r.booking().eventTitle(), String.CASE_INSENSITIVE_ORDER));
        column(eventDateColumn, r -> timestamp(r.event().start()), Comparator.comparing(r -> r.event().start()));
        column(registeredColumn, r -> timestamp(r.booking().registeredAt()), Comparator.comparing(r -> r.booking().registeredAt()));
        column(statusColumn, r -> RegistrationActions.badge(r.booking().status()), Comparator.comparing(r -> r.booking().status()));
        column(actionsColumn, row -> {
            var button = new Button("", new Icon("more"));
            button.getStyleClass().add("action-button");
            button.setAccessibleText("Registration actions for " + row.booking().attendeeName());
            button.setOnAction(e -> menu(button, row));
            return button;
        }, null);
        actionsColumn.getStyleClass().add("actions");
        for (var column : registryTable.getColumns()) column.setReorderable(false);
        registryTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        registryTable.widthProperty().addListener((o, old, width) -> size(width.doubleValue()));
        registryTable.setSortPolicy(table -> { index = 0; sort(); display(true); return true; });
        registeredColumn.setSortType(TableColumn.SortType.DESCENDING);
        registryTable.getSortOrder().add(registeredColumn);
        registryTable.setRowFactory(table -> {
            var row = new TableRow<RegistrationRow>();
            row.setOnMouseClicked(e -> {
                if (!row.isEmpty() && e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) open(row.getItem());
            });
            return row;
        });
        registryTable.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            var item = registryTable.getSelectionModel().getSelectedItem();
            if (item == null) return;
            if (e.getCode() == KeyCode.ENTER && e.getTarget() == registryTable) {
                e.consume();
                open(item);
            } else if (e.getCode() == KeyCode.CONTEXT_MENU || e.isShiftDown() && e.getCode() == KeyCode.F10) {
                e.consume();
                menu(registryTable, item);
            }
        });
    }


    private static void column(TableColumn<RegistrationRow, RegistrationRow> col,
            Function<RegistrationRow, Node> view, Comparator<RegistrationRow> comparator) {
        col.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        if (comparator != null) col.setComparator(comparator);
        col.setCellFactory(c -> EventCells.cell(view));
    }

    private void sort() {
        var order = registryTable.getComparator();
        Comparator<RegistrationRow> byId = Comparator.comparingLong(row -> -row.booking().id());
        rows.sort(order == null ? byId : order.thenComparing(byId));
    }

    private void display(boolean resetScroll) {
        int size = pageSize.getValue(), count = rows.size();
        int pages = Math.max(1, (count + size - 1) / size);
        index = Math.clamp(index, 0, pages - 1);
        int first = index * size, end = Math.min(count, first + size);
        registryTable.getItems().setAll(rows.subList(first, end));
        if (resetScroll && count > 0) registryTable.scrollTo(0);
        rangeLabel.setText("Showing " + (count == 0 ? 0 : first + 1) + "–" + end + " of " + count
                + (count == 1 ? " registration" : " registrations"));
        pageNumber.setText("Page " + (index + 1) + " of " + pages);
        previous.setDisable(index == 0);
        next.setDisable(index >= pages - 1);
    }

    @FXML private void previousPage() { index--; display(true); }
    @FXML private void nextPage() { index++; display(true); }
    @FXML private void clearSearch() { search.clear(); search.requestFocus(); }

    @FXML private void reset() {
        resetting = true;
        search.clear();
        eventId = null;
        dates = Dates.ALL;
        status.getSelectionModel().selectFirst();
        resetting = false;
        changed(false);
    }

    @FXML private void chooseDates() {
        popup.dates(dates, value -> { dates = value; changed(false); }, true);
    }

    @FXML private void chooseEvent() {
        var picker = SearchPicker.events(value -> {
            eventId = value.eventId();
            popup.close();
            changed(false);
        });
        picker.setItems(SearchPicker.orderedEvents(catalog));
        var heading = new Label("Filter by event");
        heading.getStyleClass().add("heading");
        var all = new Button("All events");
        all.getStyleClass().add("link");
        all.setOnAction(e -> { eventId = null; popup.close(); changed(false); });
        var done = new Button("Close");
        done.getStyleClass().add("secondary-button");
        done.setOnAction(e -> popup.close());
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var footer = new HBox(all, spacer, done);
        footer.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        var card = new VBox(heading, picker, footer);
        card.getStyleClass().add("filter-dialog");
        popup.show(card, false);
        picker.filter();
        picker.search.requestFocus();
    }

    private void indicators() {
        chips.getChildren().clear();
        eventFilter.setText(eventId == null ? "All events" : "Event");
        eventFilter.setAccessibleText(eventId == null ? "Filter by event" : "Change event filter");
        if (eventId != null) catalog.stream().filter(row -> eventId.equals(row.eventId())).findFirst()
                .ifPresent(event -> chip(event.title() + " · " + DATE.format(event.start()), () -> {
                    eventId = null;
                    changed(false);
                }));
        if (status.getSelectionModel().getSelectedIndex() > 0) chip(status.getValue(), () -> status.getSelectionModel().selectFirst());
        if (!Dates.ALL.equals(dates)) {
            String span = dates.from() == null ? "through " + DATE.format(dates.through())
                    : dates.through() == null ? "from " + DATE.format(dates.from())
                    : DATE.format(dates.from()) + " – " + DATE.format(dates.through());
            chip("Registered " + span, () -> { dates = Dates.ALL; changed(false); });
        }
        show(chips, !chips.getChildren().isEmpty());
        clear.setDisable(!chips.isVisible() && search.getText().isBlank());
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


    private void changed(boolean delay) {
        if (resetting) return;
        index = 0;
        registryTable.getSelectionModel().clearSelection();
        cancelRead();
        if (delay) debounce.playFromStart();
        else refresh();
    }

    private static void show(Node node, boolean value) {
        node.setVisible(value);
        node.setManaged(value);
    }

    @FXML void refresh() {
        if (overlay.isVisible()) return;
        cancelRead();
        String term = search.getText().strip().toLowerCase(Locale.ROOT);
        int filter = status.getSelectionModel().getSelectedIndex();
        var criteria = new Registrations(null, eventId, filter == 0 ? null
                : filter == 1 ? RegistrationStatus.CONFIRMED : RegistrationStatus.CANCELLED, dates);
        indicators();
        var selected = registryTable.getSelectionModel().getSelectedItem();
        var flow = (VirtualFlow<?>) registryTable.lookup(".virtual-flow");
        double position = flow == null ? 0 : flow.getPosition();
        state("Loading registrations…", "", false);
        resultCount.setText("");
        var task = new Task<Registry>() {
            @Override protected Registry call() throws Exception {
                session.ensureReady();
                var data = reports.registry(criteria);
                return new Registry(data.events(), data.rows().stream().filter(row -> {
                    var link = row.booking();
                    return (link.attendeeName() + " " + link.email() + " " + link.eventTitle())
                            .toLowerCase(Locale.ROOT).contains(term);
                }).toList());
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (pending != task) return;
            rows.clear();
            rows.addAll(task.getValue().rows());
            catalog = task.getValue().events();
            resultCount.setText(Integer.toString(rows.size()));
            sort();
            display(selected == null);
            registryTable.getSelectionModel().clearSelection();
            if (rows.isEmpty()) {
                if (clear.isDisabled()) state("No registrations yet", "Select an event and attendee to create the first registration.", false);
                else state("No matching registrations", "Try a different attendee or event, or clear the filters.", false);
                return;
            }
            state.setVisible(false);
            registryTable.setVisible(true);
            show(footer, true);
            if (selected != null) {
                registryTable.getItems().stream().filter(r -> r.booking().id() == selected.booking().id())
                        .findFirst().ifPresent(registryTable.getSelectionModel()::select);
                if (flow != null) flow.setPosition(position);
            }
        });
        task.setOnFailed(e -> {
            if (pending == task) state("Could not load registrations", "Check your connection and try again.", true);
        });
        session.submit(task);
    }

    private void state(String title, String detail, boolean failed) {
        registryTable.setVisible(false);
        show(footer, false);
        state.setVisible(true);
        message.setText(title);
        hint.setText(detail);
        show(spinner, detail.isEmpty());
        show(stateIcon, !detail.isEmpty());
        stateIcon.setName(failed ? "triangle-alert" : clear.isDisabled() ? "clipboard-list" : "search");
        show(recover, failed || !detail.isEmpty() && !clear.isDisabled());
        recover.setText(failed ? "Retry" : "Clear filters");
        recover.setOnAction(e -> { if (failed) refresh(); else reset(); });
    }


    private void open(RegistrationRow row) {
        if (overlay.isVisible()) return;
        registryTable.getSelectionModel().select(row);
        registryTable.requestFocus();
        main.openRegistration(row.booking().id());
    }

    private void menu(Node anchor, RegistrationRow row) {
        if (overlay.isVisible()) return;
        registryTable.getSelectionModel().select(row);
        actions.menu(anchor, RegistrationActions.Target.from(row));
    }

    private void cancelRead() {
        debounce.stop();
        if (pending != null) pending.cancel(false);
        pending = null;
    }

    void stop() { cancelRead(); }
}
