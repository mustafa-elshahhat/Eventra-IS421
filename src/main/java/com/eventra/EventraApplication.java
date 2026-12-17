package com.eventra;

import java.io.IOException;
import java.util.Locale;

import com.eventra.controller.Icon;
import com.eventra.controller.MainController;
import com.eventra.util.AppSession;
import com.eventra.util.Resources;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Screen;
import javafx.stage.Stage;

public final class EventraApplication extends Application {
    private MainController controller;
    private AppSession session;

    @Override
    public void start(Stage stage) throws IOException {
        String mode = System.getProperty("eventra.mode", "normal").toUpperCase(Locale.ROOT);
        session = new AppSession(AppSession.Mode.valueOf(mode));
        var loader = Resources.view("Main");
        Scene scene = new Scene(loader.load());
        controller = loader.getController();
        Resources.style(scene);
        stage.setTitle("Eventra");
        stage.getIcons().addAll(Icon.windowIcon(16), Icon.windowIcon(32), Icon.windowIcon(64));
        stage.setScene(scene);
        stage.setMinWidth(760);
        stage.setMinHeight(460);
        var bounds = Screen.getPrimary().getVisualBounds();
        stage.setWidth(Math.min(1366, bounds.getWidth()));
        stage.setHeight(Math.min(768, bounds.getHeight()));
        controller.start(session, scene);
        stage.setOnCloseRequest(e -> {
            if (!controller.canClose()) e.consume();
        });
        stage.show();
        stage.centerOnScreen();
    }

    @Override
    public void stop() {
        if (controller != null) {
            controller.stop();
        }
        if (session != null) {
            session.close();
        }
    }
}
