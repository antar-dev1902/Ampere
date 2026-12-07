package ampere.billing;

import ampere.charger.Charger;
import ampere.session.ChargingSession;
import ampere.session.Receipt;
import java.time.LocalDateTime;

/**
 * Decides the charging rate per kWh and creates the final Receipt.
 */
public class BillingService {

    private static final int PEAK_START_HOUR = 18; // 6:00 PM
    private static final int PEAK_END_HOUR = 22;   // 10:00 PM
    private static final int PEAK_EXTRA_RUPEES = 3;

    public BillingService() {
    }

    // Returns base rate, or base rate + 3 Rs/kWh during peak hours (18:00 to 21:59)
    public int rateAt(Charger charger, LocalDateTime startedAt) {
        if (charger == null || startedAt == null) {
            throw new IllegalArgumentException("Charger and start time are required.");
        }
        int rate = charger.getRatePerKwh();
        int hour = startedAt.getHour();
        if (hour >= PEAK_START_HOUR && hour < PEAK_END_HOUR) {
            rate = rate + PEAK_EXTRA_RUPEES;
        }
        return rate;
    }

    // Creates a Receipt using the rate that was fixed when the session started
    public Receipt complete(ChargingSession session, LocalDateTime completedAt) {
        if (session == null || completedAt == null) {
            throw new IllegalArgumentException("Session and completion time are required.");
        }
        int delivered = session.getDeliveredKwh();
        int rate = session.getRatePerKwh();
        long total = (long) delivered * rate;

        return new Receipt(
                session.getId(),
                session.getRequest().getVehicle().getRegistration(),
                session.getRequest().getVehicle().getDriverName(),
                session.getBay().getId(),
                session.getBay().getCharger().getType(),
                session.getStartedAt(),
                completedAt,
                delivered,
                rate,
                total);
    }
}
