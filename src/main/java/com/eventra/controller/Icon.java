package com.eventra.controller;

import com.eventra.util.Resources;

import javafx.scene.SnapshotParameters;
import javafx.scene.Group;
import javafx.scene.shape.Rectangle;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.transform.Scale;

/** Scalable 24-unit paths. The wordmark and window icon share the schedule mark. */
public final class Icon extends Region {
    private static final String MARK = "M0 1H21V6H0Z M0 9.5H21V14.5H0Z M0 18H15V23H0Z "
            + "M18 20.5a2.75 2.75 0 1 0 5.5 0a2.75 2.75 0 1 0 -5.5 0Z";
    private final SVGPath shape = new SVGPath();
    private final Scale scale = new Scale();
    private String name;

    public Icon() {
        getStyleClass().add("icon");
        setMinSize(USE_PREF_SIZE, USE_PREF_SIZE);
        setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
        shape.setManaged(false);
        shape.getTransforms().add(scale);
        getChildren().add(shape);
        setMouseTransparent(true);
    }

    public Icon(String name) {
        this();
        setName(name);
    }

    public void setName(String name) {
        this.name = name;
        shape.setContent("mark".equals(name) ? MARK : Resources.icon(name));
        shape.getStyleClass().setAll("mark".equals(name) ? "mark" : "outline");
    }

    public String getName() {
        return name;
    }

    @Override
    protected void layoutChildren() {
        double factor = Math.min(getWidth(), getHeight()) / 24;
        scale.setX(factor);
        scale.setY(factor);
    }

    public static Image windowIcon(int size) {
        Rectangle tile = new Rectangle(24, 24, Color.web("#0F766E"));
        tile.setArcWidth(5);
        tile.setArcHeight(5);
        SVGPath mark = new SVGPath();
        mark.setContent(MARK);
        mark.setFill(Color.WHITE);
        mark.getTransforms().add(new Scale(2.0 / 3, 2.0 / 3));
        mark.setTranslateX(4);
        mark.setTranslateY(4);
        var snapshot = new SnapshotParameters();
        snapshot.setFill(Color.TRANSPARENT);
        snapshot.setTransform(new Scale(size / 24.0, size / 24.0));
        Image rendered = new Group(tile, mark).snapshot(snapshot, null);
        // Copy to the byte-backed image format accepted by the native Windows stage.
        return new WritableImage(rendered.getPixelReader(), size, size);
    }
}
