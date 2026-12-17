package com.eventra.controller;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import com.eventra.service.ReportService.CatalogItem;
import com.eventra.service.ReportService.Availability;
import java.util.Locale;
import com.eventra.service.ReportService;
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

public final class CatalogController {
    @FXML private StackPane catalogRoot;
    @FXML private VBox directory, state;
    @FXML private HBox searchBox, footer;
    @FXML private TextField search;
    @FXML private ComboBox<String> scope;
    @FXML private ComboBox<Integer> pageSize;
    @FXML private Button addRecord, previous, next, clear, clearSearch, recover;
    @FXML private Label resultCount, message, hint, rangeLabel, pageNumber;
    @FXML private Icon stateIcon;
    @FXML private ProgressIndicator spinner;
    @FXML private TableView<CatalogItem> catalogTable;
    @FXML private TableColumn<CatalogItem, String> nameColumn, textColumn, cityColumn;
    @FXML private TableColumn<CatalogItem, Long> countColumn, capacityColumn, upcomingColumn;
    @FXML private Label catalogTitle;
    @FXML private FlowPane toolbar;
    @FXML private Button checkAvailability, slotChip;
    @FXML private HBox availabilityBar, capacityBox;
    @FXML private TextField minCapacity;
    private boolean venue;
    private Availability slot;
    private String singular, plural;
    @FXML private TableColumn<CatalogItem, CatalogItem> actionsColumn;

    private final ReportService reports = new ReportService();
    private final StackPane overlay = new StackPane();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(250));
    private final List<CatalogItem> rows = new ArrayList<>();
    private MainController main;
    private AppSession session;
    private EventOverlay popup;
    private Task<List<CatalogItem>> pending;
    private int page;
    private boolean resetting;

    @FXML private void initialize() {
        show(overlay, false);
        popup = new EventOverlay(catalogRoot, directory, overlay);
        minCapacity.setTextFormatter(new TextFormatter<>(change ->
                change.getControlNewText().matches("[0-9]{0,10}") ? change : null));
        minCapacity.textProperty().addListener(obs -> changed(true));
        minCapacity.focusedProperty().addListener((o, old, focused) ->
                capacityBox.pseudoClassStateChanged(PseudoClass.getPseudoClass("focused"), focused));
        scope.valueProperty().addListener(obs -> changed(false));
        search.focusedProperty().addListener((obs, old, focused) ->
                searchBox.pseudoClassStateChanged(PseudoClass.getPseudoClass("focused"), focused));
        clearSearch.visibleProperty().bind(search.textProperty().isNotEmpty());
        search.textProperty().addListener(obs -> changed(true));
        search.setOnAction(e -> refresh());
        debounce.setOnFinished(e -> refresh());
        pageSize.getItems().setAll(10, 15, 25, 50);
        pageSize.setValue(15);
        pageSize.valueProperty().addListener(obs -> { page = 0; display(true); });
    }

    void start(AppSession session, MainController main, boolean venue) {
        this.session = session;
        this.main = main;
        this.venue = venue;
        singular = venue ? "venue" : "category";
        plural = venue ? "venues" : "categories";
        catalogTitle.setText(venue ? "Venues" : "Categories");
        catalogTable.setAccessibleText(catalogTitle.getText());
        addRecord.setText("Add " + singular);
        addRecord.setOnAction(e -> main.catalogForm(venue, null));
        show(checkAvailability, venue);
        show(capacityBox, venue);
        search.setPromptText(venue ? "Search by name, city or address" : "Search by name or description");
        search.setAccessibleText(search.getPromptText());
        scope.setAccessibleText(venue ? "City" : "Related events");
        resetting = true;
        if (venue) scope.getItems().add("All cities");
        else scope.getItems().setAll("All categories", "With events", "Without events");
        scope.getSelectionModel().selectFirst();
        resetting = false;
        toolbar.widthProperty().addListener((o, old, width) -> {
            double rest = width.doubleValue() - scope.prefWidth(-1) - clear.prefWidth(-1)
                    - (venue ? capacityBox.prefWidth(-1) : 0) - 4 * toolbar.getHgap();
            searchBox.setPrefWidth(Math.clamp(rest, 180, 415));
            search.setPromptText(rest < 295 ? "Search…" : search.getAccessibleText());
        });
        setupTable();
        refresh();
    }

    StackPane layer() { return overlay; }

    void focusSearch() {
        search.requestFocus();
        search.selectAll();
    }

    private void setupTable() {
        nameColumn.setText(venue ? "Venue" : "Category");
        textColumn.setText(venue ? "Address" : "Description");
        cityColumn.setVisible(venue);
        capacityColumn.setVisible(venue);
        upcomingColumn.setVisible(!venue);
        textColumn(nameColumn, CatalogItem::name, "person-name");
        textColumn(cityColumn, CatalogItem::city, "contact-value");
        textColumn(textColumn, item -> venue ? item.address() : item.description(), "contact-value");
        capacityColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>((long) cell.getValue().capacity()));
        countColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().total()));
        upcomingColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().upcoming()));
        for (var column : List.of(capacityColumn, countColumn, upcomingColumn)) {
            column.getStyleClass().add("registration-total");
        }
        actionsColumn.getStyleClass().add("actions");
        actionsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        actionsColumn.setCellFactory(column -> new TableCell<>() {
            private final Button button = new Button("", new Icon("more"));
            {
                button.getStyleClass().add("action-button");
                button.setOnAction(e -> menu(button, getItem()));
            }
            @Override protected void updateItem(CatalogItem value, boolean empty) {
                super.updateItem(value, empty);
                setGraphic(empty || value == null ? null : button);
                if (value != null) button.setAccessibleText("Actions for " + value.name());
            }
        });
        for (var column : catalogTable.getColumns()) column.setReorderable(false);
        catalogTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        catalogTable.widthProperty().addListener((o, old, width) -> {
            double available = width.doubleValue() - 14;
            int actions = available < 850 ? 70 : 92;
            double number = Math.clamp(available * 0.115, 92, 165);
            double rest = available - actions - 2 * number;
            nameColumn.setPrefWidth(rest * (venue ? 0.38 : 0.34));
            cityColumn.setPrefWidth(rest * 0.20);
            textColumn.setPrefWidth(rest * (venue ? 0.42 : 0.66));
            countColumn.setPrefWidth(number);
            capacityColumn.setPrefWidth(number);
            upcomingColumn.setPrefWidth(number);
            actionsColumn.setPrefWidth(actions);
        });
        catalogTable.setSortPolicy(table -> { page = 0; sort(); display(true); return true; });
        catalogTable.getSortOrder().add(nameColumn);
        catalogTable.setRowFactory(table -> {
            var row = new TableRow<CatalogItem>();
            row.setOnMouseClicked(e -> {
                if (!row.isEmpty() && e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) open(row.getItem());
            });
            return row;
        });
        catalogTable.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            var item = catalogTable.getSelectionModel().getSelectedItem();
            if (item == null) return;
            if (e.getCode() == KeyCode.ENTER && e.getTarget() == catalogTable) {
                e.consume();
                open(item);
            } else if (e.getCode() == KeyCode.CONTEXT_MENU || e.isShiftDown() && e.getCode() == KeyCode.F10) {
                e.consume();
                menu(catalogTable, item);
            }
        });
    }

    private void textColumn(TableColumn<CatalogItem, String> column, Function<CatalogItem, String> read, String style) {
        column.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(read.apply(cell.getValue())));
        column.setComparator(Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));
        column.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                getStyleClass().removeAll(style, "missing");
                setText(empty ? null : value == null ? "—" : value);
                setTooltip(empty || value == null ? null : new Tooltip(value));
                getStyleClass().add(value == null ? "missing" : style);
            }
        });
    }

    private void sort() {
        var order = catalogTable.getComparator();
        Comparator<CatalogItem> byId = Comparator.comparingLong(row -> row.id());
        rows.sort(order == null ? byId : order.thenComparing(byId));
    }

    private void display(boolean resetScroll) {
        int size = pageSize.getValue(), count = rows.size();
        int pages = Math.max(1, (count + size - 1) / size);
        page = Math.clamp(page, 0, pages - 1);
        int first = page * size, end = Math.min(count, first + size);
        catalogTable.getItems().setAll(rows.subList(first, end));
        if (resetScroll && count > 0) catalogTable.scrollTo(0);
        rangeLabel.setText("Showing " + (count == 0 ? 0 : first + 1) + "–" + end + " of " + count
                + " " + (count == 1 ? singular : plural));
        pageNumber.setText("Page " + (page + 1) + " of " + pages);
        previous.setDisable(page == 0);
        next.setDisable(page >= pages - 1);
    }

    @FXML private void previousPage() { page--; display(true); }
    @FXML private void nextPage() { page++; display(true); }
    @FXML private void clearSearch() { search.clear(); search.requestFocus(); }
    @FXML private void reset() {
        resetting = true;
        slot = null;
        minCapacity.clear();
        search.clear();
        scope.getSelectionModel().selectFirst();
        resetting = false;
        changed(false);
    }

    private void changed(boolean delay) {
        if (resetting) return;
        page = 0;
        catalogTable.getSelectionModel().clearSelection();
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
        int filter = scope.getSelectionModel().getSelectedIndex();
        String city = filter > 0 && venue ? scope.getValue() : null;
        long minimum = minCapacity.getText().isBlank() ? 1 : Long.parseLong(minCapacity.getText());
        clear.setDisable(term.isEmpty() && filter == 0 && minCapacity.getText().isEmpty() && slot == null);
        show(availabilityBar, slot != null);
        if (minimum > Integer.MAX_VALUE || minimum == 0) {
            resultCount.setText("0");
            state("Invalid capacity", "Enter a positive whole number up to 2147483647.", false);
            return;
        }
        if (slot != null) {
            slot = new Availability(slot.start(), slot.end(), (int) minimum);
            var date = EventDetailsController.DATE;
            slotChip.setText("Available  ·  " + date.format(slot.start()) + " – " + date.format(slot.end()) + "  ·  Cairo");
            slotChip.setTooltip(new Tooltip("Remove schedule filter"));
        }
        var window = slot;
        var selected = catalogTable.getSelectionModel().getSelectedItem();
        var flow = (VirtualFlow<?>) catalogTable.lookup(".virtual-flow");
        double position = flow == null ? 0 : flow.getPosition();
        state("Loading " + plural + "…", "", false);
        resultCount.setText("");
        var task = new Task<List<CatalogItem>>() {
            @Override protected List<CatalogItem> call() throws Exception {
                session.ensureReady();
                return venue ? reports.venues(window) : reports.categories();
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (pending != task) return;
            var data = task.getValue();
            if (venue && window == null) {
                resetting = true;
                var cities = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                data.forEach(row -> cities.add(row.city()));
                scope.getItems().setAll("All cities");
                scope.getItems().addAll(cities);
                scope.getSelectionModel().selectFirst();
                if (city != null) cities.stream().filter(city::equalsIgnoreCase).findFirst().ifPresent(scope::setValue);
                resetting = false;
            }
            rows.clear();
            for (var item : data) {
                if (venue && (item.capacity() < minimum || scope.getSelectionModel().getSelectedIndex() > 0
                        && !item.city().equalsIgnoreCase(scope.getValue()))) continue;
                if (!venue && filter > 0 && (filter == 1) != (item.total() > 0)) continue;
                String detail = venue ? item.city() + " " + item.address()
                        : java.util.Objects.toString(item.description(), "");
                if ((item.name() + " " + detail).toLowerCase(Locale.ROOT).contains(term)) rows.add(item);
            }
            resultCount.setText(Integer.toString(rows.size()));
            sort();
            display(selected == null);
            catalogTable.getSelectionModel().clearSelection();
            if (rows.isEmpty()) {
                if (window != null) state("No available venues", "Try another schedule, city or minimum capacity.", false);
                else if (clear.isDisabled()) state("No " + plural + " yet", "Add your first " + singular + " to start planning events.", false);
                else state("No matching " + plural, "Try another search or clear the filters.", false);
                return;
            }
            state.setVisible(false);
            catalogTable.setVisible(true);
            show(footer, true);
            if (selected != null) {
                catalogTable.getItems().stream().filter(r -> r.id() == selected.id())
                        .findFirst().ifPresent(catalogTable.getSelectionModel()::select);
                if (flow != null) flow.setPosition(position);
            }
        });
        task.setOnFailed(e -> {
            if (pending == task) state("Could not load " + plural, "Check your connection and try again.", true);
        });
        session.submit(task);
    }

    private void state(String title, String detail, boolean failed) {
        catalogTable.setVisible(false);
        show(footer, false);
        state.setVisible(true);
        message.setText(title);
        hint.setText(detail);
        show(spinner, detail.isEmpty());
        show(stateIcon, !detail.isEmpty());
        stateIcon.setName(failed ? "triangle-alert" : !clear.isDisabled() ? "search" : venue ? "map-pin" : "tag");
        show(recover, failed || !detail.isEmpty() && !clear.isDisabled());
        recover.setText(failed ? "Retry" : "Clear filters");
        recover.setOnAction(e -> { if (failed) refresh(); else reset(); });
    }

    @FXML private void clearSlot() {
        slot = null;
        changed(false);
    }

    @FXML private void availability() {
        AvailabilityDialog.show(popup, session.clock(), slot, minCapacity.getText(), value -> {
            resetting = true;
            slot = value;
            minCapacity.setText(Integer.toString(value.minimum()));
            resetting = false;
            changed(false);
        });
    }

    private void menu(Node anchor, CatalogItem row) {
        if (row == null || overlay.isVisible()) return;
        catalogTable.getSelectionModel().select(row);
        var view = EventOverlay.option("viewRecord", venue ? "Venue details" : "Category details", "open",
                () -> { popup.close(); open(row); });
        var create = EventOverlay.option("planEvent", "Create event", "plus",
                () -> { popup.close(); main.createFor(venue, row.id(), slot); });
        var edit = EventOverlay.option("editRecord", "Edit " + singular, "pencil",
                () -> { popup.close(); main.catalogForm(venue, row.id()); });
        var remove = EventOverlay.option("removeRecord", row.total() == 0 ? "Delete permanently" : "Why can’t I delete?",
                row.total() == 0 ? "trash" : "info", () -> {
                    popup.close();
                    CatalogDetailsController.remove(venue, row.id(), row.name(), row.total(), popup, session, main, null);
                });
        if (row.total() == 0) remove.getStyleClass().add("destructive");
        popup.showMenu(anchor, new VBox(view, create, edit, new Separator(), remove), view);
    }

    private void open(CatalogItem row) {
        if (overlay.isVisible()) return;
        catalogTable.getSelectionModel().select(row);
        catalogTable.requestFocus();
        main.openCatalog(venue, row.id());
    }

    Availability slot() { return slot; }

    private void cancelRead() {
        debounce.stop();
        if (pending != null) pending.cancel(false);
        pending = null;
    }

    void stop() { cancelRead(); }
}
