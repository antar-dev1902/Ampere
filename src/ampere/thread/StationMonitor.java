package ampere.thread;

import ampere.session.StationSnapshot;
import ampere.station.ChargingStation;
import java.util.Objects;

public final class StationMonitor implements Runnable {
    private static final long SAMPLE_INTERVAL_MILLIS = 500;

    private final ChargingStation station;
    private final Thread worker;
    private volatile StationSnapshot latest;

    public StationMonitor(ChargingStation station) {
        this.station = Objects.requireNonNull(station, "Charging station is required.");
        this.latest = this.station.snapshot();

        worker = new Thread(this, "ampere-station-monitor");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
    }

    public void start() {
        worker.start();
    }

    public StationSnapshot latest() {
        return latest;
    }

    public void stopAndJoin() throws InterruptedException {
        worker.interrupt();
        worker.join();
    }

    @Override
    public void run() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                latest = station.snapshot();
                Thread.sleep(SAMPLE_INTERVAL_MILLIS);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }
}
