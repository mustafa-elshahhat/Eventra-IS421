package com.eventra.controller;

import java.util.ArrayDeque;
import java.util.function.BiConsumer;
import com.eventra.service.ReportService.Availability;
import java.io.IOException;
import java.io.UncheckedIOException;

import com.eventra.util.AppSession;
import com.eventra.util.Resources;

import javafx.fxml.FXML;
import javafx.scene.Scene;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.KeyEvent;
import javafx.geometry.Pos;
import javafx.animation.PauseTransition;
import javafx.util.Duration;
import javafx.scene.control.Button;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.StackPane;

public final class MainController {
    @FXML private StackPane shell;
    @FXML private StackPane content;
    @FXML private javafx.scene.layout.BorderPane workspace;
    @FXML private Button dashboardButton, eventsButton, attendeesButton, registrationsButton, venuesButton, categoriesButton, reportsButton;
    private ReportsController reports;
    private CatalogController catalog;
    private RegistrationsController registrations;
    private AttendeesController attendees;
    private EventsController events;
    private AppSession session;
    private DashboardController dashboard;
    private Button active;
    @FXML private Button aboutButton;
    private Node previousView;

    @FXML private void showAbout() throws IOException {
        if (blocked() || previousView != null) return;
        Node about = Resources.view("About").load();
        previousView = content.getChildren().getFirst();
        active.getStyleClass().remove("active");
        aboutButton.getStyleClass().add("active");
        content.getChildren().setAll(about);
        about.lookup("#aboutScroll").requestFocus();
    }

    private void returnFromAbout() {
        content.getChildren().setAll(previousView);
        previousView = null;
        aboutButton.getStyleClass().remove("active");
        active.getStyleClass().add("active");
        active.requestFocus();
    }
    private record Step(String label, DetailPage page, Node previous, Node focus) {}
    private final ArrayDeque<Step> path = new ArrayDeque<>();
    private FormDrawer form;
    private Runnable returnToDraft;
    private Node formFocus;
    private final Label feedback = new Label();
    private final PauseTransition dismiss = new PauseTransition(Duration.seconds(4));

    public void start(AppSession session, Scene scene) {
        this.session = session;
        feedback.getStyleClass().add("notice");
        feedback.setGraphic(new Icon("check"));
        feedback.setMouseTransparent(true);
        feedback.setVisible(false);
        feedback.setManaged(false);
        feedback.setId("feedback");
        StackPane.setAlignment(feedback, Pos.TOP_CENTER);
        shell.getChildren().add(feedback);
        dismiss.setOnFinished(e -> {
            feedback.setVisible(false);
            feedback.setManaged(false);
        });
        for (Button button : java.util.List.of(dashboardButton, eventsButton, attendeesButton,
                registrationsButton, venuesButton, categoriesButton, reportsButton, aboutButton)) {
            button.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.ENTER) {
                    e.consume();
                    button.fire();
                }
            });
            button.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
                if (previousView == null || button == aboutButton) return;
                returnFromAbout();
                if (button == active) e.consume();
            });
        }
        scene.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE && previousView != null) {
                returnFromAbout();
                e.consume();
                return;
            }
            if (e.getCode() == KeyCode.ESCAPE && !path.isEmpty() && !blocked()) {
                back();
                e.consume();
            }
        });
        scene.widthProperty().addListener((obs, old, width) -> resize(scene));
        scene.heightProperty().addListener((obs, old, height) -> resize(scene));
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F5), () -> {
            if (previousView != null || blocked()) return;
            if (!path.isEmpty()) path.peek().page().refresh();
            else if (reports != null) reports.refresh();
            else if (catalog != null) catalog.refresh();
            else if (registrations != null) registrations.refresh();
            else if (attendees != null) attendees.refresh();
            else if (events != null) events.refresh();
            else showDashboard();
        });
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F, KeyCombination.CONTROL_DOWN), () -> {
            if (previousView != null || blocked() || !path.isEmpty()) return;
            if (reports != null) reports.focusSearch();
            if (catalog != null) catalog.focusSearch();
            if (registrations != null) registrations.focusSearch();
            if (events != null) events.focusSearch();
            if (attendees != null) attendees.focusSearch();
        });
        showDashboard();
        resize(scene);
    }

    @FXML
    private void showDashboard() {
        if (blocked()) return;
        returnToList();
        if (active != dashboardButton) {
            dashboard = showView("Dashboard", dashboardButton);
            dashboard.connect(this);
            dashboard.onViewEvents(() -> openEvents(true));
            dashboard.setStacked(shell.getScene().getWidth() < 1000);
        }
        dashboard.refresh(session);
    }

    @FXML
    private void showEvents() {
        openEvents(false);
    }

    private void openEvents(boolean upcomingOnly) {
        if (blocked()) return;
        if (!path.isEmpty()) {
            returnToList();
            if (active == eventsButton) return;
        }
        if (active == eventsButton) {
            events.refresh();
            return;
        }
        events = showView("Events", eventsButton);
        events.start(session, this);
        shell.getChildren().add(events.layer());
        if (upcomingOnly) events.setUpcoming();
        else events.refresh();
    }

    @FXML private void showAttendees() {
        if (blocked()) return;
        returnToList();
        if (attendees == null) {
            attendees = showView("Attendees", attendeesButton);
            shell.getChildren().add(attendees.layer());
            attendees.start(session, this);

        } else attendees.refresh();
    }

    @FXML void showRegistrations() {
        if (blocked()) return;
        returnToList();
        if (registrations == null) {
            registrations = showView("Registrations", registrationsButton);
            shell.getChildren().add(registrations.layer());
            registrations.start(session, this);
        } else registrations.refresh();
    }

    @FXML private void showReports() {
        if (blocked()) return;
        returnToList();
        if (reports != null) {
            reports.refresh();
            return;
        }
        reports = showView("Reports", reportsButton);
        shell.getChildren().add(reports.layer());
        reports.start(session, this);
    }

    @FXML private void showVenues() { showCatalog(venuesButton); }
    @FXML private void showCategories() { showCatalog(categoriesButton); }

    private void showCatalog(Button button) {
        if (blocked()) return;
        returnToList();
        if (active == button) {
            catalog.refresh();
            return;
        }
        catalog = showView("Catalog", button);
        shell.getChildren().add(catalog.layer());
        catalog.start(session, this, button == venuesButton);
    }

    Availability availability() { return catalog == null ? null : catalog.slot(); }

    void openCatalog(boolean venue, long id) {
        push("CatalogDetails", venue ? "venue" : "category", id);
    }

    private boolean blocked() {
        return form != null || !path.isEmpty() && path.peek().page().layer().isVisible()
                || reports != null && reports.layer().isVisible()
                || catalog != null && catalog.layer().isVisible()
                || attendees != null && attendees.layer().isVisible()
                || registrations != null && registrations.layer().isVisible()
                || events != null && events.layer().isVisible();
    }

    void openDetails(long id) { push("EventDetails", "event", id); }
    void openPerson(long id) { push("AttendeeDetails", "attendee", id); }
    void openRegistration(long id) { push("RegistrationDetails", "registration", id); }

    private void push(String name, String label, long id) {
        if (blocked()) return;
        try {
            var loader = Resources.view(name);
            var view = loader.<javafx.scene.Parent>load();
            DetailPage page = loader.getController();
            if (page instanceof CatalogDetailsController details) details.configure(label.equals("venue"));
            String origin = path.isEmpty() ? active.getText() : path.peek().label();
            path.push(new Step(label, page, content.getChildren().getFirst(), shell.getScene().getFocusOwner()));
            content.getChildren().setAll(view);
            shell.getChildren().add(page.layer());
            page.start(session, this, id, origin);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void returnToList() {
        while (!path.isEmpty()) back();
    }

    void back() {
        if (blocked() || path.isEmpty()) return;
        var step = path.pop();
        step.page().stop();
        shell.getChildren().remove(step.page().layer());
        content.getChildren().setAll(step.previous());
        if (step.focus() != null) step.focus().requestFocus();
    }

    void openForm(Long id) {
        eventDrawer(id, null, null, null);
    }

    void createFor(boolean venue, long recordId, Availability slot) {
        eventDrawer(null, venue ? recordId : null, venue ? null : recordId, slot);
    }

    private void eventDrawer(Long id, Long venueId, Long categoryId, Availability slot) {
        openDrawer("EventForm", id, "Event created", (controller, layer) -> {
            var event = (EventFormController) controller;
            event.configure(venueId, categoryId, slot, venue -> addDuringEvent(layer, event, venue));
        });
    }

    void catalogForm(boolean venue, Long id) {
        openDrawer("CatalogForm", id, venue ? "Venue added" : "Category added",
                (controller, layer) -> ((CatalogFormController) controller).configure(venue));
    }

    void openAttendeeForm(Long id) {
        openDrawer("AttendeeForm", id, "Attendee added");
    }

    void newRegistration(Long eventId, Long attendeeId) {
        openDrawer("RegistrationForm", eventId, "Registration confirmed", (controller, layer) -> {
            var booking = (RegistrationFormController) controller;
            booking.connect(this, attendeeId, () -> addDuringRegistration(layer, booking));
        });
    }

    private void openDrawer(String name, Long id, String created) {
        openDrawer(name, id, created, null);
    }

    private void openDrawer(String name, Long id, String created, BiConsumer<FormDrawer, StackPane> configure) {
        if (blocked()) return;
        try {
            var loader = Resources.view(name);
            var layer = loader.<StackPane>load();
            formFocus = shell.getScene().getFocusOwner();
            form = loader.getController();
            if (configure != null) configure.accept(form, layer);
            workspace.setDisable(true);
            shell.getChildren().add(layer);
            form.start(session, id, saved -> {
                shell.getChildren().remove(layer);
                workspace.setDisable(false);
                form = null;
                if (formFocus != null) formFocus.requestFocus();
                formFocus = null;
                if (saved) changed(id == null ? created : "Changes saved");
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void addDuringRegistration(StackPane layer, RegistrationFormController booking) {
        replaceDrawer(layer, "AttendeeForm", child -> () ->
                booking.resume(((AttendeeFormController) child).savedId()));
    }

    private void addDuringEvent(StackPane layer, EventFormController event, boolean venue) {
        replaceDrawer(layer, "CatalogForm", child -> {
            var record = (CatalogFormController) child;
            record.configure(venue);
            return () -> event.resume(venue, record.savedId());
        });
    }

    // Keep the draft in memory while exactly one child drawer is attached to the scene.
    private void replaceDrawer(StackPane parent, String name, java.util.function.Function<FormDrawer, Runnable> setup) {
        try {
            var loader = Resources.view(name);
            var child = loader.<StackPane>load();
            var draft = form;
            form = loader.getController();
            Runnable resume = setup.apply(form);
            shell.getChildren().remove(parent);
            shell.getChildren().add(child);
            returnToDraft = () -> {
                returnToDraft = null;
                shell.getChildren().remove(child);
                shell.getChildren().add(parent);
                form = draft;
                resume.run();
            };
            form.start(session, null, saved -> {
                if (saved) refreshViews();
                returnToDraft.run();
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean canClose() {
        if (form == null) return true;
        form.requestClose(() -> {
            if (returnToDraft != null) {
                returnToDraft.run();
                form.requestClose(() -> shell.getScene().getWindow().hide());
            } else shell.getScene().getWindow().hide();
        });
        return false;
    }

    void refreshViews() {
        if (reports != null) reports.refresh();
        else if (catalog != null) catalog.refresh();
        else if (registrations != null) registrations.refresh();
        else if (attendees != null) attendees.refresh();
        else if (events != null) events.refresh();
        else dashboard.refresh(session);
        for (var step : path) step.page().refresh();
    }

    void changed(String message) {
        refreshViews();
        feedback.setText(message);
        feedback.setManaged(true);
        feedback.setVisible(true);
        dismiss.playFromStart();
    }

    private <T> T showView(String name, Button button) {
        try {
            var loader = Resources.view(name);
            var view = loader.<javafx.scene.Parent>load();
            if (active != null) {
                active.getStyleClass().remove("active");
                stop();
            }
            content.getChildren().setAll(view);
            active = button;
            active.getStyleClass().add("active");
            return loader.getController();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void resize(Scene scene) {
        double width = scene.getWidth();
        double density = Math.max(0.92, Math.min(1.12, Math.min(width / 1350, scene.getHeight() / 729)));
        shell.setStyle("-fx-font-size: " + Math.round(140 * density) / 10.0 + "px;");
        shell.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("wide"), width >= 1600 && scene.getHeight() >= 900);
        shell.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("compact"), width < 1160);
        shell.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("short"), scene.getHeight() < 650);
        shell.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("low"), scene.getHeight() < 500);
        if (dashboard != null) {
            dashboard.setStacked(width < 1000);
        }
    }

    public void stop() {
        dismiss.stop();
        feedback.setVisible(false);
        feedback.setManaged(false);
        while (!path.isEmpty()) {
            var page = path.pop().page();
            page.stop();
            shell.getChildren().remove(page.layer());
        }
        if (reports != null) {
            shell.getChildren().remove(reports.layer());
            reports.stop();
            reports = null;
        }
        if (catalog != null) {
            shell.getChildren().remove(catalog.layer());
            catalog.stop();
            catalog = null;
        }
        if (registrations != null) {
            shell.getChildren().remove(registrations.layer());
            registrations.stop();
            registrations = null;
        }
        if (attendees != null) {
            shell.getChildren().remove(attendees.layer());
            attendees.stop();
            attendees = null;
        }
        if (dashboard != null) {
            dashboard.cancel();
            dashboard = null;
        }
        if (events != null) {
            shell.getChildren().remove(events.layer());
            events.stop();
            events = null;
        }
    }
}
