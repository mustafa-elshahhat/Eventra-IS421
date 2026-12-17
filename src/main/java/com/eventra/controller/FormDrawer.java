package com.eventra.controller;

import java.util.function.Consumer;
import com.eventra.util.AppSession;

/** Shared lifecycle for a form hosted over the application shell. */
interface FormDrawer {
    void start(AppSession session, Long id, Consumer<Boolean> finish);
    void requestClose(Runnable leave);
}
