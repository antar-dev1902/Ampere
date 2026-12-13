package ampere.vehicle;

import ampere.charger.Charger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stores registered vehicles in insertion order using LinkedHashMap.
 */
public class VehicleRegistry {

    private final Map<String, Vehicle> vehicles = new LinkedHashMap<>();

    public VehicleRegistry() {
    }

    public Vehicle register(String driverName,
                            String registration,
                            Set<Charger.Type> supportedTypes,
                            int capacityKwh) throws InvalidVehicleException, DuplicateVehicleException {
        String normalized = VehicleRegistrationValidator.normalize(registration);
        VehicleRegistrationValidator.validate(driverName, normalized, supportedTypes, capacityKwh);

        if (vehicles.containsKey(normalized)) {
            throw new DuplicateVehicleException("Vehicle already registered: " + normalized);
        }

        Vehicle vehicle = new Vehicle(driverName.trim(), normalized, supportedTypes, capacityKwh);
        vehicles.put(normalized, vehicle);
        return vehicle;
    }

    public Vehicle find(String registration) throws InvalidVehicleException {
        String normalized = VehicleRegistrationValidator.normalize(registration);
        VehicleRegistrationValidator.validateRegistrationNumber(normalized);
        return vehicles.get(normalized);
    }

    public List<Vehicle> getVehicles() {
        return Collections.unmodifiableList(new ArrayList<>(vehicles.values()));
    }
}
