package com.eventra.util;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.eventra.controller.Icon;
import com.eventra.controller.MainController;
import com.eventra.report.ReportData.EventListing;
import com.eventra.service.AttendeeService;
import com.eventra.service.RegistrationService;
import com.eventra.service.CategoryService;
import com.eventra.service.EventService;
import com.eventra.service.VenueService;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;

class DashboardUiTest {
    @BeforeAll
    static void startToolkit() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        Platform.startup(started::countDown);
        assertTrue(started.await(20, TimeUnit.SECONDS));
    }

    @AfterAll
    static void exitToolkit() {
        Platform.exit();
    }

    private static <T> T fx(Callable<T> operation) throws Exception {
        var future = new FutureTask<>(operation);
        Platform.runLater(future);
        return future.get(15, TimeUnit.SECONDS);
    }

    private static void await(BooleanSupplier ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        while (!fx(ready::getAsBoolean)) {
            if (System.nanoTime() >= deadline) {
                fail("Timed out waiting for dashboard update");
            }
            Thread.sleep(40);
        }
    }

    @Test
    void emptySceneLoadsAssetsAndRefreshesAfterCommit() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            Scene scene = fx(() -> {
                var loader = Resources.view("Main");
                var result = new Scene(loader.load(), 1350, 729);
                Resources.style(result);
                MainController main = loader.getController();
                main.start(session, result);
                result.getRoot().applyCss();
                result.getRoot().layout();
                assertTrue(result.lookup("#state").isVisible());
                assertFalse(result.lookup("#scroll").isVisible());
                assertEquals("Inter Bold", ((Label) result.lookup(".page-title")).getFont().getName());
                assertEquals("Inter SemiBold", ((Button) result.lookup("#dashboardButton")).getFont().getName());
                assertEquals(32, Icon.windowIcon(32).getWidth());
                assertTrue(result.getRoot().lookupAll(".icon").size() >= 12);
                assertFalse(result.lookup("#createEvent").isDisabled());
                assertTrue(result.getStylesheets().getFirst().endsWith("meridian.css"));
                return result;
            });
            await(() -> scene.lookup("#scroll").isVisible());
            fx(() -> {
                assertEquals("0", ((Label) scene.lookup("#total")).getText());
                assertEquals(3, scene.getRoot().lookupAll(".empty").size());
                assertFalse(scene.lookup("#warning").isVisible());
                return null;
            });
            var write = new FutureTask<>(() -> {
                assertFalse(Platform.isFxApplicationThread());
                long venue = new VenueService().create("Assembly Hall", "University", "Cairo", 100).id();
                long category = new CategoryService().create("Technology", null).id();
                var start = java.time.LocalDate.now(ZoneId.of("Africa/Cairo")).plusDays(1).atTime(12, 0);
                return new EventService().create(new EventService.Input("Student forum", null, start,
                        start.plusHours(1), 40, venue, category));
            });
            session.submit(write);
            write.get(15, TimeUnit.SECONDS);
            fx(() -> {
                ((Button) scene.lookup("#dashboardButton")).fire();
                scene.getAccelerators().get(new KeyCodeCombination(KeyCode.F5)).run();
                assertTrue(scene.lookup("#state").isVisible());
                return null;
            });
            await(() -> scene.lookup("#scroll").isVisible());
            fx(() -> {
                assertEquals("1", ((Label) scene.lookup("#total")).getText());
                assertEquals("Student forum", ((Label) scene.lookup(".event-title")).getText());
                assertEquals(1, scene.getRoot().lookupAll(".category-row").size());
                assertEquals(1, scene.getRoot().lookupAll(".empty").size());
                return null;
            });
        } finally {
            assertTrue(session.awaitShutdown());
        }
        assertThrows(IllegalStateException.class, () -> Database.withEntityManager(em -> null));
    }

    @Test
    void retryRecoversAfterConnectionIsRestored() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            Scene scene = fx(() -> {
                var loader = Resources.view("Main");
                var result = new Scene(loader.load(), 900, 600);
                Resources.style(result);
                MainController main = loader.getController();
                main.start(session, result);
                result.getRoot().applyCss();
                result.getRoot().layout();
                return result;
            });
            await(() -> scene.lookup("#scroll").isVisible());
            Database.shutdown();
            fx(() -> {
                ((Button) scene.lookup("#dashboardButton")).fire();
                return null;
            });
            await(() -> scene.lookup("#retry").isVisible());
            Database.initialize(session.previewDirectory().resolve("preview.odb"));
            fx(() -> {
                assertFalse(scene.lookup("#scroll").isVisible());
                ((Button) scene.lookup("#retry")).fire();
                return null;
            });
            await(() -> scene.lookup("#scroll").isVisible());
            assertFalse(fx(() -> scene.lookup("#state").isVisible()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void demoUsesSeparateDatabaseAndDeletesOnlyItsOwnFiles() throws Exception {
        var session = new AppSession(AppSession.Mode.DEMO);
        java.nio.file.Path directory;
        try (session) {
            var first = new FutureTask<>(session::dashboard);
            session.submit(first);
            var result = first.get(90, TimeUnit.SECONDS);
            directory = session.previewDirectory();
            assertTrue(Files.exists(directory.resolve("preview.odb")));
            assertNotEquals(Database.FILE.toAbsolutePath().getParent(), directory.toAbsolutePath());
            assertEquals(24, result.totalEvents());
            assertEquals(8, result.upcomingCount());
            assertEquals(186, result.attendees());
            assertEquals(304, result.confirmed());
            assertEquals(420, result.capacity());
            assertEquals(116, result.availableSeats());
            assertEquals(3, result.nearlyFull());
            assertEquals("AI & Data Summit", result.upcomingEvents().getFirst().title());
            assertEquals("Omar Hassan", result.recentRegistrations().getFirst().attendeeName());
            var second = new FutureTask<>(session::dashboard);
            session.submit(second);
            assertEquals(result.upcomingEvents(), second.get(10, TimeUnit.SECONDS).upcomingEvents());
        } finally {
            assertTrue(session.awaitShutdown());
        }
        assertFalse(Files.exists(directory));
    }

    private static Scene shell(AppSession session) throws Exception {
        Scene scene = fx(() -> {
            var loader = Resources.view("Main");
            var view = new Scene(loader.load(), 1350, 729);
            Resources.style(view);
            MainController main = loader.getController();
            main.start(session, view);
            view.getRoot().applyCss();
            view.getRoot().layout();
            return view;
        });
        await(() -> scene.lookup("#scroll").isVisible());
        return scene;
    }

    private static void click(Scene scene, String id) throws Exception {
        fx(() -> {
            ((Button) scene.lookup("#" + id)).fire();
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            return null;
        });
    }

    private static String text(Scene scene, String id) {
        return ((Label) scene.lookup("#" + id)).getText();
    }

    @SuppressWarnings("unchecked")
    private static TableView<EventListing> table(Scene scene) {
        return (TableView<EventListing>) scene.lookup("#table");
    }

    private static void loaded(Scene scene, int count) throws Exception {
        await(() -> text(scene, "resultCount").equals(String.valueOf(count))
                && (count == 0 || table(scene).isVisible()));
    }

    private static void search(Scene scene, String title) throws Exception {
        fx(() -> {
            ((TextField) scene.lookup("#search")).setText(title);
            return null;
        });
    }

    private static void select(Scene scene, String id, int index) throws Exception {
        fx(() -> {
            ((ComboBox<?>) scene.lookup("#" + id)).getSelectionModel().select(index);
            return null;
        });
    }

    private static void firstMenu(Scene scene) throws Exception {
        fx(() -> {
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            var row = table(scene).lookupAll(".table-row-cell").stream()
                    .filter(n -> ((javafx.scene.control.TableRow<?>) n).getIndex() == 0).findFirst().orElseThrow();
            ((Button) row.lookup(".action-button")).fire();
            assertTrue(scene.lookup("#overlay").isVisible());
            return null;
        });
    }

    private static void seedEvents(AppSession session) throws Exception {
        var work = new FutureTask<>(() -> {
            session.ensureReady();
            long a = new VenueService().create("Hall A", "Campus", "Cairo", 90).id();
            long b = new VenueService().create("Hall B", "Campus", "Giza", 90).id();
            long tech = new CategoryService().create("Tech", null).id();
            long art = new CategoryService().create("Art", null).id();
            long person = new AttendeeService().create("Nour Ali", "nour@example.org", null).id();
            var today = java.time.LocalDate.now(ZoneId.of("Africa/Cairo"));
            var events = new EventService();
            for (int i = 1; i <= 21; i++) {
                var time = today.plusDays(i).atTime(12, 0);
                long id = events.create(new EventService.Input("Session %02d".formatted(i), null,
                        time, time.plusHours(1), 30 + i, i % 3 == 0 ? a : b, i % 2 == 0 ? tech : art)).id();
                if (i == 21) new RegistrationService().register(id, person);
                if (i == 1) events.cancel(id);
            }
            return true;
        });
        session.submit(work);
        work.get(25, TimeUnit.SECONDS);
    }

    @Test
    void eventsEmptyStateAndInvalidDates() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var scene = shell(session);
            assertEquals("No upcoming seats to track", fx(() -> text(scene, "booked")));
            click(scene, "eventsButton");
            loaded(scene, 0);
            assertEquals("No events yet", fx(() -> text(scene, "message")));
            click(scene, "dateRange");
            fx(() -> {
                ((DatePicker) scene.lookup("#fromDate")).setValue(java.time.LocalDate.of(2035, 3, 2));
                ((DatePicker) scene.lookup("#throughDate")).setValue(java.time.LocalDate.of(2035, 3, 1));
                return null;
            });
            click(scene, "applyDates");
            assertFalse(fx(() -> text(scene, "dateError").isBlank()));
            click(scene, "dismissDates");
            search(scene, "missing");
            await(() -> "No matching events".equals(text(scene, "message")));
            click(scene, "recover");
            await(() -> "No events yet".equals(text(scene, "message")));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void navigationSearchCombinedFiltersResetAndPagination() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "viewEvents");
            loaded(scene, 20);
            assertEquals(1, fx(() -> scene.getRoot().lookupAll(".chip").size()));
            select(scene, "category", 2);
            select(scene, "venue", 1);
            loaded(scene, 3);
            assertEquals(List.of("Session 06", "Session 12", "Session 18"), fx(() -> table(scene).getItems()
                    .stream().map(r -> r.event().title()).toList()));
            search(scene, "No match");
            search(scene, "sESsION 1");
            loaded(scene, 2);
            assertEquals("Cairo", fx(() -> table(scene).getItems().getFirst().city()));
            click(scene, "clearSearch");
            loaded(scene, 3);
            click(scene, "clear");
            loaded(scene, 21);
            assertEquals(15, fx(() -> table(scene).getItems().size()));
            click(scene, "next");
            assertEquals(6, fx(() -> table(scene).getItems().size()));
            fx(() -> {
                var table = table(scene);
                table.getSortOrder().setAll(List.of(table.getColumns().getFirst()));
                assertEquals("Session 01", table.getItems().getFirst().event().title());
                return null;
            });
            select(scene, "pageSize", 0);
            assertEquals(10, fx(() -> table(scene).getItems().size()));
            click(scene, "next");
            assertEquals("Session 11", fx(() -> table(scene).getItems().getFirst().event().title()));
            select(scene, "status", 4);
            loaded(scene, 1);
            assertEquals("Page 1 of 1", fx(() -> text(scene, "pageNumber")));
            assertEquals("Cancelled", fx(() -> table(scene).getItems().getFirst().event().displayStatus()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void confirmationGuardsAndMutationsRefreshTheDashboard() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "eventsButton");
            loaded(scene, 21);
            firstMenu(scene);
            assertNull(fx(() -> scene.lookup("#deleteEvent")));
            click(scene, "cancelEvent");
            assertTrue(fx(() -> ((Label) scene.lookup(".modal-text")).getText().contains("1 confirmed registration")));
            click(scene, "keep");
            assertFalse(fx(() -> scene.lookup("#overlay").isVisible()));
            firstMenu(scene);
            click(scene, "cancelEvent");
            click(scene, "confirm");
            await(() -> table(scene).isVisible()
                    && "Cancelled".equals(table(scene).getItems().getFirst().event().displayStatus()));
            firstMenu(scene);
            assertNull(fx(() -> scene.lookup("#deleteEvent")));
            assertNull(fx(() -> scene.lookup("#cancelEvent")));
            fx(() -> {
                scene.lookup("#summary").fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE,
                        false, false, false, false));
                return null;
            });
            select(scene, "status", 1);
            loaded(scene, 19);
            firstMenu(scene);
            click(scene, "deleteEvent");
            assertEquals("Delete event permanently?", fx(() -> ((Label) scene.lookup(".modal .heading")).getText()));
            click(scene, "confirm");
            loaded(scene, 18);
            assertEquals("Upcoming", fx(() -> ((ComboBox<?>) scene.lookup("#status")).getValue()));
            click(scene, "dashboardButton");
            await(() -> scene.lookup("#scroll").isVisible());
            assertEquals("18", fx(() -> text(scene, "total")));
            assertEquals("0", fx(() -> text(scene, "registrations")));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static void type(Scene scene, String id, String value) throws Exception {
        fx(() -> {
            ((javafx.scene.control.TextInputControl) scene.lookup("#" + id)).setText(value);
            return null;
        });
    }

    private static void formReady(Scene scene) throws Exception {
        await(() -> scene.lookup("#saveEvent") != null && !scene.lookup("#saveEvent").isDisabled());
    }

    private static void detailsReady(Scene scene, String name) throws Exception {
        await(() -> scene.lookup("#detailsScroll") != null && scene.lookup("#detailsScroll").isVisible()
                && name.equals(text(scene, "eventName")));
    }

    private static void enter(Scene scene, int row) throws Exception {
        fx(() -> {
            table(scene).getSelectionModel().select(row);
            table(scene).fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER,
                    false, false, false, false));
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            return null;
        });
    }

    @Test
    void missingCatalogBlocksCreationAndDiscardRequiresConsent() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var scene = shell(session);
            click(scene, "createEvent");
            await(() -> scene.lookup("#formScroll").isVisible());
            assertTrue(fx(() -> text(scene, "guidance").contains("a category and a venue")));
            assertEquals(1.0, fx(() -> scene.lookup("#titleInput").getOpacity()), 0.001);
            assertTrue(fx(() -> scene.lookup("#saveEvent").isDisabled()));
            click(scene, "cancelForm");
            seedEvents(session);
            click(scene, "eventsButton");
            loaded(scene, 21);
            click(scene, "createEvent");
            formReady(scene);
            click(scene, "saveEvent");
            for (var input : List.of("startDate", "endDate", "startTime", "endTime")) {
                assertTrue(fx(() -> scene.lookup("#" + input).getPseudoClassStates()
                        .contains(javafx.css.PseudoClass.getPseudoClass("invalid"))));
            }
            for (String name : List.of("title", "category", "start", "end", "capacity", "venue")) {
                assertFalse(fx(() -> text(scene, name + "Error").isBlank()));
            }
            type(scene, "titleInput", "X".repeat(121));
            type(scene, "descriptionInput", "Y".repeat(1001));
            click(scene, "saveEvent");
            assertFalse(fx(() -> text(scene, "descriptionError").isBlank()));
            assertFalse(fx(() -> text(scene, "titleError").isBlank()));
            click(scene, "cancelForm");
            click(scene, "stay");
            assertEquals(121, fx(() -> ((TextField) scene.lookup("#titleInput")).getLength()));
            click(scene, "closeForm");
            click(scene, "proceed");
            assertNull(fx(() -> scene.lookup("#drawer")));
            assertEquals("21", fx(() -> text(scene, "resultCount")));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static void schedule(Scene scene, java.time.LocalDate day, String start, String end) throws Exception {
        fx(() -> {
            ((DatePicker) scene.lookup("#startDate")).setValue(day);
            ((DatePicker) scene.lookup("#endDate")).setValue(day);
            return null;
        });
        type(scene, "startTime", start);
        type(scene, "endTime", end);
    }

    @Test
    void createFromDashboardRejectsConflictThenAcceptsAdjacentMultiDayEventOnce() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var day = java.time.LocalDate.now(ZoneId.of("Africa/Cairo")).plusDays(30);
            var setup = new FutureTask<>(() -> new EventService().create(new EventService.Input(
                    "Existing", null, day.atTime(9, 0), day.atTime(11, 0), 20,
                    new VenueService().list().stream().filter(v -> v.name().equals("Hall A")).findFirst().orElseThrow().id(),
                    new CategoryService().list().getFirst().id())));
            session.submit(setup);
            setup.get(10, TimeUnit.SECONDS);
            var scene = shell(session);
            click(scene, "createEvent");
            formReady(scene);
            type(scene, "titleInput", "Open studio");
            select(scene, "categoryInput", 0);
            select(scene, "venueInput", 0);
            type(scene, "capacityInput", "91");
            schedule(scene, day.minusDays(35), "10:00", "09:00");
            click(scene, "saveEvent");
            for (String name : List.of("start", "end", "capacity")) {
                assertFalse(fx(() -> text(scene, name + "Error").isBlank()));
            }
            schedule(scene, day, "10:00", "12:00");
            type(scene, "capacityInput", "30");
            click(scene, "saveEvent");
            await(() -> text(scene, "venueError").contains("booked"));
            assertEquals("Open studio", fx(() -> ((TextField) scene.lookup("#titleInput")).getText()));
            type(scene, "startTime", "11:00");
            assertEquals("", fx(() -> text(scene, "venueError")));
            fx(() -> {
                ((DatePicker) scene.lookup("#endDate")).setValue(day.plusDays(1));
                var button = (Button) scene.lookup("#saveEvent");
                button.fire();
                assertTrue(button.isDisabled());
                button.fire();
                return null;
            });
            await(() -> scene.lookup("#drawer") == null && "22".equals(text(scene, "total")));
            click(scene, "eventsButton");
            loaded(scene, 23);
            assertEquals("Open studio", fx(() -> table(scene).getItems().getFirst().event().title()));
            assertEquals(day.plusDays(1), fx(() -> table(scene).getItems().getFirst().event().end().toLocalDate()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void detailsKeepExplicitSortPageSelectionAndGuardCancelledHistory() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "viewEvents");
            loaded(scene, 20);
            assertEquals("Session 02", fx(() -> table(scene).getItems().getFirst().event().title()));
            fx(() -> {
                var table = table(scene);
                table.getSortOrder().setAll(List.of(table.getColumns().getFirst()));
                return null;
            });
            select(scene, "pageSize", 0);
            click(scene, "next");
            double position = fx(() -> {
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                var flow = (javafx.scene.control.skin.VirtualFlow<?>) table(scene).lookup(".virtual-flow");
                flow.setPosition(1);
                scene.getRoot().layout();
                return flow.getPosition();
            });
            assertTrue(position > 0);
            enter(scene, 9);
            detailsReady(scene, "Session 21");
            assertEquals("1", fx(() -> text(scene, "registrationCount")));
            assertFalse(fx(() -> scene.lookup("#removeEvent").isVisible()));
            click(scene, "goBack");
            assertEquals("Page 2 of 2", fx(() -> text(scene, "pageNumber")));
            assertEquals(9, fx(() -> table(scene).getSelectionModel().getSelectedIndex()));
            assertEquals(position, fx(() -> ((javafx.scene.control.skin.VirtualFlow<?>)
                    table(scene).lookup(".virtual-flow")).getPosition()), 0.001);
            assertEquals("Event", fx(() -> table(scene).getSortOrder().getFirst().getText()));
            enter(scene, 9);
            detailsReady(scene, "Session 21");
            click(scene, "stopEvent");
            click(scene, "confirm");
            await(() -> scene.lookup("#detailsScroll").isVisible() && "0".equals(text(scene, "confirmed")));
            assertFalse(fx(() -> scene.lookup("#remainingRow").isVisible()));
            assertTrue(fx(() -> scene.lookup("#registrationClosed").isVisible()));
            assertFalse(fx(() -> scene.lookup("#editEvent").isVisible() || scene.lookup("#removeEvent").isVisible()));
            assertEquals("1", fx(() -> text(scene, "registrationCount")));
            click(scene, "goBack");
            loaded(scene, 19);
            firstMenu(scene);
            click(scene, "viewDetails");
            detailsReady(scene, "Session 12");
            click(scene, "removeEvent");
            click(scene, "confirm");
            await(() -> scene.lookup("#detailsRoot") == null);
            loaded(scene, 18);
            assertEquals("Upcoming", fx(() -> ((ComboBox<?>) scene.lookup("#status")).getValue()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void changedRegistrationCountRequiresNewConfirmationAndRefreshesDetails() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "eventsButton");
            loaded(scene, 21);
            var item = fx(() -> table(scene).getItems().getFirst().event());
            enter(scene, 0);
            detailsReady(scene, "Session 21");
            click(scene, "editEvent");
            formReady(scene);
            var day = item.start().toLocalDate().plusDays(1);
            schedule(scene, day, "09:00", "11:30");
            type(scene, "capacityInput", "2");
            click(scene, "saveEvent");
            await(() -> scene.lookup("#proceed") != null);
            assertTrue(fx(() -> ((Label) scene.lookup(".modal-text")).getText().startsWith("1 confirmed")));
            assertNotNull(fx(() -> scene.lookup(".compare.current")));
            assertNotNull(fx(() -> scene.lookup(".compare.proposed")));
            var more = new FutureTask<>(() -> {
                var person = new AttendeeService().create("Ali Safi", "ali@example.org", null);
                new RegistrationService().register(item.eventId(), person.id());
                return new EventService().get(item.eventId());
            });
            session.submit(more);
            assertEquals(item.start(), more.get(10, TimeUnit.SECONDS).start());
            click(scene, "proceed");
            await(() -> scene.lookup("#proceed") != null);
            assertTrue(fx(() -> ((Label) scene.lookup(".modal-text")).getText().startsWith("2 confirmed")));
            click(scene, "proceed");
            await(() -> scene.lookup("#drawer") == null && scene.lookup("#detailsScroll").isVisible()
                    && "2".equals(text(scene, "confirmed")));
            assertTrue(fx(() -> scene.lookup("#full").isVisible()));
            assertEquals("0", fx(() -> text(scene, "remaining")));
            click(scene, "goBack");
            loaded(scene, 21);
            assertEquals(day.atTime(9, 0), fx(() -> table(scene).getItems().getFirst().event().start()));
            assertEquals(2, fx(() -> table(scene).getItems().getFirst().event().confirmed()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void failedEditPreservesDraftAndRetryRefreshesDashboard() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            fx(() -> {
                ((Button) scene.lookup(".details")).fire();
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                return null;
            });
            detailsReady(scene, "Session 02");
            click(scene, "editEvent");
            formReady(scene);
            type(scene, "titleInput", "Student showcase");
            Database.shutdown();
            click(scene, "saveEvent");
            await(() -> text(scene, "saveError").contains("Could not save"));
            assertEquals("Student showcase", fx(() -> ((TextField) scene.lookup("#titleInput")).getText()));
            Database.initialize(session.previewDirectory().resolve("preview.odb"));
            click(scene, "saveEvent");
            detailsReady(scene, "Student showcase");
            click(scene, "goBack");
            await(() -> "Student showcase".equals(((Label) scene.lookup(".event-title")).getText()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @SuppressWarnings("unchecked")
    private static TableView<com.eventra.report.ReportData.AttendeeListing> people(Scene scene) {
        return (TableView<com.eventra.report.ReportData.AttendeeListing>) scene.lookup("#peopleTable");
    }

    private static void peopleLoaded(Scene scene, int count) throws Exception {
        await(() -> text(scene, "resultCount").equals(Integer.toString(count))
                && (count == 0 || people(scene).isVisible()));
    }

    private static void key(Scene scene, String id, KeyCode key) throws Exception {
        fx(() -> {
            scene.lookup("#" + id).fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key,
                    false, false, false, false));
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            return null;
        });
    }

    private static void personReady(Scene scene, int index) throws Exception {
        fx(() -> { people(scene).getSelectionModel().select(index); return null; });
        key(scene, "peopleTable", KeyCode.ENTER);
        await(() -> scene.lookup("#profileScroll").isVisible());
    }

    private static void contactForm(Scene scene, String button) throws Exception {
        click(scene, button);
        await(() -> !scene.lookup("#saveContact").isDisabled());
    }

    private static void add(Scene scene, String name, String email, String phone) throws Exception {
        contactForm(scene, "addAttendee");
        type(scene, "nameInput", name);
        type(scene, "emailInput", email);
        type(scene, "phoneInput", phone);
        click(scene, "saveContact");
        await(() -> scene.lookup("#attendeeDrawer") == null);
    }

    @Test
    void attendeeCreationValidationDiscardAndDashboardSync() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var scene = shell(session);
            click(scene, "attendeesButton");
            peopleLoaded(scene, 0);
            assertEquals("No attendees yet", fx(() -> text(scene, "message")));
            contactForm(scene, "addAttendee");
            type(scene, "phoneInput", "123abc");
            click(scene, "saveContact");
            for (var id : List.of("nameError", "emailError", "phoneError")) {
                assertFalse(fx(() -> text(scene, id).isEmpty()));
            }
            type(scene, "nameInput", "A");
            type(scene, "emailInput", "bad@");
            click(scene, "saveContact");
            assertFalse(fx(() -> text(scene, "emailError").isEmpty() || text(scene, "nameError").isEmpty()));
            key(scene, "nameInput", KeyCode.ESCAPE);
            click(scene, "stay");
            assertEquals("A", fx(() -> ((TextField) scene.lookup("#nameInput")).getText()));
            click(scene, "cancelContact");
            click(scene, "proceed");
            peopleLoaded(scene, 0);
            add(scene, "  منى علي  ", "   Mona@EXAMPLE.Org ", "   ");
            peopleLoaded(scene, 1);
            var item = fx(() -> people(scene).getItems().getFirst());
            assertEquals("منى علي", item.attendee().fullName());
            assertEquals("Attendee added", fx(() -> text(scene, "feedback")));
            assertEquals("mona@example.org", item.attendee().email());
            assertNull(item.attendee().phone());
            assertEquals(0, item.registrations());
            contactForm(scene, "addAttendee");
            type(scene, "nameInput", "Mona Eid");
            type(scene, "emailInput", "MONA@example.org");
            click(scene, "saveContact");
            await(() -> text(scene, "emailError").contains("another attendee"));
            click(scene, "closeContact");
            click(scene, "proceed");
            click(scene, "dashboardButton");
            await(() -> scene.lookup("#scroll").isVisible());
            assertEquals("1", fx(() -> text(scene, "attendees")));
            click(scene, "attendeesButton");
            peopleLoaded(scene, 1);
            personReady(scene, 0);
            click(scene, "deleteAttendee");
            assertTrue(fx(() -> text(scene, "personName").equals(((Label) scene.lookup(".modal-name")).getText())));
            click(scene, "keep");
            click(scene, "deleteAttendee");
            click(scene, "confirm");
            await(() -> scene.lookup("#profile") == null);
            peopleLoaded(scene, 0);
            click(scene, "dashboardButton");
            await(() -> scene.lookup("#scroll").isVisible());
            assertEquals("0", fx(() -> text(scene, "attendees")));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void attendeeSearchFiltersEditUniquenessAndHistoryNavigation() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "attendeesButton");
            peopleLoaded(scene, 1);
            add(scene, "Nour Adel", "other@example.org", "+20 (10) 1234-5678");
            peopleLoaded(scene, 2);
            search(scene, "nOur");
            select(scene, "registrationFilter", 2);
            peopleLoaded(scene, 1);
            assertEquals("+201012345678", fx(() -> people(scene).getItems().getFirst().attendee().phone()));
            search(scene, "(10) 1234-56");
            await(() -> people(scene).isVisible() && "1".equals(text(scene, "resultCount")));
            key(scene, "search", KeyCode.ENTER);
            peopleLoaded(scene, 1);
            select(scene, "registrationFilter", 1);
            peopleLoaded(scene, 0);
            assertEquals("No matching attendees", fx(() -> text(scene, "message")));
            search(scene, "NOUR@EXAMPLE");
            peopleLoaded(scene, 1);
            assertEquals(1L, fx(() -> people(scene).getItems().getFirst().registrations()));
            personReady(scene, 0);
            assertEquals("1", fx(() -> text(scene, "confirmedHistory")));
            contactForm(scene, "editAttendee");
            type(scene, "nameInput", "Nour Samir");
            type(scene, "emailInput", " OTHER@example.org ");
            click(scene, "saveContact");
            await(() -> text(scene, "emailError").contains("another attendee"));
            assertEquals("Nour Samir", fx(() -> ((TextField) scene.lookup("#nameInput")).getText()));
            type(scene, "emailInput", " NOUR@example.org ");
            click(scene, "saveContact");
            await(() -> "Nour Samir".equals(text(scene, "personName")));
            assertEquals("1", fx(() -> text(scene, "totalHistory")));
            fx(() -> {
                ((TableView<?>) scene.lookup("#history")).getSelectionModel().selectFirst();
                return null;
            });
            key(scene, "history", KeyCode.ENTER);
            detailsReady(scene, "Session 21");
            var booking = fx(() -> (com.eventra.report.ReportData.Booking)
                    ((TableView<?>) scene.lookup("#bookings")).getItems().getFirst());
            assertEquals("Nour Samir", booking.attendeeName());
            click(scene, "goBack");
            assertEquals("Nour Samir", fx(() -> text(scene, "personName")));
            click(scene, "backToPeople");
            peopleLoaded(scene, 1);
            assertEquals(0, fx(() -> people(scene).getSelectionModel().getSelectedIndex()));
            assertEquals("NOUR@EXAMPLE", fx(() -> ((TextField) scene.lookup("#search")).getText()));
            personReady(scene, 0);
            contactForm(scene, "editAttendee");
            type(scene, "emailInput", "new@example.org");
            click(scene, "saveContact");
            await(() -> "new@example.org".equals(text(scene, "personEmail")));
            click(scene, "backToPeople");
            peopleLoaded(scene, 0);
            click(scene, "recover");
            peopleLoaded(scene, 2);
            click(scene, "dashboardButton");
            await(() -> scene.lookup("#scroll").isVisible());
            assertTrue(fx(() -> scene.getRoot().lookupAll(".cell-text").stream()
                    .anyMatch(n -> ((Label) n).getText().equals("Nour Samir"))));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void attendeeDeleteRechecksNewHistoryAndCancelledRecordsStayCounted() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "attendeesButton");
            peopleLoaded(scene, 1);
            personReady(scene, 0);
            click(scene, "deleteAttendee");
            assertNull(fx(() -> scene.lookup("#confirm")));
            click(scene, "dismiss");
            click(scene, "backToPeople");
            add(scene, "Amani Ahmed", "amani@example.org", "");
            peopleLoaded(scene, 2);
            select(scene, "registrationFilter", 2);
            peopleLoaded(scene, 1);
            long id = fx(() -> people(scene).getItems().getFirst().attendee().id());
            personReady(scene, 0);
            click(scene, "deleteAttendee");
            var registration = new FutureTask<>(() -> {
                long eventId = new EventService().list().stream().filter(e -> "Session 21".equals(e.title()))
                        .findFirst().orElseThrow().id();
                var links = new RegistrationService();
                return links.cancel(links.register(eventId, id).id());
            });
            session.submit(registration);
            registration.get(15, TimeUnit.SECONDS);
            click(scene, "confirm");
            await(() -> scene.lookup("#dismiss") != null);
            assertTrue(fx(() -> ((Label) scene.lookup(".modal-text")).getText().contains("cannot be deleted")));
            click(scene, "dismiss");
            await(() -> "1".equals(text(scene, "cancelledHistory")));
            assertEquals("0", fx(() -> text(scene, "confirmedHistory")));
            click(scene, "deleteAttendee");
            assertNull(fx(() -> scene.lookup("#confirm")));
            click(scene, "dismiss");
            click(scene, "backToPeople");
            peopleLoaded(scene, 0);
            select(scene, "registrationFilter", 1);
            peopleLoaded(scene, 2);
            assertEquals(1L, fx(() -> people(scene).getItems().getFirst().registrations()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void attendeePageSortAndSelectedRowSurviveBackAndRetry() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var seed = new FutureTask<>(() -> {
                session.ensureReady();
                for (int i = 0; i < 22; i++) {
                    new AttendeeService().create("Student %02d".formatted(i), "person" + i + "@example.org", null);
                }
                return true;
            });
            session.submit(seed);
            seed.get(15, TimeUnit.SECONDS);
            var scene = shell(session);
            click(scene, "attendeesButton");
            peopleLoaded(scene, 22);
            select(scene, "pageSize", 0);
            fx(() -> {
                people(scene).getColumns().getFirst().setSortType(javafx.scene.control.TableColumn.SortType.DESCENDING);
                return null;
            });
            click(scene, "next");
            personReady(scene, 3);
            assertEquals("Student 08", fx(() -> text(scene, "personName")));
            click(scene, "backToPeople");
            assertEquals("Page 2 of 3", fx(() -> text(scene, "pageNumber")));
            assertEquals(3, fx(() -> people(scene).getSelectionModel().getSelectedIndex()));
            Database.shutdown();
            click(scene, "refreshButton");
            await(() -> "Could not load attendees".equals(text(scene, "message")));
            Database.initialize(session.previewDirectory().resolve("preview.odb"));
            click(scene, "recover");
            peopleLoaded(scene, 22);
            assertEquals("Page 2 of 3", fx(() -> text(scene, "pageNumber")));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static void registryLoaded(Scene scene, int total) throws Exception {
        await(() -> scene.lookup("#registryTable") != null && Integer.toString(total).equals(text(scene, "resultCount"))
                && (total == 0 || scene.lookup("#registryTable").isVisible()));
    }

    private static void bookingReady(Scene scene) throws Exception {
        await(() -> scene.lookup("#bookingFormScroll") != null && scene.lookup("#bookingFormScroll").isVisible()
                && !scene.lookup("#reloadOptions").isDisabled());
    }

    private static void pick(Scene scene, String field, String term) throws Exception {
        type(scene, field + "Search", term);
        key(scene, field + "Search", KeyCode.ENTER);
    }

    private static <T> T background(AppSession session, Callable<T> operation) throws Exception {
        var future = new FutureTask<>(operation);
        session.submit(future);
        return future.get(15, TimeUnit.SECONDS);
    }

    private static void firstBooking(Scene scene) throws Exception {
        fx(() -> {
            ((TableView<?>) scene.lookup("#registryTable")).getSelectionModel().selectFirst();
            return null;
        });
        key(scene, "registryTable", KeyCode.ENTER);
        await(() -> scene.lookup("#bookingScroll").isVisible());
    }

    @Test
    void registrationDrawerPreselectionAddAttendeeAndNestedNavigation() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "viewEvents");
            loaded(scene, 20);
            enter(scene, 0);
            detailsReady(scene, "Session 02");
            click(scene, "registerEvent");
            bookingReady(scene);
            assertEquals("Session 02", fx(() -> text(scene, "selectedEvent")));
            assertTrue(fx(() -> scene.lookup("#confirmBooking").isDisabled()));
            contactForm(scene, "createAttendee");
            assertNull(fx(() -> scene.lookup("#registrationDrawer")));
            type(scene, "nameInput", "ليلى سامي");
            type(scene, "emailInput", "layla@example.org");
            type(scene, "phoneInput", "+201001234567");
            click(scene, "saveContact");
            bookingReady(scene);
            assertEquals("ليلى سامي", fx(() -> text(scene, "selectedAttendee")));
            assertEquals("Session 02", fx(() -> text(scene, "selectedEvent")));
            fx(() -> {
                Button confirm = (Button) scene.lookup("#confirmBooking");
                assertFalse(confirm.isDisabled());
                confirm.fire();
                assertTrue(confirm.isDisabled());
                confirm.fire();
                return null;
            });
            await(() -> "1".equals(text(scene, "confirmed")));
            assertEquals("31", fx(() -> text(scene, "remaining")));
            click(scene, "goBack");
            click(scene, "dashboardButton");
            await(() -> "2".equals(text(scene, "registrations")));
            assertEquals("2", fx(() -> text(scene, "attendees")));
            click(scene, "viewRegistrations");
            registryLoaded(scene, 2);
            firstBooking(scene);
            assertEquals("ليلى سامي", fx(() -> text(scene, "bookingName")));
            click(scene, "openPerson");
            await(() -> "1".equals(text(scene, "totalHistory")));
            click(scene, "registerPerson");
            bookingReady(scene);
            assertEquals("ليلى سامي", fx(() -> text(scene, "selectedAttendee")));
            pick(scene, "event", "Session 02");
            assertTrue(fx(() -> scene.lookup("#confirmBooking").isDisabled()));
            assertTrue(fx(() -> scene.lookup("#inspectExisting").isVisible()));
            click(scene, "inspectExisting");
            await(() -> scene.lookup("#bookingScroll").isVisible());
            click(scene, "openBookedEvent");
            detailsReady(scene, "Session 02");
            click(scene, "goBack");
            click(scene, "bookingBack");
            click(scene, "backToPeople");
            click(scene, "bookingBack");
            registryLoaded(scene, 2);
            assertEquals(0, fx(() -> ((TableView<?>) scene.lookup("#registryTable")).getSelectionModel().getSelectedIndex()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void bookingLifecyclePreservesIdentityAndReleasesOnlyTheSeat() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "registrationsButton");
            registryLoaded(scene, 1);
            var service = new RegistrationService();
            var before = background(session, () -> service.list().getFirst());
            firstBooking(scene);
            assertEquals("Registration #" + before.id(), fx(() -> text(scene, "bookingId")));
            click(scene, "deleteBooking");
            assertNull(fx(() -> scene.lookup("#applyRegistration")));
            click(scene, "dismiss");
            click(scene, "cancelBooking");
            click(scene, "keepRegistration");
            assertEquals(1, background(session, () -> service.inspect(before.id()).event().confirmedCount()));
            click(scene, "cancelBooking");
            click(scene, "applyRegistration");
            await(() -> scene.lookup("#restoreBooking").isVisible());
            var cancelled = background(session, () -> service.inspect(before.id()));
            assertEquals(0, cancelled.event().confirmedCount());
            assertNotNull(cancelled.registration().cancelledAt());
            assertEquals(before.registeredAt(), cancelled.registration().registeredAt());
            click(scene, "bookingBack");
            registryLoaded(scene, 1);
            click(scene, "newRegistration");
            bookingReady(scene);
            pick(scene, "event", "Session 21");
            pick(scene, "attendee", "nour@example.org");
            click(scene, "confirmBooking");
            assertNotNull(fx(() -> scene.lookup("#applyRegistration")));
            assertEquals(cancelled.registration(), background(session, () -> service.get(before.id())));
            click(scene, "applyRegistration");
            await(() -> scene.lookup("#registrationDrawer") == null);
            registryLoaded(scene, 1);
            var restored = background(session, () -> service.inspect(before.id()));
            assertEquals(1, restored.event().confirmedCount());
            assertNull(restored.registration().cancelledAt());
            assertTrue(restored.registration().registeredAt().isAfter(before.registeredAt()));
            assertEquals(before.id(), restored.registration().id());
            firstBooking(scene);
            click(scene, "cancelBooking");
            click(scene, "applyRegistration");
            await(() -> scene.lookup("#restoreBooking").isVisible());
            click(scene, "deleteBooking");
            click(scene, "applyRegistration");
            await(() -> scene.lookup("#bookingPage") == null);
            registryLoaded(scene, 0);
            assertTrue(background(session, () -> service.listByAttendee(before.attendeeId()).isEmpty()));
            assertTrue(background(session, () -> service.listByEvent(before.eventId()).isEmpty()));
            assertEquals(21, background(session, () -> new EventService().list().size()));
            assertEquals(1, background(session, () -> new AttendeeService().list().size()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void combinedRegistrationFiltersUseRegistrationDateAndPreserveSearch() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var record = background(session, () -> new RegistrationService().list().getFirst());
            var scene = shell(session);
            click(scene, "registrationsButton");
            registryLoaded(scene, 1);
            click(scene, "eventFilter");
            pick(scene, "event", "Session 21");
            select(scene, "status", 1);
            click(scene, "dateRange");
            fx(() -> {
                var day = record.registeredAt().toLocalDate();
                ((DatePicker) scene.lookup("#fromDate")).setValue(day);
                ((DatePicker) scene.lookup("#throughDate")).setValue(day);
                return null;
            });
            click(scene, "applyDates");
            registryLoaded(scene, 1);
            assertEquals(3, fx(() -> scene.getRoot().lookupAll(".chip").size()));
            search(scene, "missing");
            registryLoaded(scene, 0);
            search(scene, "NOUR@EXAMPLE");
            registryLoaded(scene, 1);
            firstBooking(scene);
            click(scene, "bookingBack");
            assertEquals("NOUR@EXAMPLE", fx(() -> ((TextField) scene.lookup("#search")).getText()));
            select(scene, "status", 2);
            registryLoaded(scene, 0);
            click(scene, "recover");
            registryLoaded(scene, 1);
            search(scene, "Session 01");
            registryLoaded(scene, 0);
            search(scene, "session 21");
            registryLoaded(scene, 1);
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void staleRegistrationReloadsOptionsAndKeepsValidSelections() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var events = new EventService();
            var people = new AttendeeService();
            var registrations = new RegistrationService();
            var hana = background(session, () -> people.create("Hana Ali", "hana@example.org", null));
            var last = background(session, () -> events.get(registrations.list().getFirst().eventId()));
            var second = background(session, () -> events.list().stream()
                    .filter(item -> item.title().equals("Session 02")).findFirst().orElseThrow());
            var scene = shell(session);
            click(scene, "registrationsButton");
            registryLoaded(scene, 1);
            click(scene, "newRegistration");
            bookingReady(scene);
            pick(scene, "event", "Session 21");
            pick(scene, "attendee", "hana@");
            background(session, () -> events.update(last.id(), new EventService.Input(last.title(),
                    last.description(), last.start(), last.end(), 1, last.venueId(), last.categoryId())));
            click(scene, "confirmBooking");
            await(() -> scene.lookup("#bookingFormScroll").isVisible() && text(scene, "unavailable").contains("Full")
                    && !text(scene, "bookingError").isEmpty());
            assertTrue(fx(() -> scene.lookup("#confirmBooking").isDisabled()));
            assertEquals("Hana Ali", fx(() -> text(scene, "selectedAttendee")));
            assertEquals("0 remaining", fx(() -> text(scene, "availableSeats")));
            click(scene, "changeEvent");
            pick(scene, "event", "Session 02");
            background(session, () -> events.cancel(second.id()));
            click(scene, "confirmBooking");
            await(() -> scene.lookup("#bookingFormScroll").isVisible() && text(scene, "unavailable").contains("Cancelled")
                    && !text(scene, "bookingError").isEmpty());
            assertTrue(fx(() -> scene.lookup("#confirmBooking").isDisabled()));
            click(scene, "changeEvent");
            pick(scene, "event", "Session 03");
            background(session, () -> { people.delete(hana.id()); return true; });
            click(scene, "confirmBooking");
            await(() -> scene.lookup("#bookingFormScroll").isVisible() && scene.lookup("#attendeePickerBox").isVisible()
                    && text(scene, "bookingError").contains("removed"));
            assertEquals("Session 03", fx(() -> text(scene, "selectedEvent")));
            assertEquals(1, background(session, () -> registrations.list().size()));
            pick(scene, "attendee", "nour@");
            click(scene, "confirmBooking");
            await(() -> scene.lookup("#registrationDrawer") == null);
            registryLoaded(scene, 2);
            assertEquals(2, background(session, () -> registrations.list().size()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static final class BookingClock extends java.time.Clock {
        private volatile java.time.Instant instant = java.time.Instant.parse("2035-02-10T10:00:00Z");
        @Override public ZoneId getZone() { return ZoneId.of("Africa/Cairo"); }
        @Override public java.time.Instant instant() { return instant; }
        @Override public java.time.Clock withZone(ZoneId zone) { return fixed(instant, zone); }
    }

    @Test
    void registrationOpenAcrossStartTimeCannotReserveASeat() throws Exception {
        var clock = new BookingClock();
        var session = new AppSession(AppSession.Mode.EMPTY, clock);
        try (session) {
            var scene = shell(session);
            var event = background(session, () -> {
                var room = new VenueService(clock).create("Hall A", "Campus", "Cairo", 20);
                var category = new CategoryService().create("Tech", null);
                new AttendeeService(clock).create("Nour Ali", "nour@example.org", null);
                var start = LocalDateTime.now(clock).plusDays(1);
                return new EventService(clock).create(new EventService.Input("Starting soon", null, start,
                        start.plusHours(1), 10, room.id(), category.id()));
            });
            assertEquals("Upcoming", event.displayStatus());
            click(scene, "registrationsButton");
            registryLoaded(scene, 0);
            click(scene, "newRegistration");
            bookingReady(scene);
            pick(scene, "attendee", "nour@");
            click(scene, "reloadOptions");
            bookingReady(scene);
            pick(scene, "event", event.title());
            assertFalse(fx(() -> scene.lookup("#confirmBooking").isDisabled()));
            clock.instant = event.start().atZone(clock.getZone()).toInstant();
            click(scene, "confirmBooking");
            await(() -> scene.lookup("#bookingFormScroll").isVisible()
                    && text(scene, "unavailable").contains("Already started")
                    && text(scene, "bookingError").contains("already started"));
            assertTrue(fx(() -> scene.lookup("#confirmBooking").isDisabled()));
            assertEquals("Nour Ali", fx(() -> text(scene, "selectedAttendee")));
            assertTrue(background(session, () -> new RegistrationService().listByEvent(event.id()).isEmpty()));
            assertEquals(10, background(session, () -> new EventService(clock).get(event.id()).availableSeats()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void cancelledPairAppearingDuringSelectionRequiresExplicitConsent() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var service = new RegistrationService();
            var scene = shell(session);
            click(scene, "registrationsButton");
            registryLoaded(scene, 1);
            click(scene, "newRegistration");
            bookingReady(scene);
            pick(scene, "attendee", "nour@");
            pick(scene, "event", "Session 02");
            var link = background(session, () -> {
                var event = new EventService().list().stream().filter(e -> e.title().equals("Session 02"))
                        .findFirst().orElseThrow();
                long person = service.list().getFirst().attendeeId();
                return service.cancel(service.register(event.id(), person).id());
            });
            click(scene, "confirmBooking");
            await(() -> scene.lookup("#bookingFormScroll").isVisible() && scene.lookup("#inspectExisting").isVisible()
                    && text(scene, "bookingError").contains("cancelled"));
            assertEquals(link, background(session, () -> service.get(link.id())));
            click(scene, "confirmBooking");
            click(scene, "keepRegistration");
            assertEquals(link, background(session, () -> service.get(link.id())));
            click(scene, "confirmBooking");
            click(scene, "applyRegistration");
            await(() -> scene.lookup("#registrationDrawer") == null);
            registryLoaded(scene, 2);
            assertEquals(1, background(session, () -> service.listByEvent(link.eventId()).size()));
            assertNull(background(session, () -> service.get(link.id()).cancelledAt()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static void recordForm(Scene scene, String button) throws Exception {
        click(scene, button);
        await(() -> scene.lookup("#recordScroll") != null && scene.lookup("#recordScroll").isVisible());
    }

    private static void enterFirst(Scene scene, String id) throws Exception {
        fx(() -> {
            ((TableView<?>) scene.lookup("#" + id)).getSelectionModel().selectFirst();
            return null;
        });
        key(scene, id, KeyCode.ENTER);
    }

    private static void catalogReady(Scene scene, int count) throws Exception {
        await(() -> scene.lookup("#catalogTable") != null && Integer.toString(count).equals(text(scene, "resultCount"))
                && (count == 0 || scene.lookup("#catalogTable").isVisible()));
    }

    private static Object choice(Scene scene, String field) throws Exception {
        return fx(() -> ((ComboBox<?>) scene.lookup("#" + field)).getValue());
    }

    @Test
    void firstRunFromEmptyFormThroughBookingAndDatabaseReopen() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var scene = shell(session);
            click(scene, "createEvent");
            await(() -> scene.lookup("#formScroll").isVisible());
            type(scene, "titleInput", "Design Forum");
            schedule(scene, LocalDateTime.now(ZoneId.of("Africa/Cairo")).plusDays(4).toLocalDate(), "10:00", "12:00");
            type(scene, "capacityInput", "2");
            recordForm(scene, "addCategory");
            assertNull(fx(() -> scene.lookup("#drawer")));
            type(scene, "recordName", "Design");
            click(scene, "saveRecord");
            await(() -> scene.lookup("#formScroll") != null && scene.lookup("#formScroll").isVisible());
            assertTrue(fx(() -> text(scene, "guidance").contains("a venue")));
            recordForm(scene, "addVenue");
            type(scene, "recordName", "قاعة النيل");
            type(scene, "addressInput", "Faculty of Arts");
            type(scene, "cityInput", "Cairo");
            type(scene, "seatsInput", "60");
            click(scene, "saveRecord");
            formReady(scene);
            var category = (com.eventra.report.ReportData.CategoryMatch) choice(scene, "categoryInput");
            var venue = (com.eventra.report.ReportData.VenueMatch) choice(scene, "venueInput");
            assertEquals("Design", category.name());
            assertEquals("قاعة النيل", venue.name());
            assertEquals("Design Forum", fx(() -> ((TextField) scene.lookup("#titleInput")).getText()));
            click(scene, "saveEvent");
            await(() -> scene.lookup("#drawer") == null && "1".equals(text(scene, "total")));
            click(scene, "attendeesButton");
            peopleLoaded(scene, 0);
            add(scene, "Nour Ali", "nour@example.org", "");
            peopleLoaded(scene, 1);
            personReady(scene, 0);
            click(scene, "registerPerson");
            bookingReady(scene);
            pick(scene, "event", "Design Forum");
            assertTrue(fx(() -> text(scene, "summaryText").contains("1 seat left after confirmation")));
            click(scene, "confirmBooking");
            await(() -> scene.lookup("#registrationDrawer") == null && "1".equals(text(scene, "confirmedHistory")));
            click(scene, "dashboardButton");
            await(() -> "1".equals(text(scene, "registrations")));
            assertEquals("1", fx(() -> text(scene, "attendees")));
            assertEquals(1, fx(() -> scene.getRoot().lookupAll(".category-row").size()));
            click(scene, "viewRegistrations");
            registryLoaded(scene, 1);
            firstBooking(scene);
            assertEquals(0.5, fx(() -> ((javafx.scene.control.ProgressBar) scene.lookup("#bookingOccupancy")).getProgress()));
            assertTrue(fx(() -> text(scene, "bookingNote").contains("1 of 2")));
            click(scene, "openBookedEvent");
            detailsReady(scene, "Design Forum");
            assertEquals("1", fx(() -> text(scene, "remaining")));
            var before = background(session, () -> new RegistrationService().list().getFirst());
            background(session, () -> {
                Database.shutdown();
                Database.initialize(session.previewDirectory().resolve("preview.odb"));
                return true;
            });
            var reopened = shell(session);
            await(() -> "1".equals(text(reopened, "registrations")));
            var saved = background(session, () -> new RegistrationService().inspect(before.id()));
            assertEquals(before, saved.registration());
            assertEquals(venue.id(), saved.event().venueId());
            assertEquals(category.id(), saved.event().categoryId());
            assertEquals("Nour Ali", saved.attendee().fullName());
            assertEquals(1, saved.event().availableSeats());
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void venueFiltersScheduleAndAvailabilityPrefillEventWithoutLosingContext() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "venuesButton");
            catalogReady(scene, 2);
            search(scene, "Campus");
            select(scene, "scope", 1);
            catalogReady(scene, 1);
            type(scene, "minCapacity", "91");
            catalogReady(scene, 0);
            type(scene, "minCapacity", "90");
            catalogReady(scene, 1);
            click(scene, "checkAvailability");
            type(scene, "slotMinimum", "40");
            click(scene, "findVenues");
            catalogReady(scene, 1);
            assertTrue(fx(() -> scene.lookup("#slotChip").isVisible()));
            enterFirst(scene, "catalogTable");
            await(() -> scene.lookup("#catalogScroll").isVisible());
            assertEquals("Hall A", fx(() -> text(scene, "detailName")));
            assertEquals("7", fx(() -> text(scene, "totalEvents")));
            select(scene, "eventState", 1);
            enterFirst(scene, "scheduleTable");
            detailsReady(scene, "Session 03");
            click(scene, "goBack");
            assertEquals("Upcoming", choice(scene, "eventState"));
            click(scene, "createHere");
            formReady(scene);
            assertEquals("Hall A", ((com.eventra.report.ReportData.VenueMatch) choice(scene, "venueInput")).name());
            assertEquals("10:00", fx(() -> ((TextField) scene.lookup("#startTime")).getText()));
            assertEquals("40", fx(() -> ((TextField) scene.lookup("#capacityInput")).getText()));
            click(scene, "cancelForm");
            recordForm(scene, "editRecord");
            type(scene, "seatsInput", "50");
            click(scene, "saveRecord");
            await(() -> text(scene, "seatsError").contains("51"));
            type(scene, "seatsInput", "51");
            click(scene, "saveRecord");
            await(() -> "51".equals(text(scene, "firstNumber")));
            click(scene, "recordBack");
            catalogReady(scene, 1);
            assertEquals("Campus", fx(() -> ((TextField) scene.lookup("#search")).getText()));
            assertEquals("Cairo", choice(scene, "scope"));
            assertEquals(0, fx(() -> ((TableView<?>) scene.lookup("#catalogTable")).getSelectionModel().getSelectedIndex()));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void categoryValidationRenameAndDeletionRespectRelatedEvents() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "categoriesButton");
            catalogReady(scene, 2);
            recordForm(scene, "addRecord");
            type(scene, "recordName", "  tEch ");
            type(scene, "recordDescription", "x".repeat(251));
            click(scene, "saveRecord");
            assertEquals("251 / 250", fx(() -> text(scene, "characterCount")));
            assertFalse(fx(() -> text(scene, "recordDescriptionError").isEmpty()));
            type(scene, "recordDescription", "");
            click(scene, "saveRecord");
            await(() -> text(scene, "recordNameError").contains("already exists"));
            type(scene, "recordName", "Languages");
            click(scene, "saveRecord");
            catalogReady(scene, 3);
            select(scene, "scope", 2);
            catalogReady(scene, 1);
            enterFirst(scene, "catalogTable");
            await(() -> scene.lookup("#catalogScroll").isVisible());
            assertEquals("Languages", fx(() -> text(scene, "detailName")));
            click(scene, "deleteRecord");
            click(scene, "confirm");
            await(() -> scene.lookup("#catalogProfile") == null);
            catalogReady(scene, 0);
            click(scene, "recover");
            catalogReady(scene, 2);
            enterFirst(scene, "catalogTable");
            await(() -> scene.lookup("#catalogScroll").isVisible());
            assertEquals("Art", fx(() -> text(scene, "detailName")));
            click(scene, "deleteRecord");
            assertNull(fx(() -> scene.lookup("#confirm")));
            click(scene, "relatedEvents");
            recordForm(scene, "editRecord");
            type(scene, "recordName", "Fine Arts");
            type(scene, "recordDescription", "Visual design");
            click(scene, "saveRecord");
            await(() -> "Fine Arts".equals(text(scene, "detailName")));
            assertEquals("11", fx(() -> text(scene, "totalEvents")));
            click(scene, "createHere");
            formReady(scene);
            assertEquals("Fine Arts", ((com.eventra.report.ReportData.CategoryMatch) choice(scene, "categoryInput")).name());
            click(scene, "cancelForm");
            click(scene, "recordBack");
            search(scene, "visual design");
            catalogReady(scene, 1);
            click(scene, "dashboardButton");
            await(() -> scene.getRoot().lookupAll(".category-row").size() == 2);
            assertTrue(fx(() -> scene.getRoot().lookupAll(".category-row .label").stream()
                    .anyMatch(n -> "Fine Arts".equals(((Label) n).getText()))));
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void eventDraftReloadPreservesValidIdsAndRecoversFromRemovedVenue() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var scene = shell(session);
            var categories = new CategoryService();
            var venues = new VenueService();
            var category = background(session, () -> categories.create("Science", null));
            var venue = background(session, () -> venues.create("Lab", "South Campus", "Cairo", 30));
            click(scene, "createEvent");
            formReady(scene);
            type(scene, "titleInput", "Research Day");
            schedule(scene, LocalDateTime.now(ZoneId.of("Africa/Cairo")).plusDays(3).toLocalDate(), "09:00", "11:00");
            type(scene, "capacityInput", "25");
            select(scene, "categoryInput", 0);
            select(scene, "venueInput", 0);
            background(session, () -> categories.update(category.id(), "Research", null));
            key(scene, "titleInput", KeyCode.F5);
            formReady(scene);
            assertEquals("Research", ((com.eventra.report.ReportData.CategoryMatch) choice(scene, "categoryInput")).name());
            background(session, () -> { venues.delete(venue.id()); return true; });
            click(scene, "saveEvent");
            await(() -> scene.lookup("#addVenue").isVisible() && scene.lookup("#formScroll").isVisible()
                    && text(scene, "guidance").contains("a venue"));
            assertNull(choice(scene, "venueInput"));
            assertEquals(category.id(), ((com.eventra.report.ReportData.CategoryMatch) choice(scene, "categoryInput")).id());
            recordForm(scene, "addVenue");
            type(scene, "recordName", "New Lab");
            type(scene, "cityInput", "Giza");
            type(scene, "addressInput", "West Campus");
            type(scene, "seatsInput", "30");
            click(scene, "saveRecord");
            formReady(scene);
            assertEquals("Research Day", fx(() -> ((TextField) scene.lookup("#titleInput")).getText()));
            click(scene, "saveEvent");
            await(() -> scene.lookup("#drawer") == null && "1".equals(text(scene, "total")));
            var event = background(session, () -> new EventService().list().getFirst());
            assertEquals("New Lab", event.venueName());
            assertEquals(category.id(), event.categoryId());
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static void reportReady(Scene scene, String... expected) throws Exception {
        await(() -> scene.lookup("#reportTable") != null && scene.lookup("#reportTable").isVisible());
        fx(() -> {
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            for (int i = 0; i < expected.length; i++) assertEquals(expected[i], text(scene, "stat" + i), "stat" + i);
            return null;
        });
    }

    private static void reportDates(Scene scene, int from, int through) throws Exception {
        click(scene, "reportDates");
        fx(() -> {
            var today = LocalDateTime.now(ZoneId.of("Africa/Cairo")).toLocalDate();
            ((DatePicker) scene.lookup("#fromDate")).setValue(today.plusDays(from));
            ((DatePicker) scene.lookup("#throughDate")).setValue(today.plusDays(through));
            return null;
        });
        click(scene, "applyDates");
    }

    @Test
    void reportTotalsSurviveSortingPaginationKeyboardSwitchAndDetails() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "reportsButton");
            reportReady(scene, "21", "830", "1", "829", "0.1%");
            select(scene, "pageSize", 0);
            fx(() -> {
                var table = (TableView<?>) scene.lookup("#reportTable");
                var sort = table.getSortOrder().getFirst();
                sort.setSortType(javafx.scene.control.TableColumn.SortType.ASCENDING);
                return null;
            });
            click(scene, "next");
            reportReady(scene, "21", "830", "1", "829", "0.1%");
            enterFirst(scene, "reportTable");
            detailsReady(scene, "Session 11");
            click(scene, "goBack");
            key(scene, "occupancyTab", KeyCode.RIGHT);
            reportReady(scene, "1", "1", "0", "1");
            key(scene, "registrationsTab", KeyCode.LEFT);
            reportReady(scene, "21", "830", "1", "829", "0.1%");
            assertEquals("Page 2 of 3", fx(() -> text(scene, "pageNumber")));
            assertEquals(0, fx(() -> ((TableView<?>) scene.lookup("#reportTable")).getSelectionModel().getSelectedIndex()));
            enterFirst(scene, "reportTable");
            detailsReady(scene, "Session 11");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void reportCombinesPickersStatusAndInclusiveCalendarDates() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "reportsButton");
            reportReady(scene, "21");
            click(scene, "firstFilter");
            pick(scene, "option", "Tech");
            reportReady(scene, "10");
            click(scene, "secondFilter");
            pick(scene, "option", "Hall A");
            select(scene, "reportStatus", 1);
            reportReady(scene, "3", "126");
            reportDates(scene, 12, 6);
            assertFalse(fx(() -> text(scene, "dateError").isBlank()));
            click(scene, "dismissDates");
            reportDates(scene, 6, 12);
            reportReady(scene, "2", "78", "0", "78", "0.0%");
            type(scene, "reportSearch", "missing");
            key(scene, "reportSearch", KeyCode.ENTER);
            type(scene, "reportSearch", "SeSsIon 12");
            reportReady(scene, "1", "42");
            click(scene, "categoriesTab");
            reportReady(scene, "2", "20", "20", "1");
            click(scene, "occupancyTab");
            reportReady(scene, "1", "42");
            assertEquals("SeSsIon 12", fx(() -> ((TextField) scene.lookup("#reportSearch")).getText()));
            type(scene, "reportSearch", "Session 18");
            await(() -> "No matching events".equals(text(scene, "message")));
            click(scene, "recover");
            reportReady(scene, "21", "830");
            select(scene, "reportStatus", 4);
            reportReady(scene, "1", "0", "0", "0", "0.0%");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void registrationReportRefreshesAfterRelatedChangesAndUsesBookingDate() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "reportsButton");
            reportReady(scene, "21");
            click(scene, "registrationsTab");
            reportReady(scene, "1", "1", "0", "1");
            click(scene, "firstFilter");
            pick(scene, "option", "Session 21");
            type(scene, "reportSearch", "NOUR@");
            reportDates(scene, -1, 0);
            reportReady(scene, "1", "1", "0", "1");
            enterFirst(scene, "reportTable");
            await(() -> scene.lookup("#bookingScroll").isVisible());
            click(scene, "openBookedEvent");
            detailsReady(scene, "Session 21");
            click(scene, "goBack");
            click(scene, "openPerson");
            await(() -> "1".equals(text(scene, "totalHistory")));
            click(scene, "backToPeople");
            click(scene, "cancelBooking");
            click(scene, "applyRegistration");
            await(() -> scene.lookup("#restoreBooking").isVisible());
            click(scene, "bookingBack");
            reportReady(scene, "1", "0", "1", "1");
            select(scene, "reportStatus", 2);
            reportReady(scene, "1", "0", "1", "1");
            enterFirst(scene, "reportTable");
            await(() -> scene.lookup("#restoreBooking").isVisible());
            click(scene, "restoreBooking");
            click(scene, "applyRegistration");
            await(() -> scene.lookup("#cancelBooking").isVisible());
            click(scene, "bookingBack");
            await(() -> "No matching registrations".equals(text(scene, "message")));
            click(scene, "clearFilters");
            reportReady(scene, "1", "1", "0", "1");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void reportsSearchLiteralArabicAndRetainZeroUseCatalogRows() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var scene = shell(session);
            background(session, () -> {
                var venues = new VenueService();
                var categories = new CategoryService();
                long venue = venues.create("قاعة %_!", "Campus", "Cairo", 100).id();
                long category = categories.create("تقنية %_!", null).id();
                venues.create("قاعة 123!", "West", "Giza", 100);
                categories.create("تقنية 123!", null);
                var time = java.time.LocalDate.now(ZoneId.of("Africa/Cairo")).plusDays(2).atTime(12, 0);
                long event = new EventService().create(new EventService.Input("ندوة %_!", null, time,
                        time.plusHours(1), 8, venue, category)).id();
                long person = new AttendeeService().create("سلمى حسن", "salma@example.org", null).id();
                return new RegistrationService().register(event, person);
            });
            click(scene, "reportsButton");
            reportReady(scene, "1", "8", "1", "7", "12.5%");
            fx(() -> {
                ((TableView<?>) scene.lookup("#reportTable")).getSelectionModel().selectFirst();
                return null;
            });
            key(scene, "reportTable", KeyCode.F2);
            fx(() -> {
                var full = (javafx.scene.control.TextArea) scene.lookup("#fullRowText");
                assertTrue(full.isWrapText());
                assertFalse(full.isEditable());
                full.selectAll();
                assertEquals("Event\nندوة %_!\n\nVenue\nقاعة %_!\n\nCategory\nتقنية %_!", full.getSelectedText());
                assertEquals(full.getText(), full.getAccessibleText());
                return null;
            });
            key(scene, "fullRowText", KeyCode.ESCAPE);
            type(scene, "reportSearch", "ندوة %_!");
            reportReady(scene, "1", "8");
            click(scene, "registrationsTab");
            type(scene, "reportSearch", "سلمى");
            reportReady(scene, "1", "1");
            click(scene, "venuesTab");
            reportReady(scene, "2", "1", "1", "1", "0");
            type(scene, "reportSearch", "قاعة %_!");
            reportReady(scene, "1", "1");
            click(scene, "firstFilter");
            pick(scene, "option", "cAiRo");
            reportReady(scene, "1", "1");
            enterFirst(scene, "reportTable");
            await(() -> scene.lookup("#catalogScroll").isVisible());
            assertEquals("قاعة %_!", fx(() -> text(scene, "detailName")));
            click(scene, "recordBack");
            reportDates(scene, 3, 5);
            reportReady(scene, "1", "0", "1", "0");
            click(scene, "categoriesTab");
            reportReady(scene, "2", "1", "1", "1");
            type(scene, "reportSearch", "تقنية %_!");
            reportReady(scene, "1", "1", "1", "1");
            enterFirst(scene, "reportTable");
            await(() -> scene.lookup("#catalogScroll").isVisible());
            assertEquals("تقنية %_!", fx(() -> text(scene, "detailName")));
            click(scene, "recordBack");
            reportDates(scene, 3, 5);
            reportReady(scene, "1", "0", "0", "0");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void emptyReportsRecoverAndRefreshFromIsolatedConnection() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            var scene = shell(session);
            background(session, () -> { Database.shutdown(); return true; });
            click(scene, "reportsButton");
            await(() -> "Could not load the report".equals(text(scene, "message")));
            background(session, () -> {
                Database.initialize(session.previewDirectory().resolve("preview.odb"));
                return true;
            });
            click(scene, "recover");
            await(() -> "No events yet".equals(text(scene, "message")));
            for (var noun : List.of("registrations", "venues", "categories")) {
                click(scene, noun + "Tab");
                await(() -> ("No " + noun + " yet").equals(text(scene, "message")));
            }
            background(session, () -> new CategoryService().create("Science", null));
            click(scene, "refreshReports");
            reportReady(scene, "1", "0", "0", "0");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void oldReportCompletionCannotReplaceTheLatestSearch() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "reportsButton");
            reportReady(scene, "21");
            fx(() -> {
                var search = (TextField) scene.lookup("#reportSearch");
                search.setText("Session 02");
                scene.getAccelerators().get(new KeyCodeCombination(KeyCode.F5)).run();
                // Finish the old query on the worker, leaving its FX callback queued.
                var barrier = new CountDownLatch(1);
                session.submit(barrier::countDown);
                assertTrue(barrier.await(5, TimeUnit.SECONDS));
                search.setText("Session 21");
                assertEquals("Loading report…", text(scene, "message"));
                return null;
            });
            reportReady(scene, "1", "51", "1", "50", "2.0%");
            enterFirst(scene, "reportTable");
            detailsReady(scene, "Session 21");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void staticAboutCreditsAndResourcesLoadWithoutDatabase() throws Exception {
        fx(() -> {
            var root = Resources.view("About").<javafx.scene.Parent>load();
            root.getStyleClass().add("shell");
            var scene = new Scene(root, 410, 500);
            Resources.style(scene);
            root.applyCss();
            root.layout();
            assertNotNull(root.lookup("#aboutLogo"));
            assertTrue(root.lookup("#aboutScroll").isFocusTraversable());
            assertEquals("Version 1.0.0", text(scene, "version"));
            var labels = root.lookupAll(".label").stream().map(n -> ((Label) n).getText()).toList();
            assertTrue(labels.containsAll(List.of("Dr. Ahmed Saeed", "Eman Rady", "Shahd Mostafa",
                    "IS421 — Object Oriented Database", "Course Instructor", "Teaching Assistants", "Group 2")));
            var rows = root.lookupAll(".student").stream().skip(1)
                    .map(n -> (javafx.scene.layout.HBox) n).toList();
            assertEquals(4, rows.size());
            var names = List.of("Mostafa Elshahat Elsayed Abdelaziz",
                    "Mohamed Abdelhalim Mahmoud Abdelhalim Emam",
                    "Malak Elnabawy Ibrahim",
                    "Mina Samuel Nasif Salib");
            var ids = List.of("105853", "105983", "99354", "106311");
            for (int i = 0; i < rows.size(); i++) {
                var cells = rows.get(i).getChildren();
                var name = (Label) cells.getFirst();
                assertEquals(names.get(i), name.getText());
                assertEquals(ids.get(i), ((Label) cells.getLast()).getText());
                assertTrue(name.isWrapText());
                assertTrue(name.getHeight() + 1 >= name.prefHeight(name.getWidth()));
            }
            assertTrue(rows.get(1).getHeight() > rows.get(2).getHeight());
            return null;
        });
    }

    @Test
    void aboutRestoresSelectedDestinationAndReportState() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            for (var destination : List.of("dashboard", "events", "attendees", "registrations",
                    "venues", "categories", "reports")) {
                String id = destination + "Button";
                click(scene, id);
                if (destination.equals("reports")) {
                    reportReady(scene, "21");
                    click(scene, "venuesTab");
                    type(scene, "reportSearch", "Hall A");
                    reportReady(scene, "1");
                }
                var view = fx(() -> ((javafx.scene.layout.StackPane)scene.lookup("#content")).getChildren().getFirst());
                key(scene, "aboutButton", KeyCode.ENTER);
                assertNotNull(fx(() -> scene.lookup("#aboutScroll")));
                assertEquals("aboutButton", fx(() -> scene.lookup(".nav.active").getId()));
                assertEquals(1, fx(() -> scene.getRoot().lookupAll(".nav.active").size()));
                click(scene, "aboutButton");
                if (destination.equals("reports")) key(scene, "aboutScroll", KeyCode.ESCAPE);
                else click(scene, id);
                assertEquals(id, fx(() -> scene.lookup(".nav.active").getId()));
                assertSame(view, fx(() -> ((javafx.scene.layout.StackPane)scene.lookup("#content")).getChildren().getFirst()));
            }
            reportReady(scene, "1");
            assertEquals("Hall A", fx(() -> ((TextField)scene.lookup("#reportSearch")).getText()));
            click(scene, "aboutButton");
            click(scene, "eventsButton");
            loaded(scene, 21);
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static void date(Scene scene, String id, LocalDateTime value) throws Exception {
        fx(() -> {
            ((DatePicker) scene.lookup("#" + id)).setValue(value.toLocalDate());
            return null;
        });
    }

    @Test
    void cairoFormRejectsMissingAndRepeatedTimesAndAcceptsValidSpan() throws Exception {
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2027-01-25T12:00:00Z"), ZoneId.of("Africa/Cairo"));
        var rules = clock.getZone().getRules();
        var gap = rules.nextTransition(clock.instant());
        var overlap = rules.nextTransition(gap.getInstant());
        var missing = gap.getDateTimeBefore().plusMinutes(15);
        var repeated = overlap.getDateTimeAfter().plusMinutes(15);
        var before = gap.getDateTimeBefore().minusMinutes(30);
        var after = gap.getDateTimeAfter().plusMinutes(30);
        var session = new AppSession(AppSession.Mode.EMPTY, clock);
        try (session) {
            var scene = shell(session);
            background(session, () -> {
                new CategoryService().create("Education", null);
                return new VenueService(clock).create("Main Hall", "Central Campus", "Cairo", 100);
            });
            click(scene, "venuesButton");
            catalogReady(scene, 1);
            click(scene, "checkAvailability");
            date(scene, "slotFrom", missing);
            date(scene, "slotThrough", after);
            type(scene, "slotStart", missing.toLocalTime().toString());
            type(scene, "slotEnd", after.toLocalTime().toString());
            click(scene, "findVenues");
            assertTrue(fx(() -> text(scene, "slotError").contains("Start time does not exist")));
            date(scene, "slotThrough", repeated);
            date(scene, "slotFrom", before);
            type(scene, "slotStart", before.toLocalTime().toString());
            type(scene, "slotEnd", repeated.toLocalTime().toString());
            click(scene, "findVenues");
            assertTrue(fx(() -> text(scene, "slotError").contains("End time occurs twice")));
            click(scene, "cancelSlot");
            click(scene, "dashboardButton");
            await(() -> scene.lookup("#createEvent") != null);
            click(scene, "createEvent");
            formReady(scene);
            type(scene, "titleInput", "Cairo evening workshop");
            select(scene, "categoryInput", 0);
            select(scene, "venueInput", 0);
            type(scene, "capacityInput", "30");
            schedule(scene, missing.toLocalDate(), missing.toLocalTime().toString(), after.toLocalTime().toString());
            click(scene, "saveEvent");
            assertTrue(fx(() -> text(scene, "startError").contains("does not exist")));
            date(scene, "startDate", before);
            type(scene, "startTime", before.toLocalTime().toString());
            type(scene, "endTime", missing.toLocalTime().toString());
            click(scene, "saveEvent");
            assertTrue(fx(() -> text(scene, "endError").contains("does not exist")));
            date(scene, "endDate", repeated);
            type(scene, "endTime", repeated.toLocalTime().toString());
            click(scene, "saveEvent");
            assertTrue(fx(() -> text(scene, "endError").contains("occurs twice")));
            date(scene, "startDate", repeated);
            date(scene, "endDate", repeated.plusHours(2));
            type(scene, "startTime", repeated.toLocalTime().toString());
            type(scene, "endTime", repeated.plusHours(2).toLocalTime().toString());
            click(scene, "saveEvent");
            assertTrue(fx(() -> text(scene, "startError").contains("occurs twice")));
            assertTrue(background(session, () -> new EventService(clock).list().isEmpty()));
            date(scene, "startDate", before);
            date(scene, "endDate", after);
            type(scene, "startTime", before.toLocalTime().toString());
            type(scene, "endTime", after.toLocalTime().toString());
            click(scene, "saveEvent");
            await(() -> scene.lookup("#saveEvent") == null);
            var saved = background(session, () -> new EventService(clock).list().getFirst());
            assertEquals(before, saved.start());
            assertEquals(after, saved.end());
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    private static void verifyConflict(Scene scene, String field, String save, String latest) throws Exception {
        type(scene, field, "My unsaved draft");
        click(scene, save);
        await(() -> scene.lookup("#proceed") != null);
        assertEquals("Reload latest", fx(() -> ((Button) scene.lookup("#proceed")).getText()));
        click(scene, "stay");
        assertEquals("My unsaved draft", fx(() -> ((TextField) scene.lookup("#" + field)).getText()));
        click(scene, save);
        await(() -> scene.lookup("#proceed") != null);
        click(scene, "proceed");
        await(() -> latest.equals(((TextField) scene.lookup("#" + field)).getText()));
    }

    @Test
    void catalogConflictRetainsDraftUntilExplicitReload() throws Exception {
        for (boolean venue : List.of(false, true)) {
            var session = new AppSession(AppSession.Mode.EMPTY);
            try (session) {
                seedEvents(session);
                var scene = shell(session);
                click(scene, venue ? "venuesButton" : "categoriesButton");
                catalogReady(scene, 2);
                enterFirst(scene, "catalogTable");
                await(() -> scene.lookup("#catalogScroll").isVisible());
                recordForm(scene, "editRecord");
                String name = fx(() -> text(scene, "detailName"));
                background(session, () -> {
                    if (venue) {
                        var service = new VenueService();
                        var item = service.list().stream().filter(v -> v.name().equals(name)).findFirst().orElseThrow();
                        return service.update(item.id(), "Revised hall", item.address(), item.city(), item.capacity());
                    }
                    var service = new CategoryService();
                    var item = service.list().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
                    return service.update(item.id(), "Revised category", null);
                });
                verifyConflict(scene, "recordName", "saveRecord", venue ? "Revised hall" : "Revised category");
                click(scene, "saveRecord");
                await(() -> scene.lookup("#recordScroll") == null);
            } finally {
                assertTrue(session.awaitShutdown());
            }
        }
    }

    @Test
    void attendeeConflictRetainsDraftUntilExplicitReload() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "attendeesButton");
            peopleLoaded(scene, 1);
            personReady(scene, 0);
            contactForm(scene, "editAttendee");
            background(session, () -> {
                var service = new AttendeeService();
                var item = service.list().getFirst();
                return service.update(item.id(), "Nour Samir", item.email(), null);
            });
            verifyConflict(scene, "nameInput", "saveContact", "Nour Samir");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void eventConflictSurvivesOptionRefreshAndKeepsDraftUntilReload() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            click(scene, "eventsButton");
            loaded(scene, 21);
            var id = fx(() -> table(scene).getItems().getFirst().event().eventId());
            enter(scene, 0);
            detailsReady(scene, "Session 21");
            click(scene, "editEvent");
            formReady(scene);
            background(session, () -> {
                var service = new EventService();
                var item = service.get(id);
                return service.update(id, new EventService.Input("Revised session", null, item.start(), item.end(),
                        item.capacity(), item.venueId(), item.categoryId()));
            });
            key(scene, "titleInput", KeyCode.F5);
            formReady(scene);
            verifyConflict(scene, "titleInput", "saveEvent", "Revised session");
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }

    @Test
    void futureDemoRecreatesTheSameOperationalTotals() throws Exception {
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2027-01-25T12:00:00Z"), ZoneId.of("Africa/Cairo"));
        for (int i = 0; i < 2; i++) {
            var session = new AppSession(AppSession.Mode.DEMO, clock);
            try (session) {
                var data = background(session, session::dashboard);
                assertEquals(24, data.totalEvents());
                assertEquals(8, data.upcomingCount());
                assertEquals(304, data.confirmed());
                assertEquals(420, data.capacity());
            } finally {
                assertTrue(session.awaitShutdown());
            }
        }
    }

    @Test
    void reportDatesFullTextAndDashboardExplanation() throws Exception {
        var session = new AppSession(AppSession.Mode.EMPTY);
        try (session) {
            seedEvents(session);
            var scene = shell(session);
            assertTrue(fx(() -> scene.lookup("#metricHelp").isVisible() && text(scene, "metricHelp").contains("cancelled")));
            assertTrue(fx(() -> scene.lookup("#totalCaption").isFocusTraversable()));
            assertTrue(fx(() -> ((Label) scene.lookup("#totalCaption")).getTooltip().getText().contains("cancelled")));
            click(scene, "reportsButton");
            reportReady(scene, "21");
            assertTrue(fx(() -> ((Label) scene.lookup("#stat3")).getTooltip().getText().startsWith("Unused seats")));
            select(scene, "reportStatus", 1);
            await(() -> ((Label) scene.lookup("#stat3")).getTooltip().getText().startsWith("Available seats"));
            select(scene, "reportStatus", 0);
            reportReady(scene, "21");
            click(scene, "reportDates");
            fx(() -> {
                var converter = ((DatePicker) scene.lookup("#fromDate")).getConverter();
                var day = java.time.LocalDate.of(2026, 12, 27);
                assertEquals("Dec 27, 2026", converter.toString(day));
                assertEquals(day, converter.fromString("Dec 27, 2026"));
                assertThrows(java.time.DateTimeException.class, () -> converter.fromString("Feb 30, 2026"));
                return null;
            });
            click(scene, "dismissDates");
            for (var tab : List.of("occupancyTab", "registrationsTab", "venuesTab", "categoriesTab")) {
                click(scene, tab);
                reportReady(scene);
                fx(() -> {
                    ((TableView<?>) scene.lookup("#reportTable")).getSelectionModel().selectFirst();
                    return null;
                });
                key(scene, "reportTable", KeyCode.F2);
                var value = fx(() -> ((javafx.scene.control.TextArea) scene.lookup("#fullRowText")).getText());
                assertFalse(value.isEmpty());
                var labels = switch (tab) {
                    case "occupancyTab" -> List.of("Event", "Venue", "Category");
                    case "registrationsTab" -> List.of("Attendee", "Email", "Event");
                    case "venuesTab" -> List.of("Venue", "City");
                    default -> List.of("Category");
                };
                for (String label : labels) assertTrue(value.contains(label + "\n"));
                key(scene, "fullRowText", KeyCode.ESCAPE);
                assertNull(fx(() -> scene.lookup("#fullRowText")));
                assertEquals(0, fx(() -> ((TableView<?>) scene.lookup("#reportTable")).getSelectionModel().getSelectedIndex()));
                assertTrue(fx(() -> scene.getFocusOwner() == scene.lookup("#reportTable")));
            }
        } finally {
            assertTrue(session.awaitShutdown());
        }
    }
}
