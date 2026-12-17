package ampere.station;

import ampere.billing.BillingService;
import ampere.billing.SimulatedEnergyMeter;
import ampere.charger.Charger;
import ampere.request.ChargingRequest;
import ampere.session.ChargingSession;
import ampere.session.Receipt;
import ampere.session.StationSnapshot;
import ampere.thread.ChargingTask;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public final class ChargingStation {
    public record Submission(boolean started, long sessionId, String bayId) {}

    private record Handoff(ChargingSession next, Throwable failure) {}

    private final ChargingBay[][] grid;
    private final Clock clock;
    private final ChargingTask.TickDelay delay;
    private final BillingService billing = new BillingService();

    // This station's intrinsic lock protects occupancy, the queue, and all live sessions.
    private final LinkedHashMap<String, ChargingSession> active = new LinkedHashMap<>();
    private final WaitingQueue waiting = new WaitingQueue();
    // Reserve the ID before queueing, so a handoff needs no database connection.
    private final HashMap<String, Long> openRegistrations = new HashMap<>();
    private LongSupplier sessionIds;
    private ArrayList<Receipt> history = new ArrayList<>();
    private long nextId = 1;
    private boolean accepting = true;
    private volatile long stopDelaysAt = Long.MAX_VALUE;

    public ChargingStation() {
        this(StationLayout.standardGrid(), Clock.systemDefaultZone(), registration -> Thread.sleep(SimulatedEnergyMeter.TICK_MILLIS));
    }

    public ChargingStation(LongSupplier sessionIds) {
        this();
        this.sessionIds = Objects.requireNonNull(sessionIds);
    }

    public ChargingStation(ChargingBay[][] layout, Clock clock, ChargingTask.TickDelay delay) {
        this.grid = StationLayout.copyGrid(layout);
        this.clock = Objects.requireNonNull(clock, "Clock is required.");
        Objects.requireNonNull(delay, "Tick delay is required.");
        this.delay = registration -> {
            if (System.currentTimeMillis() < stopDelaysAt) {
                delay.awaitTick(registration);
            }
        };
    }

    public Submission submit(ChargingRequest request) {
        Objects.requireNonNull(request, "Charging request is required.");
        ChargingSession session;
        synchronized (this) {
            if (!accepting) {
                throw new IllegalStateException("The station is no longer accepting requests.");
            }
            String registration = request.getVehicle().getRegistration();
            if (openRegistrations.containsKey(registration)) {
                throw new IllegalArgumentException("Vehicle already waiting or charging: " + registration);
            }
            ChargingBay bay = findFreeBay(request.getType());

            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("No more session IDs are available.");
            }
            // Standalone station tests can still run without MySQL.
            long id = sessionIds == null ? nextId++ : sessionIds.getAsLong();
            openRegistrations.put(registration, id);
            if (bay == null) {
                waiting.add(request);
                return new Submission(false, 0, "");
            }
            session = reserve(request, bay);
        }
        startWorker(session, null);
        return new Submission(true, session.getId(), session.getBay().getId());
    }

    public boolean cancel(long sessionId) {
        Thread worker = null;
        synchronized (this) {
            for (ChargingSession session : active.values()) {
                if (session.getId() == sessionId && !session.isCancellationRequested()) {
                    session.requestCancellation();
                    worker = session.getWorker();
                    break;
                }
            }
        }
        if (worker == null) {
            return false;
        }
        worker.interrupt();
        return true;
    }

    public synchronized boolean canCharge(ChargingSession session) {
        return ownsBay(session) && !session.isCancellationRequested();
    }

    public synchronized boolean tick(ChargingSession session) {
        if (!canCharge(session)) {
            return false;
        }
        ChargingRequest request = session.getRequest();
        int step = SimulatedEnergyMeter.nextIncrement(request, session.getDeliveredKwh());
        if (step > 0) {
            session.addEnergy(step);
        }
        return session.getDeliveredKwh() == request.getRequestedKwh();
    }

    public void finish(ChargingSession session, boolean deliveredAll) {
        Handoff handoff = settleAndHandOff(session, deliveredAll);
        startWorker(handoff.next(), handoff.failure());
    }

    public synchronized List<Receipt> getHistory() {
        return List.copyOf(history);
    }

    public String describeState() {
        return snapshot().format();
    }

    public synchronized StationSnapshot snapshot() {
        List<List<StationSnapshot.BayView>> bayRows = new ArrayList<>();
        for (ChargingBay[] row : grid) {
            List<StationSnapshot.BayView> bays = new ArrayList<>();
            for (ChargingBay bay : row) {
                bays.add(new StationSnapshot.BayView(bay.getId(), bay.getCharger().getType(),
                        active.containsKey(bay.getId())));
            }
            bayRows.add(bays);
        }

        List<StationSnapshot.SessionView> activeViews = new ArrayList<>();
        for (ChargingSession session : active.values()) {
            ChargingRequest request = session.getRequest();
            int delivered = session.getDeliveredKwh();
            int batteryPercent = SimulatedEnergyMeter.batteryPercent(request, delivered);
            activeViews.add(new StationSnapshot.SessionView(session.getId(), session.getBay().getId(),
                    request.getVehicle().getRegistration(), request.getType(), delivered, request.getRequestedKwh(),
                    batteryPercent, session.isCancellationRequested()));
        }

        List<StationSnapshot.RequestView> waitingViews = new ArrayList<>();
        for (ChargingRequest request : waiting.snapshot()) {
            waitingViews.add(new StationSnapshot.RequestView(request.getVehicle().getRegistration(),
                    request.getType(), request.getRequestedKwh()));
        }
        return new StationSnapshot(bayRows, activeViews, waitingViews);
    }

    public synchronized void restoreHistory(List<Receipt> receipts) {
        if (!isIdle()) {
            throw new IllegalStateException("Wait for the station to be idle before restoring history.");
        }
        List<Receipt> incoming = List.copyOf(receipts);
        LinkedHashMap<Long, Receipt> merged = new LinkedHashMap<>();
        for (Receipt receipt : history) {
            merged.put(receipt.getSessionId(), receipt);
        }

        long firstUnused = nextId;
        for (Receipt receipt : incoming) {
            long id = receipt.getSessionId();
            if (id <= 0 || id == Long.MAX_VALUE) {
                throw new IllegalArgumentException("Cannot restore session ID " + id + ".");
            }
            Receipt previous = merged.putIfAbsent(id, receipt);
            if (previous != null && !previous.equals(receipt)) {
                throw new IllegalArgumentException("Conflicting receipts for session " + id + ".");
            }
            firstUnused = Math.max(firstUnused, id + 1);
        }
        history = new ArrayList<>(merged.values());
        nextId = firstUnused;
    }

    public synchronized void stopAccepting() {
        accepting = false;
        // On exit, finish all accepted requests but only simulate delays for 35 seconds.
        stopDelaysAt = System.currentTimeMillis() + 35_000;
    }

    public synchronized void awaitIdle() throws InterruptedException {
        while (!isIdle()) {
            wait();
        }
    }

    public synchronized boolean awaitIdle(Duration timeout) throws InterruptedException {
        Objects.requireNonNull(timeout, "Timeout is required.");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("Timeout cannot be negative.");
        }
        long timeoutNanos;
        try {
            timeoutNanos = timeout.toNanos();
        } catch (ArithmeticException tooLarge) {
            timeoutNanos = Long.MAX_VALUE;
        }
        long started = System.nanoTime();
        while (!isIdle()) {
            long remaining = timeoutNanos - (System.nanoTime() - started);
            if (remaining <= 0) {
                return false;
            }
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
        return true;
    }

    private boolean isIdle() {
        return active.isEmpty() && waiting.isEmpty();
    }

    private boolean ownsBay(ChargingSession session) {
        return session != null && active.get(session.getBay().getId()) == session;
    }

    private ChargingBay findFreeBay(Charger.Type type) {
        boolean supported = false;
        for (ChargingBay[] row : grid) {
            for (ChargingBay bay : row) {
                if (bay.getCharger().getType() == type) {
                    supported = true;
                    if (!active.containsKey(bay.getId())) {
                        return bay;
                    }
                }
            }
        }
        if (!supported) {
            throw new IllegalArgumentException("The station has no " + type + " bay.");
        }
        return null;
    }

    private ChargingSession reserve(ChargingRequest request, ChargingBay bay) {
        LocalDateTime startedAt = LocalDateTime.now(clock);
        int rate = billing.rateAt(bay.getCharger(), startedAt);
        long id = openRegistrations.get(request.getVehicle().getRegistration());
        ChargingSession session = new ChargingSession(id, request, bay, startedAt, rate);
        Thread worker = new Thread(new ChargingTask(this, session, delay), "ampere-charge-" + id);
        worker.setDaemon(false);
        session.attachWorker(worker);
        active.put(bay.getId(), session);
        return session;
    }

    private synchronized Handoff settleAndHandOff(ChargingSession session, boolean deliveredAll) {
        if (!ownsBay(session)) {
            return new Handoff(null, null);
        }
        ChargingBay bay = session.getBay();
        ChargingRequest request = session.getRequest();
        Throwable failure = null;
        try {
            if (deliveredAll && !session.isCancellationRequested()
                    && session.getDeliveredKwh() == request.getRequestedKwh()) {
                session.finish(ChargingSession.Status.COMPLETED);
                history.add(billing.complete(session, LocalDateTime.now(clock)));
            } else {
                session.finish(ChargingSession.Status.CANCELLED);
            }
        } catch (RuntimeException | Error completionFailure) {
            failure = completionFailure;
        }

        active.remove(bay.getId());
        openRegistrations.remove(request.getVehicle().getRegistration());

        // Reserve the same bay before another submitter can acquire the station lock.
        ChargingSession next = null;
        ChargingRequest queued;
        while ((queued = waiting.removeFirstCompatible(bay.getCharger().getType())) != null) {
            try {
                next = reserve(queued, bay);
                break;
            } catch (RuntimeException | Error reservationFailure) {
                openRegistrations.remove(queued.getVehicle().getRegistration());
                if (failure == null) {
                    failure = reservationFailure;
                }
            }
        }
        notifyAll();
        return new Handoff(next, failure);
    }

    private void startWorker(ChargingSession session, Throwable failure) {
        while (session != null) {
            Thread worker;
            synchronized (this) {
                worker = session.getWorker();
            }
            try {
                worker.start();
                break;
            } catch (RuntimeException | Error startFailure) {
                if (failure == null) {
                    failure = startFailure;
                }
                session = settleAndHandOff(session, false).next();
            }
        }
        if (failure instanceof RuntimeException exception) {
            throw exception;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }

}
