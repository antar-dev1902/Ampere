package ampere.billing;

import ampere.charger.Charger;
import ampere.request.ChargingRequest;

/**
 * Helper class for charging tick speed, energy step per tick, and battery percentage.
 */
public final class SimulatedEnergyMeter {

    public static final int TICK_MILLIS = 350;

    private SimulatedEnergyMeter() {
    }

    // Normal speed is 1 kWh per tick for AC or 3 for DC.
    public static int nextIncrement(ChargingRequest request, int deliveredKwh) {
        if (request == null) {
            throw new IllegalArgumentException("Charging request is required.");
        }
        if (deliveredKwh < 0 || deliveredKwh > request.getRequestedKwh()) {
            throw new IllegalArgumentException("Delivered energy is out of range.");
        }

        int remaining = request.getRequestedKwh() - deliveredKwh;
        if (remaining == 0) {
            return 0;
        }

        int step;
        if (request.getType() == Charger.Type.DC) {
            step = 3;
        } else {
            step = 1;
        }

        // A big request advances by one percent each tick (100 x 350 ms = 35 seconds).
        int requested = request.getRequestedKwh();
        if (requested > step * 100) {
            int percent = (int) (100L * deliveredKwh / requested);
            int target = (int) Math.ceil(requested * (percent + 1L) / 100.0);
            return target - deliveredKwh;
        }
        return Math.min(step, remaining);
    }

    // Calculates battery % = floor(100 * (starting + delivered) / capacity)
    public static int batteryPercent(ChargingRequest request, int deliveredKwh) {
        if (request == null) {
            throw new IllegalArgumentException("Charging request is required.");
        }
        if (deliveredKwh < 0 || deliveredKwh > request.getRequestedKwh()) {
            throw new IllegalArgumentException("Delivered energy is out of range.");
        }

        long currentEnergy = (long) request.getStartingKwh() + deliveredKwh;
        long capacity = request.getVehicle().getCapacityKwh();
        return (int) ((100L * currentEnergy) / capacity);
    }
}
