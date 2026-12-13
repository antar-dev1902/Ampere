package ampere.app;

import ampere.billing.SessionReportService;
import ampere.charger.Charger;
import ampere.request.ChargingRequest;
import ampere.session.Receipt;
import ampere.station.ChargingStation;
import ampere.storage.BinarySessionBackup;
import ampere.storage.CsvSessionStore;
import ampere.storage.TextReceiptWriter;
import ampere.thread.StationMonitor;
import ampere.vehicle.DuplicateVehicleException;
import ampere.vehicle.InvalidVehicleException;
import ampere.vehicle.Vehicle;
import ampere.vehicle.VehicleRegistrationValidator;
import ampere.vehicle.VehicleRegistry;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Console menu for the final CE-IV Ampere application.
 */
public class ConsoleMenu {

    private static final int REPORT_PAGE_SIZE = 10;

    private final ConsoleInput input;
    private final VehicleRegistry registry;
    private final ChargingStation station;
    private final StationMonitor monitor;
    private final CsvSessionStore csvStore;
    private final BinarySessionBackup binaryBackup;
    private final TextReceiptWriter.ExportQueue exportQueue;
    private final Set<Long> exportedSessionIds = new HashSet<>();

    public ConsoleMenu(ConsoleInput input,
                       VehicleRegistry registry,
                       ChargingStation station,
                       StationMonitor monitor,
                       CsvSessionStore csvStore,
                       BinarySessionBackup binaryBackup,
                       TextReceiptWriter.ExportQueue exportQueue) {
        if (input == null || registry == null || station == null || monitor == null
                || csvStore == null || binaryBackup == null || exportQueue == null) {
            throw new IllegalArgumentException("All menu dependencies are required.");
        }
        this.input = input;
        this.registry = registry;
        this.station = station;
        this.monitor = monitor;
        this.csvStore = csvStore;
        this.binaryBackup = binaryBackup;
        this.exportQueue = exportQueue;
    }

    public void run() throws InterruptedException {
        while (true) {
            printMenu();
            String choice = input.readLine();
            if (choice == null) {
                System.out.println("End of input. Draining accepted work...");
                return;
            }

            String trimmed = choice.trim();
            if ("1".equals(trimmed)) {
                handleRegister();
            } else if ("2".equals(trimmed)) {
                System.out.println(station.describeState());
            } else if ("3".equals(trimmed)) {
                handleRequest();
            } else if ("4".equals(trimmed)) {
                System.out.println(station.describeState());
            } else if ("5".equals(trimmed)) {
                printReceipts(station.getHistory(), "No completed sessions yet.");
            } else if ("6".equals(trimmed)) {
                station.awaitIdle();
                System.out.println("Station is idle.");
            } else if ("7".equals(trimmed)) {
                handleCancel();
            } else if ("8".equals(trimmed)) {
                SessionReportService reports = new SessionReportService(station.getHistory());
                printReceipts(reports.byCost(), "No completed sessions yet.");
            } else if ("9".equals(trimmed)) {
                handleTotals();
            } else if ("10".equals(trimmed)) {
                handleQueueExport();
            } else if ("11".equals(trimmed)) {
                handleSaveCsv();
            } else if ("12".equals(trimmed)) {
                handleSaveBackup();
            } else if ("13".equals(trimmed)) {
                handleRestoreBackup();
            } else if ("14".equals(trimmed)) {
                handleFilterByRegistration();
            } else if ("15".equals(trimmed)) {
                System.out.println("Latest monitor sample:");
                System.out.println(monitor.latest().format());
            } else if ("16".equals(trimmed)) {
                handleExpandedReports();
            } else if ("17".equals(trimmed)) {
                printExportResults(exportQueue.drainResults(), true);
            } else if ("0".equals(trimmed)) {
                System.out.println("Exiting. Draining accepted work...");
                return;
            } else {
                System.out.println("Invalid choice. Enter 0 to 17.");
            }
        }
    }

    private void printMenu() {
        System.out.println();
        System.out.println("--- Ampere Menu ---");
        System.out.println("1  Register");
        System.out.println("2  Bays");
        System.out.println("3  Request");
        System.out.println("4  Active and waiting");
        System.out.println("5  History");
        System.out.println("6  Wait until idle");
        System.out.println("7  Cancel session");
        System.out.println("8  Sort by cost");
        System.out.println("9  Totals and daily summary");
        System.out.println("10 Export receipt (queue)");
        System.out.println("11 Save CSV");
        System.out.println("12 Write binary backup");
        System.out.println("13 Restore binary backup");
        System.out.println("14 Filter history by registration");
        System.out.println("15 Monitor sample");
        System.out.println("16 Expanded reports");
        System.out.println("17 Export results");
        System.out.println("0  Exit");
        System.out.print("Choice: ");
    }

    private void handleRegister() {
        String driverName = input.promptDriverName();
        if (driverName == null) {
            return;
        }

        String registration = promptValidRegistration();
        if (registration == null) {
            return;
        }

        Set<Charger.Type> supportedTypes = input.promptSupportedTypes();
        if (supportedTypes == null) {
            return;
        }

        Integer capacity = input.promptPositiveInt("Battery capacity (kWh): ");
        if (capacity == null) {
            return;
        }

        try {
            Vehicle vehicle = registry.register(driverName, registration, supportedTypes, capacity);
            System.out.println("Registered " + vehicle.getRegistration());
        } catch (InvalidVehicleException | DuplicateVehicleException exception) {
            System.out.println("Registration rejected: " + exception.getMessage());
        }
    }

    private void handleRequest() {
        String rawRegistration = input.promptNonBlank("Registration: ");
        if (rawRegistration == null) {
            return;
        }

        Vehicle vehicle;
        try {
            vehicle = registry.find(rawRegistration);
        } catch (InvalidVehicleException exception) {
            System.out.println("Invalid registration: " + exception.getMessage());
            return;
        }

        if (vehicle == null) {
            System.out.println("Vehicle not found. Please register it first.");
            return;
        }

        Charger.Type type = input.promptChargerType();
        if (type == null) {
            return;
        }

        Integer startingKwh = input.promptInt("Starting energy (kWh): ");
        if (startingKwh == null) {
            return;
        }

        Integer requestedKwh = input.promptInt("Additional energy (kWh): ");
        if (requestedKwh == null) {
            return;
        }

        try {
            ChargingRequest request = new ChargingRequest(
                    vehicle, type, startingKwh, requestedKwh, LocalDateTime.now());
            ChargingStation.Submission submission = station.submit(request);
            if (submission.started()) {
                System.out.println("Started session #" + submission.sessionId()
                        + " on bay " + submission.bayId()
                        + " for " + vehicle.getRegistration());
            } else {
                System.out.println("Queued request for " + vehicle.getRegistration());
            }
        } catch (IllegalArgumentException | IllegalStateException exception) {
            System.out.println("Request rejected: " + exception.getMessage());
        }
    }

    private void handleCancel() {
        Long sessionId = input.promptPositiveLong("Session ID to cancel: ");
        if (sessionId == null) {
            return;
        }
        if (station.cancel(sessionId)) {
            System.out.println("Cancellation requested for session #" + sessionId);
        } else {
            System.out.println("Session #" + sessionId + " is not active or already cancelling.");
        }
    }

    private void handleTotals() {
        SessionReportService reports = new SessionReportService(station.getHistory());
        SessionReportService.Totals totals = reports.totals();
        System.out.println("Overall: " + totals.count() + " sessions, "
                + totals.energyKwh() + " kWh, " + totals.revenueRupees() + " Rs");

        Map<LocalDate, SessionReportService.Totals> byDate = reports.totalsByDate();
        if (byDate.isEmpty()) {
            System.out.println("Daily breakdown: None");
            return;
        }
        System.out.println("Daily breakdown:");
        for (Map.Entry<LocalDate, SessionReportService.Totals> entry : byDate.entrySet()) {
            SessionReportService.Totals day = entry.getValue();
            System.out.println("  " + entry.getKey() + ": " + day.count() + " sessions, "
                    + day.energyKwh() + " kWh, " + day.revenueRupees() + " Rs");
        }
    }

    private void handleQueueExport() {
        Long sessionId = input.promptPositiveLong("Session ID to export: ");
        if (sessionId == null) {
            return;
        }
        SessionReportService reports = new SessionReportService(station.getHistory());
        Optional<Receipt> match = reports.find(sessionId);
        if (match.isEmpty()) {
            System.out.println("No completed receipt found for session #" + sessionId);
            return;
        }
        try {
            exportQueue.submit(match.get());
            System.out.println("Export queued");
        } catch (IllegalStateException exception) {
            System.out.println("Export queue unavailable: " + exception.getMessage());
        }
    }

    private void handleSaveCsv() {
        try {
            csvStore.save(station.getHistory());
            System.out.println("Saved history to CSV.");
        } catch (IOException exception) {
            System.out.println("CSV save failed: " + exception.getMessage());
        }
    }

    private void handleSaveBackup() {
        try {
            binaryBackup.save(station.getHistory());
            System.out.println("Saved binary backup.");
        } catch (IOException exception) {
            System.out.println("Binary backup failed: " + exception.getMessage());
        }
    }

    private void handleRestoreBackup() {
        try {
            List<Receipt> loaded = binaryBackup.load();
            station.restoreHistory(loaded);
            System.out.println("Restored " + loaded.size() + " receipts from binary backup.");
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            System.out.println("Restore failed: " + exception.getMessage());
        }
    }

    private void handleFilterByRegistration() {
        String raw = input.promptNonBlank("Registration to filter: ");
        if (raw == null) {
            return;
        }
        try {
            String normalized = VehicleRegistrationValidator.normalize(raw);
            VehicleRegistrationValidator.validateRegistrationNumber(normalized);
            SessionReportService reports = new SessionReportService(station.getHistory());
            printReceipts(reports.forRegistration(normalized), "No receipts found for " + normalized + ".");
        } catch (InvalidVehicleException exception) {
            System.out.println("Invalid registration: " + exception.getMessage());
        }
    }

    private void handleExpandedReports() {
        while (true) {
            System.out.println();
            System.out.println("--- Expanded Reports ---");
            System.out.println("1 Paged search");
            System.out.println("2 Unique registrations");
            System.out.println("3 Top 5 by cost");
            System.out.println("0 Back");
            System.out.print("Report choice: ");

            String choice = input.readLine();
            if (choice == null) {
                return;
            }
            String trimmed = choice.trim();
            if ("1".equals(trimmed)) {
                handlePagedSearch();
            } else if ("2".equals(trimmed)) {
                SessionReportService reports = new SessionReportService(station.getHistory());
                List<String> regs = reports.uniqueRegistrations();
                if (regs.isEmpty()) {
                    System.out.println("No completed registrations yet.");
                } else {
                    System.out.println("Unique registrations (" + regs.size() + "):");
                    for (String reg : regs) {
                        System.out.println("  " + reg);
                    }
                }
            } else if ("3".equals(trimmed)) {
                SessionReportService reports = new SessionReportService(station.getHistory());
                printReceipts(reports.topByCost(5), "No completed sessions yet.");
            } else if ("0".equals(trimmed)) {
                return;
            } else {
                System.out.println("Invalid choice. Enter 0 to 3.");
            }
        }
    }

    private void handlePagedSearch() {
        String regInput = input.promptOptionalText("Registration filter (or Enter for all): ");
        if (regInput == null) {
            return;
        }
        String regFilter = null;
        if (!regInput.isEmpty()) {
            try {
                String normalized = VehicleRegistrationValidator.normalize(regInput);
                VehicleRegistrationValidator.validateRegistrationNumber(normalized);
                regFilter = normalized;
            } catch (InvalidVehicleException exception) {
                System.out.println("Invalid registration: " + exception.getMessage());
                return;
            }
        }

        LocalDate dateFilter = input.promptOptionalDate();
        if (input.isEof()) {
            return;
        }

        Charger.Type typeFilter = input.promptOptionalChargerType();
        if (input.isEof()) {
            return;
        }

        Integer page = input.promptPositiveInt("Page number (starts at 1): ");
        if (page == null) {
            return;
        }

        SessionReportService reports = new SessionReportService(station.getHistory());
        List<Receipt> pageResults = reports.search(regFilter, dateFilter, typeFilter, page, REPORT_PAGE_SIZE);
        System.out.println("Search results — Page " + page + " (page size " + REPORT_PAGE_SIZE + "):");
        printReceipts(pageResults, "No matching receipts on page " + page + ".");
    }

    public void printExportResults(List<TextReceiptWriter.ExportResult> results, boolean notifyEmpty) {
        if (results.isEmpty()) {
            if (notifyEmpty) {
                System.out.println("No completed export results yet.");
            }
            return;
        }
        for (TextReceiptWriter.ExportResult result : results) {
            if (result.errorMessage() == null && result.path() != null) {
                exportedSessionIds.add(result.sessionId());
                System.out.println("Exported receipt #" + result.sessionId() + " to " + result.path());
            } else {
                System.out.println("Export failed for receipt #" + result.sessionId()
                        + ": " + result.errorMessage());
            }
        }
    }

    private String promptValidRegistration() {
        while (true) {
            System.out.print("Registration (e.g. PB01AB1234): ");
            String line = input.readLine();
            if (line == null) {
                return null;
            }
            try {
                String normalized = VehicleRegistrationValidator.normalize(line);
                VehicleRegistrationValidator.validateRegistrationNumber(normalized);
                return line;
            } catch (InvalidVehicleException exception) {
                System.out.println(exception.getMessage());
            }
        }
    }

    private void printReceipts(List<Receipt> receipts, String emptyMessage) {
        if (receipts.isEmpty()) {
            System.out.println(emptyMessage);
            return;
        }
        Iterator<Receipt> iterator = receipts.iterator();
        while (iterator.hasNext()) {
            Receipt receipt = iterator.next();
            System.out.println(receipt.summary());
            if (exportedSessionIds.contains(receipt.getSessionId())) {
                System.out.println("  [Exported]");
            }
            System.out.println();
        }
    }
}
