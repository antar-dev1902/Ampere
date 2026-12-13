package ampere.app;

import ampere.session.Receipt;
import ampere.station.ChargingStation;
import ampere.storage.BinarySessionBackup;
import ampere.storage.CsvSessionStore;
import ampere.storage.TextReceiptWriter;
import ampere.thread.StationMonitor;
import ampere.vehicle.VehicleRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Scanner;

/**
 * Entry point for the Ampere EV Charging Station Management and Billing System (CE-IV).
 */
public final class AmpereApp {

    private AmpereApp() {
    }

    public static void main(String[] args) {
        Path csvPath = Path.of("data", "sessions.csv");
        Path backupPath = Path.of("data", "sessions.bin");
        Path receiptsDir = Path.of("data", "receipts");

        CsvSessionStore csvStore = new CsvSessionStore(csvPath);
        BinarySessionBackup binaryBackup = new BinarySessionBackup(backupPath);
        ChargingStation station = new ChargingStation();
        VehicleRegistry registry = new VehicleRegistry();

        try {
            List<Receipt> loaded = csvStore.load();
            station.restoreHistory(loaded);
            if (!loaded.isEmpty()) {
                System.out.println("Loaded " + loaded.size() + " completed receipt(s) from " + csvPath);
            }
        } catch (IOException | IllegalArgumentException exception) {
            System.out.println("Failed to load " + csvPath + ": " + exception.getMessage());
            System.out.println("Fix or remove the malformed file before restarting.");
            return;
        }

        StationMonitor monitor = new StationMonitor(station);
        TextReceiptWriter.ExportQueue exportQueue =
                new TextReceiptWriter.ExportQueue(new TextReceiptWriter(receiptsDir));
        exportQueue.start();

        System.out.println("Ampere EV Charging Station Management System (CE-IV)");
        System.out.println("Note: Vehicle registrations are in memory for this run; re-register after restart.");

        ConsoleMenu menu = null;
        try (Scanner scanner = new Scanner(System.in)) {
            ConsoleInput input = new ConsoleInput(scanner);
            menu = new ConsoleMenu(input, registry, station, monitor, csvStore, binaryBackup, exportQueue);
            monitor.start();
            menu.run();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.out.println("Session interrupted.");
        } finally {
            station.stopAccepting();
            try {
                station.awaitIdle();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                System.out.println("Interrupted while draining active charging work.");
            }

            try {
                monitor.stopAndJoin();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                System.out.println("Interrupted while stopping the station monitor.");
            }

            try {
                exportQueue.closeAndJoin();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                System.out.println("Interrupted while waiting for background exports.");
            }

            List<TextReceiptWriter.ExportResult> remaining = exportQueue.drainResults();
            if (menu != null) {
                menu.printExportResults(remaining, false);
            } else {
                for (TextReceiptWriter.ExportResult result : remaining) {
                    if (result.errorMessage() == null && result.path() != null) {
                        System.out.println("Exported receipt #" + result.sessionId() + " to " + result.path());
                    } else {
                        System.out.println("Export failed for receipt #" + result.sessionId()
                                + ": " + result.errorMessage());
                    }
                }
            }

            try {
                csvStore.save(station.getHistory());
            } catch (IOException exception) {
                System.out.println("Failed to save CSV history on exit: " + exception.getMessage());
            }
        }
    }
}
