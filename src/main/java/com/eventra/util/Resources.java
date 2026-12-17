package com.eventra.util;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.util.Objects;
import java.util.Properties;

import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.text.Font;

public final class Resources {
    private static final Properties ICONS = new Properties();

    static {
        try (var input = url("assets/icons/lucide.properties").openStream()) {
            ICONS.load(input);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private Resources() {
    }

    public static URL url(String path) {
        return Objects.requireNonNull(Resources.class.getResource("/" + path), path);
    }

    public static FXMLLoader view(String name) {
        return new FXMLLoader(url("view/" + name + ".fxml"));
    }

    public static String icon(String name) {
        return Objects.requireNonNull(ICONS.getProperty(name), name);
    }

    public static void style(Scene scene) {
        boolean loaded = true;
        for (String weight : new String[] { "Regular", "Medium", "SemiBold", "Bold" }) {
            try (var stream = Resources.class.getResourceAsStream("/assets/fonts/Inter-" + weight + ".ttf")) {
                if (stream == null || Font.loadFont(stream, 14) == null) {
                    loaded = false;
                }
            } catch (IOException unavailable) {
                loaded = false;
            }
        }
        if (!loaded) {
            scene.getRoot().getStyleClass().add("fallback");
        }
        scene.getStylesheets().addAll(url("css/meridian.css").toExternalForm(),
                url("css/management.css").toExternalForm(), url("css/event.css").toExternalForm(),
                url("css/attendees.css").toExternalForm(), url("css/registrations.css").toExternalForm(),
                url("css/catalog.css").toExternalForm(), url("css/reports.css").toExternalForm());
    }
}
