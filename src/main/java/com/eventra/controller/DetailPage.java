package com.eventra.controller;

import com.eventra.util.AppSession;
import javafx.scene.layout.StackPane;

interface DetailPage {
    void start(AppSession session, MainController main, long id, String origin);
    StackPane layer();
    void refresh();
    void stop();
}
