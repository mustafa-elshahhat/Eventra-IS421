package com.eventra.controller;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import com.eventra.report.ReportData.AttendeeListing;
import com.eventra.service.AttendeeService;
import com.eventra.service.BusinessException;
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

public final class AttendeesController {
    @FXML private StackPane peopleRoot;
    @FXML private VBox directory, state;
    @FXML private HBox searchBox, footer;
    @FXML private TextField search;
    @FXML private ComboBox<String> registrationFilter;
    @FXML private ComboBox<Integer> pageSize;
    @FXML private Button addAttendee, previous, next, clear, clearSearch, recover;
    @FXML private Label resultCount, message, hint, rangeLabel, pageNumber;
    @FXML private Icon stateIcon;
    @FXML private ProgressIndicator spinner;
    @FXML private TableView<AttendeeListing> peopleTable;
    @FXML private TableColumn<AttendeeListing, String> nameColumn, emailColumn, phoneColumn;
    @FXML private TableColumn<AttendeeListing, Long> countColumn;
    @FXML private TableColumn<AttendeeListing, AttendeeListing> actionsColumn;

    private final ReportService reports = new ReportService();
    private final StackPane overlay = new StackPane();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(250));
    private final List<AttendeeListing> rows = new ArrayList<>();
    private MainController main;
    private AppSession session;
    private EventOverlay popup;
    private Task<List<AttendeeListing>> pending;
    private int page;
    private boolean resetting;

    @FXML private void initialize() {
        show(overlay, false);
        popup = new EventOverlay(peopleRoot, directory, overlay);
        registrationFilter.getItems().setAll("All attendees", "With registrations", "Without registrations");
        registrationFilter.getSelectionModel().selectFirst();
        registrationFilter.valueProperty().addListener(obs -> changed(false));
        search.focusedProperty().addListener((obs, old, focused) ->
                searchBox.pseudoClassStateChanged(PseudoClass.getPseudoClass("focused"), focused));
        clearSearch.visibleProperty().bind(search.textProperty().isNotEmpty());
        search.textProperty().addListener(obs -> changed(true));
        search.setOnAction(e -> refresh());
        debounce.setOnFinished(e -> refresh());
        pageSize.getItems().setAll(10, 15, 25, 50);
        pageSize.setValue(15);
        pageSize.valueProperty().addListener(obs -> { page = 0; display(true); });
        addAttendee.setOnAction(e -> main.openAttendeeForm(null));
        setupTable();
    }

    void start(AppSession session, MainController main) {
        this.session = session;
        this.main = main;
        refresh();
    }

    StackPane layer() { return overlay; }

    void focusSearch() {
        search.requestFocus();
        search.selectAll();
    }

    private void setupTable() {
        textColumn(nameColumn, item -> item.attendee().fullName(), "person-name");
        textColumn(emailColumn, item -> item.attendee().email(), "contact-value");
        textColumn(phoneColumn, item -> item.attendee().phone(), "contact-value");
        peopleTable.setAccessibleHelp("Enter opens full attendee details. Counts include cancelled registrations.");
        countColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().registrations()));
        countColumn.getStyleClass().add("registration-total");
        countColumn.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(Long value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty || value == null ? null : value.toString());
                setTooltip(empty ? null : new Tooltip("Includes confirmed and cancelled registrations"));
                setAccessibleHelp("Total includes confirmed and cancelled registrations.");
            }
        });
        actionsColumn.getStyleClass().add("actions");
        actionsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        actionsColumn.setCellFactory(column -> new TableCell<>() {
            private final Button button = new Button("", new Icon("more"));
            {
                button.getStyleClass().add("action-button");
                button.setOnAction(e -> menu(button, getItem()));
            }
            @Override protected void updateItem(AttendeeListing value, boolean empty) {
                super.updateItem(value, empty);
                setGraphic(empty || value == null ? null : button);
                if (value != null) button.setAccessibleText("Actions for " + value.attendee().fullName());
            }
        });
        for (var column : peopleTable.getColumns()) column.setReorderable(false);
        peopleTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        peopleTable.widthProperty().addListener((o, old, width) -> {
            double available = width.doubleValue() - 14;
            int actions = available < 850 ? 70 : 92;
            int count = available < 850 ? 126 : 158;
            double rest = available - actions - count;
            nameColumn.setPrefWidth(rest * 0.32);
            emailColumn.setPrefWidth(rest * 0.43);
            phoneColumn.setPrefWidth(rest * 0.25);
            countColumn.setPrefWidth(count);
            actionsColumn.setPrefWidth(actions);
        });
        peopleTable.setSortPolicy(table -> { page = 0; sort(); display(true); return true; });
        peopleTable.getSortOrder().add(nameColumn);
        peopleTable.setRowFactory(table -> {
            var row = new TableRow<AttendeeListing>();
            row.setOnMouseClicked(e -> {
                if (!row.isEmpty() && e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) open(row.getItem());
            });
            return row;
        });
        peopleTable.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            var item = peopleTable.getSelectionModel().getSelectedItem();
            if (item == null) return;
            if (e.getCode() == KeyCode.ENTER && e.getTarget() == peopleTable) {
                e.consume();
                open(item);
            } else if (e.getCode() == KeyCode.CONTEXT_MENU || e.isShiftDown() && e.getCode() == KeyCode.F10) {
                e.consume();
                menu(peopleTable, item);
            }
        });
    }

    private void textColumn(TableColumn<AttendeeListing, String> column, Function<AttendeeListing, String> read, String style) {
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
        var order = peopleTable.getComparator();
        Comparator<AttendeeListing> byId = Comparator.comparingLong(row -> row.attendee().id());
        rows.sort(order == null ? byId : order.thenComparing(byId));
    }

    private void display(boolean resetScroll) {
        int size = pageSize.getValue(), count = rows.size();
        int pages = Math.max(1, (count + size - 1) / size);
        page = Math.clamp(page, 0, pages - 1);
        int first = page * size, end = Math.min(count, first + size);
        peopleTable.getItems().setAll(rows.subList(first, end));
        if (resetScroll && count > 0) peopleTable.scrollTo(0);
        rangeLabel.setText("Showing " + (count == 0 ? 0 : first + 1) + "–" + end + " of " + count
                + (count == 1 ? " attendee" : " attendees"));
        pageNumber.setText("Page " + (page + 1) + " of " + pages);
        previous.setDisable(page == 0);
        next.setDisable(page >= pages - 1);
    }

    @FXML private void previousPage() { page--; display(true); }
    @FXML private void nextPage() { page++; display(true); }
    @FXML private void clearSearch() { search.clear(); search.requestFocus(); }
    @FXML private void reset() {
        resetting = true;
        search.clear();
        registrationFilter.getSelectionModel().selectFirst();
        resetting = false;
        changed(false);
    }

    private void changed(boolean delay) {
        if (resetting) return;
        page = 0;
        peopleTable.getSelectionModel().clearSelection();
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
        String term = search.getText().strip();
        int filter = registrationFilter.getSelectionModel().getSelectedIndex();
        clear.setDisable(term.isEmpty() && filter == 0);
        var selected = peopleTable.getSelectionModel().getSelectedItem();
        var flow = (VirtualFlow<?>) peopleTable.lookup(".virtual-flow");
        double position = flow == null ? 0 : flow.getPosition();
        state("Loading attendees…", "", false);
        resultCount.setText("");
        var task = new Task<List<AttendeeListing>>() {
            @Override protected List<AttendeeListing> call() throws Exception {
                session.ensureReady();
                return reports.attendeeListings(term).stream()
                        .filter(row -> filter == 0 || (filter == 1) == (row.registrations() > 0)).toList();
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (pending != task) return;
            rows.clear();
            rows.addAll(task.getValue());
            resultCount.setText(Integer.toString(rows.size()));
            sort();
            display(selected == null);
            peopleTable.getSelectionModel().clearSelection();
            if (rows.isEmpty()) {
                if (clear.isDisabled()) state("No attendees yet", "Add your first attendee to get started.", false);
                else state("No matching attendees", "Try another name, email or phone number, or clear the filters.", false);
                return;
            }
            state.setVisible(false);
            peopleTable.setVisible(true);
            show(footer, true);
            if (selected != null) {
                peopleTable.getItems().stream().filter(r -> r.attendee().id() == selected.attendee().id())
                        .findFirst().ifPresent(peopleTable.getSelectionModel()::select);
                if (flow != null) flow.setPosition(position);
            }
        });
        task.setOnFailed(e -> {
            if (pending == task) state("Could not load attendees", "Check your connection and try again.", true);
        });
        session.submit(task);
    }

    private void state(String title, String detail, boolean failed) {
        peopleTable.setVisible(false);
        show(footer, false);
        state.setVisible(true);
        message.setText(title);
        hint.setText(detail);
        show(spinner, detail.isEmpty());
        show(stateIcon, !detail.isEmpty());
        stateIcon.setName(failed ? "triangle-alert" : clear.isDisabled() ? "users" : "search");
        show(recover, failed || !detail.isEmpty() && !clear.isDisabled());
        recover.setText(failed ? "Retry" : "Clear filters");
        recover.setOnAction(e -> { if (failed) refresh(); else reset(); });
    }

    private void menu(Node anchor, AttendeeListing row) {
        if (row == null || overlay.isVisible()) return;
        peopleTable.getSelectionModel().select(row);
        var person = row.attendee();
        popup.attendeeMenu(anchor, () -> open(row), () -> main.openAttendeeForm(person.id()),
                row.registrations() > 0, () -> remove(person.id(), person.fullName(), row.registrations(), popup, session, main, false));
    }

    private void open(AttendeeListing row) {
        if (overlay.isVisible()) return;
        peopleTable.getSelectionModel().select(row);
        peopleTable.requestFocus();
        main.openPerson(row.attendee().id());
    }

    static void remove(long id, String name, long records, EventOverlay popup,
            AppSession session, MainController main, boolean profile) {
        if (records > 0) {
            popup.explain("Deletion unavailable", name + " has " + records
                    + (records == 1 ? " registration record." : " registration records.")
                    + " Attendees with registration history, including cancelled registrations, cannot be deleted.", () -> {});
            return;
        }
        popup.deleteAttendee(name, () -> {
            var task = new Task<Void>() {
                @Override protected Void call() {
                    new AttendeeService().delete(id);
                    return null;
                }
            };
            task.setOnSucceeded(e -> {
                popup.close();
                if (profile) main.back();
                main.changed("Attendee deleted");
            });
            task.setOnFailed(e -> {
                String reason = task.getException() instanceof BusinessException ex
                        ? ex.getCode() == BusinessException.Code.DELETE_RESTRICTED
                            ? "Registration history now exists. This attendee cannot be deleted." : ex.getMessage()
                        : "Could not delete this attendee. Try again.";
                popup.explain("Attendee unchanged", reason, main::refreshViews);
            });
            session.submit(task);
        });
    }

    private void cancelRead() {
        debounce.stop();
        if (pending != null) pending.cancel(false);
        pending = null;
    }

    void stop() {
        cancelRead();
    }
}
