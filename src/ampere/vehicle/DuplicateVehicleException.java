package ampere.vehicle;

/**
 * Checked exception thrown when registering a vehicle that already exists.
 */
public class DuplicateVehicleException extends Exception {

    private static final long serialVersionUID = 1L;

    public DuplicateVehicleException(String message) {
        super(message);
    }
}
