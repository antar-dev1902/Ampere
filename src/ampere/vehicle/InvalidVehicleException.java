package ampere.vehicle;

/**
 * Checked exception thrown when vehicle registration details are invalid.
 */
public class InvalidVehicleException extends Exception {

    private static final long serialVersionUID = 1L;

    public InvalidVehicleException(String message) {
        super(message);
    }
}
