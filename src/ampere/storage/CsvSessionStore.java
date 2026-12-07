package ampere.storage;

import ampere.charger.Charger;
import ampere.session.Receipt;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Saves and loads completed receipts in a UTF-8 CSV file (data/sessions.csv).
 */
public class CsvSessionStore {

    private static final String HEADER =
            "sessionId,registration,driverName,bayId,type,startedAt,finishedAt,deliveredKwh,ratePerKwh,totalRupees";

    private final Path file;

    public CsvSessionStore(Path file) {
        if (file == null) {
            throw new IllegalArgumentException("CSV file path is required.");
        }
        this.file = file;
    }

    // Loads all receipts from the CSV file, or returns an empty list if file does not exist
    public List<Receipt> load() throws IOException {
        if (!Files.exists(file)) {
            return Collections.emptyList();
        }

        List<Receipt> loaded = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String firstLine = reader.readLine();
            if (firstLine == null || !HEADER.equals(firstLine)) {
                throw new IOException("Malformed CSV at line 1: invalid header.");
            }

            int lineNumber = 1;
            String line = reader.readLine();
            while (line != null) {
                lineNumber++;
                List<String> fields = splitCsvLine(line, lineNumber);
                if (fields.size() != 10) {
                    throw new IOException("Malformed CSV at line " + lineNumber
                            + ": expected 10 columns, found " + fields.size() + ".");
                }
                Receipt receipt = createReceipt(fields, lineNumber);
                loaded.add(receipt);
                line = reader.readLine();
            }
        }
        return Collections.unmodifiableList(loaded);
    }

    // Writes receipts to a temporary file first, then safely replaces the main CSV file
    public void save(List<Receipt> receipts) throws IOException {
        if (receipts == null) {
            throw new IllegalArgumentException("Receipts list must not be null.");
        }

        List<Receipt> copy = new ArrayList<>(receipts);
        Path folder = file.toAbsolutePath().getParent();
        if (folder != null) {
            Files.createDirectories(folder);
        }

        Path tempFile = Files.createTempFile(folder, "sessions-", ".tmp");
        try {
            try (BufferedWriter writer = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8)) {
                writer.write(HEADER);
                writer.newLine();
                for (Receipt receipt : copy) {
                    writer.write(toCsvLine(receipt));
                    writer.newLine();
                }
            }
            replaceFile(tempFile, file);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    // Moves the temp file to the final file; falls back if atomic move is unsupported
    static void replaceFile(Path tempFile, Path targetFile) throws IOException {
        try {
            Files.move(tempFile, targetFile,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // Converts 10 CSV text fields back into a Receipt object
    private static Receipt createReceipt(List<String> fields, int lineNumber) throws IOException {
        try {
            long sessionId = Long.parseLong(fields.get(0));
            String registration = fields.get(1);
            String driverName = fields.get(2);
            String bayId = fields.get(3);
            Charger.Type type = Charger.Type.valueOf(fields.get(4));
            LocalDateTime startedAt = LocalDateTime.parse(fields.get(5));
            LocalDateTime finishedAt = LocalDateTime.parse(fields.get(6));
            int deliveredKwh = Integer.parseInt(fields.get(7));
            int ratePerKwh = Integer.parseInt(fields.get(8));
            long totalRupees = Long.parseLong(fields.get(9));

            return new Receipt(sessionId, registration, driverName, bayId, type,
                    startedAt, finishedAt, deliveredKwh, ratePerKwh, totalRupees);
        } catch (RuntimeException e) {
            throw new IOException("Malformed CSV at line " + lineNumber + ": " + e.getMessage(), e);
        }
    }

    // Converts one Receipt into a comma-separated line
    private static String toCsvLine(Receipt receipt) {
        StringBuilder line = new StringBuilder();
        line.append(receipt.getSessionId()).append(",");
        line.append(escapeText(receipt.getRegistration())).append(",");
        line.append(escapeText(receipt.getDriverName())).append(",");
        line.append(escapeText(receipt.getBayId())).append(",");
        line.append(receipt.getType().name()).append(",");
        line.append(receipt.getStartedAt()).append(",");
        line.append(receipt.getFinishedAt()).append(",");
        line.append(receipt.getDeliveredKwh()).append(",");
        line.append(receipt.getRatePerKwh()).append(",");
        line.append(receipt.getTotalRupees());
        return line.toString();
    }

    // Wraps text in double quotes if it contains a comma or quote
    private static String escapeText(String value) {
        if (!value.contains(",") && !value.contains("\"")
                && !value.contains("\n") && !value.contains("\r")) {
            return value;
        }
        String doubledQuotes = value.replace("\"", "\"\"");
        return "\"" + doubledQuotes + "\"";
    }

    // Splits one CSV line into fields while respecting quotes and commas inside quotes
    private static List<String> splitCsvLine(String line, int lineNumber) throws IOException {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);

            if (inQuotes) {
                if (ch == '"') {
                    // "" inside quotes means one literal " character
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(ch);
                }
            } else {
                if (ch == ',') {
                    fields.add(current.toString());
                    current.setLength(0);
                } else if (ch == '"' && current.length() == 0) {
                    inQuotes = true;
                } else if (ch == '"') {
                    throw new IOException("Malformed CSV at line " + lineNumber + ": unexpected quote.");
                } else {
                    current.append(ch);
                }
            }
        }

        if (inQuotes) {
            throw new IOException("Malformed CSV at line " + lineNumber + ": unclosed quote.");
        }
        fields.add(current.toString());
        return fields;
    }
}
