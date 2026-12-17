package com.eventra.controller;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.*;

import com.eventra.report.ReportFilters.Dates;
import com.eventra.util.AppSession;
import com.eventra.util.Resources;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.util.Duration;

/** Each tab keeps its own controls, sort order, page and selection. */
final class ReportView<T> {
    record Choice(Long id, String label, String detail) {}
    record Filter(String search, Choice first, Choice second, int status, Dates dates) {}
    record Metric(String label, String value) {}
    record Result<T>(List<T> rows, List<Metric> metrics, long maximum, List<Choice> first, List<Choice> second) {}

    @FXML private VBox reportPane, state;
    @FXML private HBox searchBox, summary, footer;
    @FXML private FlowPane toolbar, chips;
    @FXML private TextField reportSearch;
    @FXML private ComboBox<String> reportStatus;
    @FXML private ComboBox<Integer> pageSize;
    @FXML private Button firstFilter, secondFilter, reportDates, clearFilters, clearSearch, recover, previous, next;
    @FXML private Label definition, message, hint, rangeLabel, pageNumber;
    @FXML private Icon stateIcon;
    @FXML private ProgressIndicator spinner;
    @FXML private TableView<T> reportTable;
    private final PauseTransition debounce = new PauseTransition(Duration.millis(250));
    private final List<T> rows = new ArrayList<>();
    private final AppSession session;
    private final EventOverlay popup;
    private final ToLongFunction<T> identity;
    private final LongConsumer details;
    private final Function<Filter, Result<T>> query;
    private final String noun;
    private final boolean registrations;
    private Choice first, second;
    private Dates dates = Dates.ALL;
    private Task<Result<T>> pending;
    private int page;
    private boolean resetting;
    private Long selectedId;
    private double scroll;
    private long maximum;
    private List<Choice> options = List.of(), alternatives = List.of();

    ReportView(AppSession session, EventOverlay popup, String noun, String prompt, String note,
            ToLongFunction<T> identity, LongConsumer details, Function<Filter, Result<T>> query) {
        this.session = session;
        this.popup = popup;
        this.noun = noun;
        this.identity = identity;
        this.details = details;
        this.query = query;
        registrations = noun.equals("registrations");
        try {
            var loader = Resources.view("ReportView");
            loader.setController(this);
            loader.load();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        definition.setText(note);
        reportPane.sceneProperty().addListener((obs, previous, scene) -> {
            if (scene != null) restoreScroll();
        });
        reportTable.setAccessibleText("Report results for " + noun);
        reportDates.setText(registrations ? "Registered on" : "Event dates");
        reportDates.setTooltip(new Tooltip(registrations ? "Registration dates in Cairo" : "Event start dates in Cairo"));
        reportDates.setOnAction(e -> popup.dates(dates, value -> { dates = value; changed(false); }, registrations));
        reportSearch.setAccessibleText(prompt);
        reportSearch.setTooltip(new Tooltip(prompt));
        reportSearch.setPromptText(prompt);
        reportSearch.focusedProperty().addListener((o, old, value) ->
                searchBox.pseudoClassStateChanged(PseudoClass.getPseudoClass("focused"), value));
        clearSearch.visibleProperty().bind(reportSearch.textProperty().isNotEmpty());
        clearSearch.setOnAction(e -> { reportSearch.clear(); reportSearch.requestFocus(); });
        reportSearch.textProperty().addListener(obs -> changed(true));
        reportSearch.setOnAction(e -> refresh());
        debounce.setOnFinished(e -> refresh());
        toolbar.widthProperty().addListener((o, old, w) -> {
            double space = w.doubleValue() - 14;
            for (Node node : toolbar.getChildren()) {
                if (node != searchBox && node.isManaged()) space -= Math.ceil(node.prefWidth(-1)) + Math.ceil(toolbar.getHgap());
            }
            // When the toolbar wraps, keep dates and Clear filters together.
            if (space < 128) space += reportDates.prefWidth(-1) + clearFilters.prefWidth(-1) + 2 * toolbar.getHgap();
            searchBox.setPrefWidth(Math.clamp(space, 128, 410));
            reportSearch.setPromptText(space < 260 ? "Search…" : prompt);
        });
        pageSize.getItems().setAll(10, 15, 25, 50);
        pageSize.setValue(15);
        pageSize.valueProperty().addListener(obs -> { page = 0; display(true); });
        reportTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        reportTable.setRowFactory(table -> {
            var row = new TableRow<T>();
            row.setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && !row.isEmpty()) open(row.getItem());
            });
            return row;
        });
        reportTable.setAccessibleHelp("Enter or double-click opens details. F2 shows full text with field labels.");
        reportTable.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.F2) {
                e.consume();
                showFullText(reportTable.getSelectionModel().getSelectedItem());
            }
            if (e.getCode() == KeyCode.ENTER) {
                e.consume();
                open(reportTable.getSelectionModel().getSelectedItem());
            }
        });
    }

    private void showFullText(T row) {
        if (row == null || popup.isOpen()) return;
        String value = switch (row) {
            case com.eventra.report.ReportData.Occupancy e -> "Event\n" + e.title()
                    + "\n\nVenue\n" + e.venueName() + "\n\nCategory\n" + e.categoryName();
            case com.eventra.service.ReportService.RegistrationRow r -> "Attendee\n" + r.booking().attendeeName()
                    + "\n\nEmail\n" + r.booking().email() + "\n\nEvent\n" + r.booking().eventTitle();
            case com.eventra.report.ReportData.VenueUsage v -> "Venue\n" + v.name() + "\n\nCity\n" + v.city();
            case com.eventra.report.ReportData.CategoryAnalysis c -> "Category\n" + c.name();
            default -> throw new IllegalArgumentException("Unknown report row");
        };
        var text = new TextArea(value);
        text.setId("fullRowText");
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefRowCount(Math.min(10, (int) value.lines().count() + 2));
        text.setPrefColumnCount(36);
        text.setAccessibleText(value);
        var close = new Button("Close");
        close.getStyleClass().add("secondary-button");
        close.setOnAction(e -> popup.close());
        var title = new Label("Full text");
        title.getStyleClass().add("heading");
        reportTable.requestFocus();
        popup.show(new VBox(14, title, text, close), false);
        text.requestFocus();
    }

    void filters(String a, String b, String... states) {
        setup(firstFilter, a, true);
        setup(secondFilter, b, false);
        show(reportStatus, states.length > 0);
        reportStatus.getItems().setAll(states);
        reportStatus.getSelectionModel().selectFirst();
        reportStatus.valueProperty().addListener(obs -> changed(false));
    }

    private void setup(Button button, String label, boolean primary) {
        show(button, label != null);
        if (label == null) return;
        button.setText(label);
        button.setUserData(label);
        button.setOnAction(e -> {
            var picker = new SearchPicker<Choice>("option", "Search " + label.substring(4),
                    Choice::label, Choice::detail, c -> c.label() + " " + c.detail(), value -> {
                        if (primary) first = value;
                        else second = value;
                        popup.close();
                        changed(false);
                    });
            picker.setItems(primary ? options : alternatives);
            var heading = new Label(label);
            heading.getStyleClass().add("heading");
            var all = new Button("Clear selection");
            all.getStyleClass().add("link");
            all.setOnAction(action -> {
                if (primary) first = null;
                else second = null;
                popup.close();
                changed(false);
            });
            var close = new Button("Close");
            close.getStyleClass().add("secondary-button");
            close.setOnAction(action -> popup.close());
            var space = new Region();
            HBox.setHgrow(space, Priority.ALWAYS);
            var actions = new HBox(all, space, close);
            actions.setAlignment(Pos.CENTER_LEFT);
            var card = new VBox(heading, picker, actions);
            card.getStyleClass().add("filter-dialog");
            popup.show(card, false);
            picker.filter();
            picker.search.requestFocus();
        });
    }

    VBox node() { return reportPane; }
    void focusSearch() { reportSearch.requestFocus(); reportSearch.selectAll(); }
    long maximum() { return maximum; }
    boolean narrow() { return reportTable.getWidth() < 940; }

    TableColumn<T, T> column(String title, Comparator<T> order, Function<T, Node> cell) {
        var column = new TableColumn<T, T>(title);
        column.setReorderable(false);
        column.setCellValueFactory(value -> new ReadOnlyObjectWrapper<>(value.getValue()));
        column.setComparator(order);
        column.setCellFactory(c -> EventCells.cell(cell));
        reportTable.getColumns().add(column);
        return column;
    }

    void layout(int sorted, boolean descending, Function<Double, double[]> widths) {
        reportTable.widthProperty().addListener((o, old, width) -> {
            if (width.doubleValue() <= 0) return;
            double[] sizes = widths.apply(width.doubleValue() - 14);
            for (int i = 0; i < sizes.length; i++) {
                var column = reportTable.getColumns().get(i);
                column.setVisible(sizes[i] > 0);
                if (sizes[i] > 0) column.setPrefWidth(sizes[i]);
            }
            if ((old.doubleValue() < 940) != narrow()) reportTable.refresh();
        });
        reportTable.setSortPolicy(table -> { page = 0; sort(); display(true); return true; });
        var initial = reportTable.getColumns().get(sorted);
        if (descending) initial.setSortType(TableColumn.SortType.DESCENDING);
        reportTable.getSortOrder().add(initial);
    }

    private void open(T row) {
        if (row == null || popup.isOpen()) return;
        reportTable.getSelectionModel().select(row);
        reportTable.requestFocus();
        remember();
        details.accept(identity.applyAsLong(row));
    }

    private void sort() {
        Comparator<T> order = reportTable.getComparator();
        var byId = Comparator.comparingLong(identity);
        rows.sort(order == null ? byId : order.thenComparing(byId));
    }

    private void display(boolean reset) {
        int size = pageSize.getValue(), count = rows.size();
        int pages = Math.max(1, (count + size - 1) / size);
        page = Math.clamp(page, 0, pages - 1);
        int start = size * page, end = Math.min(start + size, count);
        if (reset) { selectedId = null; scroll = 0; }
        reportTable.getItems().setAll(rows.subList(start, end));
        reportTable.getSelectionModel().clearSelection();
        if (selectedId != null) reportTable.getItems().stream().filter(t -> identity.applyAsLong(t) == selectedId)
                .findFirst().ifPresent(reportTable.getSelectionModel()::select);
        if (reset && count > 0) reportTable.scrollTo(0);
        rangeLabel.setText("Showing " + (count == 0 ? 0 : start + 1) + "–" + end + " of " + count);
        pageNumber.setText("Page " + (page + 1) + " of " + pages);
        previous.setDisable(page == 0);
        next.setDisable(page == pages - 1);
    }

    @FXML private void previousPage() { page--; display(true); }
    @FXML private void nextPage() { page++; display(true); }

    @FXML private void reset() {
        resetting = true;
        reportSearch.clear();
        first = second = null;
        dates = Dates.ALL;
        reportStatus.getSelectionModel().selectFirst();
        resetting = false;
        changed(false);
    }

    private void changed(boolean delay) {
        if (resetting) return;
        stop();
        page = 0;
        selectedId = null;
        scroll = 0;
        reportTable.getSelectionModel().clearSelection();
        state("Loading report…", "", false);
        if (delay) debounce.playFromStart();
        else refresh();
    }

    private void chip(String label, Runnable clear) {
        var chip = new Button(label, new Icon("close"));
        chip.getStyleClass().add("chip");
        chip.setContentDisplay(ContentDisplay.RIGHT);
        chip.setTooltip(new Tooltip("Remove filter: " + label));
        chip.setAccessibleText("Remove filter " + label);
        chip.setOnAction(e -> { clear.run(); changed(false); });
        chips.getChildren().add(chip);
    }

    private static void mark(Button button, boolean applied) {
        if (!button.isManaged()) return;
        String label = (String) button.getUserData();
        button.setText(applied ? Character.toUpperCase(label.charAt(4)) + label.substring(5) : label);
        button.pseudoClassStateChanged(PseudoClass.getPseudoClass("applied"), applied);
    }

    private void indicators() {
        chips.getChildren().clear();
        if (first != null) chip(first.label() + (registrations ? " · " + first.detail() : ""), () -> first = null);
        if (second != null) chip(second.label(), () -> second = null);
        mark(firstFilter, first != null);
        mark(secondFilter, second != null);
        reportDates.pseudoClassStateChanged(PseudoClass.getPseudoClass("applied"), !dates.equals(Dates.ALL));
        if (!dates.equals(Dates.ALL)) {
            var format = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
            String span = dates.from() == null ? "through " + format.format(dates.through())
                    : dates.through() == null ? "from " + format.format(dates.from())
                    : format.format(dates.from()) + " – " + format.format(dates.through());
            chip((registrations ? "Registered " : "Starts ") + span, () -> dates = Dates.ALL);
        }
        show(chips, !chips.getChildren().isEmpty());
        clearFilters.setDisable(!chips.isVisible() && reportSearch.getText().isBlank()
                && reportStatus.getSelectionModel().getSelectedIndex() <= 0);
    }

    private void metrics(List<Metric> values) {
        summary.getChildren().clear();
        for (int i = 0; i < values.size(); i++) {
            Metric metric = values.get(i);
            var name = new Label(metric.label());
            name.getStyleClass().add("metric-name");
            name.setWrapText(true);
            var value = new Label(metric.value());
            value.setId("stat" + i);
            value.getStyleClass().add("value");
            value.setTooltip(new Tooltip(metric.label() + " · " + metric.value()));
            var box = new VBox(name, value);
            box.getStyleClass().add("kpi");
            if (i > 0) box.getStyleClass().add("divided");
            box.setPrefWidth(1);
            box.setMinWidth(0);
            HBox.setHgrow(box, Priority.ALWAYS);
            summary.getChildren().add(box);
        }
    }

    private static void show(Node node, boolean visible) {
        node.setManaged(visible);
        node.setVisible(visible);
    }

    private void state(String title, String detail, boolean error) {
        reportTable.setVisible(false);
        show(summary, false);
        show(definition, false);
        show(footer, false);
        state.setVisible(true);
        message.setText(title);
        hint.setText(detail);
        show(spinner, detail.isEmpty());
        show(stateIcon, !detail.isEmpty());
        stateIcon.setName(error ? "triangle-alert" : clearFilters.isDisabled() ? "chart-no-axes-column" : "search");
        show(recover, error || !detail.isEmpty() && !clearFilters.isDisabled());
        recover.setText(error ? "Retry" : "Clear filters");
        recover.setOnAction(e -> { if (error) refresh(); else reset(); });
    }

    void remember() {
        if (!reportTable.isVisible() || reportTable.getScene() == null) return;
        var selected = reportTable.getSelectionModel().getSelectedItem();
        selectedId = selected == null ? null : identity.applyAsLong(selected);
        if (reportTable.lookup(".virtual-flow") instanceof VirtualFlow<?> flow) scroll = flow.getPosition();
    }

    void restoreScroll() {
        Platform.runLater(() -> {
            if (reportTable.getScene() != null && reportTable.lookup(".virtual-flow") instanceof VirtualFlow<?> flow)
                flow.setPosition(scroll);
        });
    }

    void refresh() {
        remember();
        load();
    }

    void load() {
        stop();
        indicators();
        var filter = new Filter(reportSearch.getText().strip(), first, second,
                Math.max(0, reportStatus.getSelectionModel().getSelectedIndex()), dates);
        state("Loading report…", "", false);
        var task = new Task<Result<T>>() {
            @Override protected Result<T> call() throws Exception {
                session.ensureReady();
                return query.apply(filter);
            }
        };
        pending = task;
        task.setOnSucceeded(e -> {
            if (pending != task) return;
            var result = task.getValue();
            options = result.first();
            alternatives = result.second();
            first = updated(first, options);
            second = updated(second, alternatives);
            indicators();
            maximum = result.maximum();
            rows.clear();
            rows.addAll(result.rows());
            sort();
            display(false);
            if (rows.isEmpty()) {
                if (clearFilters.isDisabled()) state("No " + noun + " yet", "This report will update when records are added.", false);
                else state("No matching " + noun, "Try another search or clear the filters.", false);
                return;
            }
            metrics(result.metrics());
            show(summary, true);
            show(definition, true);
            show(footer, true);
            state.setVisible(false);
            reportTable.setVisible(true);
            restoreScroll();
        });
        task.setOnFailed(e -> {
            if (task == pending) state("Could not load the report", "Check the connection and try again.", true);
        });
        session.submit(task);
    }

    private static Choice updated(Choice selected, List<Choice> choices) {
        if (selected == null || selected.id() == null) return selected;
        return choices.stream().filter(c -> selected.id().equals(c.id())).findFirst().orElse(selected);
    }

    void stop() {
        debounce.stop();
        if (pending != null) pending.cancel(false);
        pending = null;
    }
}
