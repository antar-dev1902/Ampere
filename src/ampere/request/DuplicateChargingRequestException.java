package ampere.request;

/**
 * Checked exception thrown when a vehicle already has an active or waiting request.
 */
public class DuplicateChargingRequestException extends Exception {

    private static final long serialVersionUID = 1L;

    public DuplicateChargingRequestException(String message) {
        super(message);
    }
}
