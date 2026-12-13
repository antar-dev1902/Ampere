package ampere.session;

import ampere.charger.Charger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Read-only copy (snapshot) of the station's bays, active sessions, and waiting queue.
 * Safe to show on screen because it does not expose live ChargingSession or Thread objects.
 */
public final class StationSnapshot {

    // Simple read-only data holders for one bay, one active session, and one waiting request
    public record BayView(String id, Charger.Type type, boolean occupied) {}

    public record SessionView(long id, String bayId, String registration, Charger.Type type,
                              int deliveredKwh, int requestedKwh, int batteryPercent,
                              boolean cancellationRequested) {}

    public record RequestView(String registration, Charger.Type type, int requestedKwh) {}

    private final List<List<BayView>> grid;
    private final List<SessionView> active;
    private final List<RequestView> waiting;

    public StationSnapshot(List<List<BayView>> grid,
                           List<SessionView> active,
                           List<RequestView> waiting) {
        if (grid == null || active == null || waiting == null) {
            throw new IllegalArgumentException("Grid, active list, and waiting list are required.");
        }

        // Copy each row so the caller cannot modify the snapshot lists later
        List<List<BayView>> gridCopy = new ArrayList<>();
        for (List<BayView> row : grid) {
            if (row == null) {
                throw new IllegalArgumentException("Grid row must not be null.");
            }
            gridCopy.add(Collections.unmodifiableList(new ArrayList<>(row)));
        }

        this.grid = Collections.unmodifiableList(gridCopy);
        this.active = Collections.unmodifiableList(new ArrayList<>(active));
        this.waiting = Collections.unmodifiableList(new ArrayList<>(waiting));
    }

    public List<List<BayView>> getGrid() {
        return grid;
    }

    public List<SessionView> getActive() {
        return active;
    }

    public List<RequestView> getWaiting() {
        return waiting;
    }

    // Formats the snapshot as plain text for console display
    public String format() {
        StringBuilder text = new StringBuilder();

        text.append("Bays:\n");
        for (List<BayView> row : grid) {
            for (BayView bay : row) {
                text.append("  ").append(bay.id()).append(" ").append(bay.type());
                if (bay.occupied()) {
                    text.append(" occupied");
                } else {
                    text.append(" free");
                }
            }
            text.append("\n");
        }

        text.append("Active sessions:\n");
        if (active.isEmpty()) {
            text.append("  None\n");
        } else {
            for (SessionView session : active) {
                text.append("  #").append(session.id())
                    .append(" | ").append(session.bayId())
                    .append(" | ").append(session.registration())
                    .append(" | ").append(session.type())
                    .append(" | ").append(session.deliveredKwh()).append("/").append(session.requestedKwh())
                    .append(" kWh | Battery ").append(session.batteryPercent()).append("%");
                if (session.cancellationRequested()) {
                    text.append(" | Cancelling");
                }
                text.append("\n");
            }
        }

        text.append("Waiting requests:\n");
        if (waiting.isEmpty()) {
            text.append("  None\n");
        } else {
            for (RequestView request : waiting) {
                text.append("  ").append(request.registration())
                    .append(" | ").append(request.type())
                    .append(" | ").append(request.requestedKwh()).append(" kWh\n");
            }
        }

        return text.toString();
    }
}
