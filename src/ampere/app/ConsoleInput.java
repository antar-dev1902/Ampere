package ampere.app;

import ampere.charger.Charger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Scanner;
import java.util.Set;

/**
 * Reusable console input helper with reprompting and EOF tracking.
 */
public class ConsoleInput {

    private final Scanner scanner;
    private boolean cancelled;

    public ConsoleInput(Scanner scanner) {
        if (scanner == null) {
            throw new IllegalArgumentException("Scanner is required.");
        }
        this.scanner = scanner;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public String readLine() {
        if (!scanner.hasNextLine()) {
            return null;
        }
        return scanner.nextLine();
    }

    // A blank filter means "all". Back or end of input cancels the whole form.
    public String readField() {
        String line = readLine();
        cancelled = line == null || line.trim().equalsIgnoreCase("back");
        if (cancelled) {
            return null;
        }
        return line;
    }

    public String promptNonBlank(String prompt) {
        while (true) {
            System.out.print(prompt);
            String line = readField();
            if (line == null) {
                return null;
            }
            if (!line.trim().isEmpty()) {
                return line.trim();
            }
            System.out.println("Input must not be blank.");
        }
    }

    public String promptOptionalText(String prompt) {
        System.out.print(prompt);
        String line = readField();
        if (line == null) {
            return null;
        }
        return line.trim();
    }

    public String promptDriverName() {
        while (true) {
            System.out.print("Driver name: ");
            String line = readField();
            if (line == null) {
                return null;
            }
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !hasControlChars(trimmed)) {
                return trimmed;
            }
            System.out.println("Driver name must not be blank or contain control characters.");
        }
    }

    public Integer promptInt(String prompt) {
        while (true) {
            System.out.print(prompt);
            String line = readField();
            if (line == null) {
                return null;
            }
            try {
                return Integer.parseInt(line.trim());
            } catch (NumberFormatException exception) {
                System.out.println("Invalid number. Enter a whole integer.");
            }
        }
    }

    public Integer promptPositiveInt(String prompt) {
        while (true) {
            Integer value = promptInt(prompt);
            if (value == null) {
                return null;
            }
            if (value > 0) {
                return value;
            }
            System.out.println("Value must be a positive whole number.");
        }
    }

    public Long promptPositiveLong(String prompt) {
        while (true) {
            System.out.print(prompt);
            String line = readField();
            if (line == null) {
                return null;
            }
            try {
                long value = Long.parseLong(line.trim());
                if (value > 0) {
                    return value;
                }
                System.out.println("Value must be a positive whole number.");
            } catch (NumberFormatException exception) {
                System.out.println("Invalid number. Enter a whole integer.");
            }
        }
    }

    public Set<Charger.Type> promptSupportedTypes() {
        while (true) {
            System.out.print("Supported charger type (AC, DC, or BOTH): ");
            String line = readField();
            if (line == null) {
                return null;
            }
            String normalized = line.trim().toUpperCase(Locale.ROOT);
            Set<Charger.Type> types = new HashSet<>();
            if ("AC".equals(normalized)) {
                types.add(Charger.Type.AC);
                return types;
            } else if ("DC".equals(normalized)) {
                types.add(Charger.Type.DC);
                return types;
            } else if ("BOTH".equals(normalized)) {
                types.add(Charger.Type.AC);
                types.add(Charger.Type.DC);
                return types;
            }
            System.out.println("Invalid charger option. Enter AC, DC, or BOTH.");
        }
    }

    public Charger.Type promptChargerType() {
        while (true) {
            System.out.print("Charger type (AC or DC): ");
            String line = readField();
            if (line == null) {
                return null;
            }
            String normalized = line.trim().toUpperCase(Locale.ROOT);
            if ("AC".equals(normalized)) {
                return Charger.Type.AC;
            } else if ("DC".equals(normalized)) {
                return Charger.Type.DC;
            }
            System.out.println("Invalid charger type. Enter AC or DC.");
        }
    }

    public Charger.Type promptOptionalChargerType() {
        while (true) {
            System.out.print("Charger type filter (AC, DC, or Enter for all): ");
            String line = readField();
            if (line == null) {
                return null;
            }
            String normalized = line.trim().toUpperCase(Locale.ROOT);
            if (normalized.isEmpty()) {
                return null;
            }
            if ("AC".equals(normalized)) {
                return Charger.Type.AC;
            } else if ("DC".equals(normalized)) {
                return Charger.Type.DC;
            }
            System.out.println("Invalid charger type. Enter AC, DC, or press Enter.");
        }
    }

    public LocalDate promptOptionalDate() {
        while (true) {
            System.out.print("Finish date filter (yyyy-MM-dd, or Enter for all): ");
            String line = readField();
            if (line == null) {
                return null;
            }
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return LocalDate.parse(trimmed);
            } catch (DateTimeParseException exception) {
                System.out.println("Invalid date. Use yyyy-MM-dd (e.g. 2026-12-13).");
            }
        }
    }

    private static boolean hasControlChars(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
