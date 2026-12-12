package ampere.station;

import ampere.charger.ACCharger;
import ampere.charger.DCFastCharger;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public final class StationLayout {

    private StationLayout() {
        // The layouts are created by the static methods below.
    }

    public static ChargingBay[][] standardGrid() {
        return new ChargingBay[][] {
            {new ChargingBay("A1", new ACCharger()),
             new ChargingBay("A2", new ACCharger()),
             new ChargingBay("A3", new DCFastCharger())},
            {new ChargingBay("B1", new ACCharger()),
             new ChargingBay("B2", new ACCharger()),
             new ChargingBay("B3", new DCFastCharger())}
        };
    }

    public static ChargingBay[][] copyGrid(ChargingBay[][] source) {
        Objects.requireNonNull(source, "Bay layout is required.");
        if (source.length == 0) {
            throw new IllegalArgumentException("The layout must have at least one bay.");
        }

        ChargingBay[][] copy = new ChargingBay[source.length][];
        Set<String> bayIds = new HashSet<>();
        for (int rowIndex = 0; rowIndex < source.length; rowIndex++) {
            ChargingBay[] row = source[rowIndex];
            if (row == null || row.length == 0) {
                throw new IllegalArgumentException("Each layout row must contain bays.");
            }

            // Copy each row so changes to the original array cannot alter the station's layout.
            copy[rowIndex] = row.clone();
            for (ChargingBay bay : copy[rowIndex]) {
                if (bay == null) {
                    throw new IllegalArgumentException("A layout cannot contain an empty bay slot.");
                }
                if (!bayIds.add(bay.getId())) {
                    throw new IllegalArgumentException("Duplicate bay ID: " + bay.getId());
                }
            }
        }
        return copy;
    }
}
