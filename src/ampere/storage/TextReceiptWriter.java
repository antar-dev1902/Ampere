package ampere.storage;

import ampere.session.Receipt;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;

/**
 * Exports one receipt as a plain UTF-8 text file (receipt-<sessionId>.txt),
 * and provides a producer-consumer ExportQueue for background receipt export.
 */
public class TextReceiptWriter {

    public record ExportResult(long sessionId, Path path, String errorMessage) {}

    private final Path directory;

    public TextReceiptWriter(Path directory) {
        if (directory == null) {
            throw new IllegalArgumentException("Output directory is required.");
        }
        this.directory = directory;
    }

    // Writes the receipt summary to receipt-<sessionId>.txt and returns the file path
    public Path write(Receipt receipt) throws IOException {
        if (receipt == null) {
            throw new IllegalArgumentException("Receipt must not be null.");
        }

        Files.createDirectories(directory);
        Path target = directory.resolve("receipt-" + receipt.getSessionId() + ".txt");

        try (BufferedWriter writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            writer.write(receipt.summary());
            writer.newLine();
        }
        return target;
    }

    /**
     * Producer-consumer queue that exports submitted receipts on one background worker thread.
     */
    public static final class ExportQueue {

        private final TextReceiptWriter writer;
        private final Object monitor = new Object();
        private final Queue<Receipt> jobs = new ArrayDeque<>();
        private final List<ExportResult> results = new ArrayList<>();

        private boolean started = false;
        private boolean accepting = false;
        private boolean closed = false;
        private Thread worker;

        public ExportQueue(TextReceiptWriter writer) {
            if (writer == null) {
                throw new IllegalArgumentException("TextReceiptWriter is required.");
            }
            this.writer = writer;
        }

        // Starts the single background consumer thread once
        public void start() {
            Thread threadToStart;
            synchronized (monitor) {
                if (started || closed) {
                    throw new IllegalStateException("ExportQueue has already been started or closed.");
                }
                started = true;
                accepting = true;
                worker = new Thread(new ExportWorker(), "ampere-export-worker");
                threadToStart = worker;
            }
            threadToStart.start();
        }

        // Producer method: adds a completed receipt and wakes the worker
        public void submit(Receipt receipt) {
            if (receipt == null) {
                throw new IllegalArgumentException("Receipt must not be null.");
            }
            synchronized (monitor) {
                if (!started || !accepting) {
                    throw new IllegalStateException("ExportQueue is not accepting jobs.");
                }
                jobs.add(receipt);
                monitor.notifyAll();
            }
        }

        // Returns a copy of completed export results and clears only those returned results
        public List<ExportResult> drainResults() {
            synchronized (monitor) {
                if (results.isEmpty()) {
                    return Collections.emptyList();
                }
                List<ExportResult> copy = Collections.unmodifiableList(new ArrayList<>(results));
                results.clear();
                return copy;
            }
        }

        // Stops admission, wakes an idle worker, and waits for all accepted jobs to finish
        public void closeAndJoin() throws InterruptedException {
            Thread threadToJoin;
            synchronized (monitor) {
                if (!started) {
                    accepting = false;
                    closed = true;
                    return;
                }
                accepting = false;
                closed = true;
                monitor.notifyAll();
                threadToJoin = worker;
            }
            if (threadToJoin != null) {
                threadToJoin.join();
            }
        }

        private final class ExportWorker implements Runnable {

            @Override
            public void run() {
                while (true) {
                    Receipt job;
                    synchronized (monitor) {
                        while (jobs.isEmpty() && accepting) {
                            try {
                                monitor.wait();
                            } catch (InterruptedException ignored) {
                                // Finish accepted jobs cleanly; loop rechecks condition.
                            }
                        }
                        if (jobs.isEmpty() && !accepting) {
                            return;
                        }
                        job = jobs.remove();
                    }

                    // Run file I/O outside the queue monitor
                    ExportResult result;
                    try {
                        Path writtenPath = writer.write(job);
                        result = new ExportResult(job.getSessionId(), writtenPath, null);
                    } catch (IOException | RuntimeException error) {
                        String message = error.getMessage();
                        if (message == null || message.trim().isEmpty()) {
                            message = error.getClass().getSimpleName();
                        }
                        result = new ExportResult(job.getSessionId(), null, message);
                    }

                    synchronized (monitor) {
                        results.add(result);
                    }
                }
            }
        }
    }
}
