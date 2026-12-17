package com.eventra.controller;

import java.io.IOException;
import java.util.Properties;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.layout.*;

public final class AboutController {
    @FXML private GridPane sections;
    @FXML private VBox supervision;
    @FXML private Label version;

    @FXML private void initialize() throws IOException {
        try (var input = getClass().getResourceAsStream("/version.properties")) {
            if (input != null) {
                var metadata = new Properties();
                metadata.load(input);
                String value = metadata.getProperty("version", "");
                if (!value.isBlank() && !value.contains("$")) version.setText("Version " + value);
            }
        }
        arrange(false);
        sections.widthProperty().addListener((obs, old, width) -> {
            if ((old.doubleValue() >= 900) != (width.doubleValue() >= 900)) arrange(width.doubleValue() >= 900);
        });
    }

    private void arrange(boolean wide) {
        var team = new ColumnConstraints();
        team.setPercentWidth(wide ? 64 : 100);
        sections.getColumnConstraints().setAll(team);
        if (wide) {
            var staff = new ColumnConstraints();
            staff.setPercentWidth(36);
            sections.getColumnConstraints().add(staff);
        }
        GridPane.setConstraints(supervision, wide ? 1 : 0, wide ? 0 : 1);
        GridPane.setValignment(supervision, javafx.geometry.VPos.TOP);
        supervision.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("beside"), wide);
    }
}
