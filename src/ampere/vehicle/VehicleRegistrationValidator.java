package ampere.vehicle;

import ampere.charger.Charger;
import java.util.Locale;
import java.util.Set;

/**
 * Normalizes and validates vehicle registration details.
 */
public final class VehicleRegistrationValidator {

    private VehicleRegistrationValidator() {
    }

    public static String normalize(String registration) {
        if (registration == null) {
            return "";
        }
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < registration.length(); i++) {
            char ch = registration.charAt(i);
            if (!Character.isWhitespace(ch) && ch != '-') {
                cleaned.append(ch);
            }
        }
        return cleaned.toString().toUpperCase(Locale.ROOT);
    }

    public static void validateRegistrationNumber(String normalizedRegistration) throws InvalidVehicleException {
        if (normalizedRegistration == null) {
            throw new InvalidVehicleException("Invalid registration. Use 4-12 letters/digits (e.g. PB01AB1234).");
        }
        int length = normalizedRegistration.length();
        if (length < 4 || length > 12) {
            throw new InvalidVehicleException("Invalid registration. Use 4-12 letters/digits (e.g. PB01AB1234).");
        }
        for (int i = 0; i < length; i++) {
            char ch = normalizedRegistration.charAt(i);
            boolean isDigit = ch >= '0' && ch <= '9';
            boolean isLetter = ch >= 'A' && ch <= 'Z';
            if (!isDigit && !isLetter) {
                throw new InvalidVehicleException("Invalid registration. Use 4-12 letters/digits (e.g. PB01AB1234).");
            }
        }
    }

    public static void validate(String driverName,
                                String normalizedRegistration,
                                Set<Charger.Type> supportedTypes,
                                int capacityKwh) throws InvalidVehicleException {
        if (driverName == null || driverName.trim().isEmpty()) {
            throw new InvalidVehicleException("Driver name must not be blank.");
        }
        String trimmed = driverName.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                throw new InvalidVehicleException("Driver name must not contain control characters.");
            }
        }

        validateRegistrationNumber(normalizedRegistration);

        if (supportedTypes == null || supportedTypes.isEmpty()) {
            throw new InvalidVehicleException("At least one supported charger type is required.");
        }
        for (Charger.Type type : supportedTypes) {
            if (type == null) {
                throw new InvalidVehicleException("Supported charger type must not be null.");
            }
        }
        if (capacityKwh <= 0) {
            throw new InvalidVehicleException("Battery capacity must be positive.");
        }
    }
}
