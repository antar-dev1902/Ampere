package ampere.app;

import ampere.session.Receipt;
import ampere.station.ChargingStation;
import ampere.storage.Database;
import ampere.storage.ReceiptExporter;
import ampere.storage.SessionStore;
import ampere.thread.StationMonitor;
import ampere.vehicle.VehicleRegistry;
import java.sql.SQLException;
import java.util.List;
import java.util.Scanner;

/**
 * Entry point for the Ampere EV Charging Station Management and Billing System (CE-IV).
 */
public final class AmpereApp {

    private AmpereApp() {
    }

    public static void main(String[] args) {
        SessionStore sessionStore = new SessionStore(Database.SESSIONS_TABLE);
        SessionStore backupStore = new SessionStore(Database.BACKUP_TABLE);
        ChargingStation station = new ChargingStation(Database::nextSessionId);
        VehicleRegistry registry = new VehicleRegistry();

        try {
            Database.createTables();
            List<Receipt> loaded = sessionStore.load();
            station.restoreHistory(loaded);
            if (!loaded.isEmpty()) {
                System.out.println("Loaded " + loaded.size() + " completed receipt(s) from the database.");
            }
        } catch (SQLException | IllegalArgumentException exception) {
            System.out.println("Failed to load from the database: " + exception.getMessage());
            System.out.println("Check MySQL and the JDBC driver. Use the VS Code terminal or set AMPERE_DB_PASSWORD.");
            return;
        }

        StationMonitor monitor = new StationMonitor(station);
        ReceiptExporter.ExportQueue exportQueue =
                new ReceiptExporter.ExportQueue(new ReceiptExporter());
        exportQueue.start();

        System.out.println("Ampere EV Charging Station Management System (CE-IV)");
        System.out.println("Note: Vehicle registrations are in memory for this run; re-register after restart.");

        ConsoleMenu menu = null;
        try (Scanner scanner = new Scanner(System.in)) {
            ConsoleInput input = new ConsoleInput(scanner);
            menu = new ConsoleMenu(input, registry, station, monitor, sessionStore, backupStore, exportQueue);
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

            List<ReceiptExporter.ExportResult> remaining = exportQueue.drainResults();
            if (menu != null) {
                menu.printExportResults(remaining, false);
            } else {
                for (ReceiptExporter.ExportResult result : remaining) {
                    if (result.errorMessage() == null && result.location() != null) {
                        System.out.println("Exported receipt #" + result.sessionId() + " to " + result.location());
                    } else {
                        System.out.println("Export failed for receipt #" + result.sessionId()
                                + ": " + result.errorMessage());
                    }
                }
            }

            try {
                sessionStore.save(station.getHistory());
            } catch (SQLException exception) {
                System.out.println("Failed to save history to the database on exit: " + exception.getMessage());
            }
        }
    }
}
