package com.eventra.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.eventra.report.ReportData.Dashboard;
import com.eventra.service.ReportService;

/** One worker owns startup, reads, and final shutdown, in that order. */
public final class AppSession implements AutoCloseable {
    public enum Mode { NORMAL, DEMO, EMPTY }

    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("eventra-database").factory());
    private final Mode mode;
    private final Clock clock;
    private final ReportService reports;
    private Path temporary;
    private boolean ready;
    private volatile boolean closing;

    public AppSession(Mode mode) {
        this(mode, Clock.systemUTC());
    }

    AppSession(Mode mode, Clock clock) {
        this.mode = java.util.Objects.requireNonNull(mode);
        this.clock = java.util.Objects.requireNonNull(clock);
        reports = new ReportService(clock);
    }

    public Clock clock() {
        return clock;
    }

    public void submit(Runnable job) {
        worker.execute(job);
    }

    boolean awaitShutdown() throws InterruptedException {
        return worker.awaitTermination(15, TimeUnit.SECONDS);
    }

    Path previewDirectory() {
        return temporary;
    }

    public Dashboard dashboard() throws IOException {
        ensureReady();
        return reports.dashboard(4, 3);
    }

    public void ensureReady() throws IOException {
        if (!ready) {
            if (mode == Mode.NORMAL) {
                Database.initialize();
            } else {
                // Every attempt gets a fresh directory. Never seed a database supplied by the user.
                temporary = Files.createTempDirectory("eventra-preview-");
                try {
                    Database.initialize(temporary.resolve("preview.odb"));
                    if (mode == Mode.DEMO) {
                        DemoData.create(clock, () -> closing);
                    }
                } catch (RuntimeException failure) {
                    release();
                    throw failure;
                }
            }
            ready = true;
        }
    }

    private void release() {
        Database.shutdown();
        if (temporary != null) {
            try (var paths = Files.walk(temporary)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
                temporary = null;
            } catch (IOException ex) {
                System.err.println("Could not fully remove preview directory: " + ex.getMessage());
            }
        }
    }

    @Override
    public void close() {
        if (!closing) {
            closing = true;
            worker.execute(this::release);
            worker.shutdown();
        }
    }
}
