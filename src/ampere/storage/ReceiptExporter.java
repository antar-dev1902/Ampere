package ampere.storage;

import ampere.session.Receipt;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;

/**
 * Exports one receipt's text summary into the receipt_exports table using JDBC,
 * and provides a producer-consumer ExportQueue for background receipt export.
 */
public class ReceiptExporter {

    public record ExportResult(long sessionId, String location, String errorMessage) {}

    // Saves the receipt summary (replacing an older export of the same session) and returns where it went
    public String write(Receipt receipt) throws SQLException {
        if (receipt == null) {
            throw new IllegalArgumentException("Receipt must not be null.");
        }

        try (Connection connection = Database.connect()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement delete = connection.prepareStatement(
                        "DELETE FROM " + Database.EXPORTS_TABLE + " WHERE session_id = ?")) {
                    delete.setLong(1, receipt.getSessionId());
                    delete.executeUpdate();
                }
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO " + Database.EXPORTS_TABLE
                                + " (session_id, summary, exported_at) VALUES (?, ?, ?)")) {
                    insert.setLong(1, receipt.getSessionId());
                    insert.setString(2, receipt.summary());
                    insert.setString(3, LocalDateTime.now().toString());
                    insert.executeUpdate();
                }
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
        return Database.EXPORTS_TABLE + " table (session_id=" + receipt.getSessionId() + ")";
    }

    /**
     * Producer-consumer queue that exports submitted receipts on one background worker thread.
     */
    public static final class ExportQueue {

        private final ReceiptExporter exporter;
        private final Object monitor = new Object();
        private final Queue<Receipt> jobs = new ArrayDeque<>();
        private final List<ExportResult> results = new ArrayList<>();

        private boolean started = false;
        private boolean accepting = false;
        private boolean closed = false;
        private Thread worker;

        public ExportQueue(ReceiptExporter exporter) {
            if (exporter == null) {
                throw new IllegalArgumentException("ReceiptExporter is required.");
            }
            this.exporter = exporter;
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

                    // Run database work outside the queue monitor
                    ExportResult result;
                    try {
                        String location = exporter.write(job);
                        result = new ExportResult(job.getSessionId(), location, null);
                    } catch (SQLException | RuntimeException error) {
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
