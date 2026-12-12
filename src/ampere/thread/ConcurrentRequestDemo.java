package ampere.thread;

import ampere.billing.BillingService;
import ampere.charger.ACCharger;
import ampere.charger.Charger;
import ampere.charger.DCFastCharger;
import ampere.request.ChargingRequest;
import ampere.session.Receipt;
import ampere.station.ChargingBay;
import ampere.station.ChargingStation;
import ampere.vehicle.Vehicle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ConcurrentRequestDemo {
    private static final int TIMEOUT_SECONDS = 5;
    private static final Duration TIMEOUT = Duration.ofSeconds(TIMEOUT_SECONDS);
    private static final long START_NANOS = System.nanoTime();
    private static final Clock OFF_PEAK =
            Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);

    private ConcurrentRequestDemo() {}

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            switch (args[0]) {
                case "--processes" -> demonstrateProcesses();
                case "--child" -> trace("Child JVM %d".formatted(ProcessHandle.current().pid()));
                case "--peak" -> verifyPeakPricing();
                default -> throw new IllegalArgumentException("Use no arguments, --processes, or --peak.");
            }
            return;
        }

        trace("Ampere runs in JVM process %d.".formatted(ProcessHandle.current().pid()));
        compareRunAndStart();
        observeThreadStates();
        competeForLastBay();
        cancelAndHandOff();
        trace("All default concurrency checks passed.");
    }

    private static void compareRunAndStart() throws InterruptedException {
        Runnable jobA = () -> sampleWork("A");
        Runnable jobB = () -> sampleWork("B");

        trace("Sequential: direct run() calls use the current thread.");
        jobA.run();
        jobB.run();

        Thread first = new Thread(jobA, "demo-low-priority");
        Thread second = new Thread(jobB, "demo-normal-priority");
        first.setPriority(Thread.MIN_PRIORITY);
        second.setPriority(Thread.NORM_PRIORITY);
        trace("Concurrent: start() creates separate workers with priorities %d and %d."
                .formatted(first.getPriority(), second.getPriority()));
        try {
            first.start();
            second.start();
            join(first);
            join(second);
        } finally {
            stopWorkers(first, second);
        }
        trace("Priorities are scheduling hints. The operating system schedules the workers.");
    }

    private static void sampleWork(String label) {
        trace("Work " + label + " started.");
        try {
            Thread.sleep(100);
            trace("Work " + label + " finished.");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private static void observeThreadStates() throws InterruptedException {
        Object busyMonitor = new Object();
        Object waitMonitor = new Object();
        AtomicBoolean leaveRunnablePhase = new AtomicBoolean();
        AtomicBoolean sleepInterrupted = new AtomicBoolean();
        CountDownLatch beginWaiting = new CountDownLatch(1);
        CountDownLatch maySleep = new CountDownLatch(1);

        Thread probe = new Thread(() -> {
            while (!leaveRunnablePhase.get()) {
                Thread.onSpinWait();
            }
            synchronized (busyMonitor) {
                beginWaiting.countDown();
            }
            try {
                synchronized (waitMonitor) {
                    while (maySleep.getCount() != 0) {
                        waitMonitor.wait();
                    }
                }
                Thread.sleep(TIMEOUT.toMillis() * 2);
            } catch (InterruptedException stopped) {
                sleepInterrupted.set(true);
                Thread.currentThread().interrupt();
            }
        }, "demo-state-probe");
        probe.setDaemon(true);
        trace(probe.getName() + " daemon=" + probe.isDaemon());
        observe(probe, Thread.State.NEW);

        try {
            synchronized (busyMonitor) {
                probe.start();
                observe(probe, Thread.State.RUNNABLE);
                leaveRunnablePhase.set(true);
                // The probe is trying to enter the same synchronized block.
                observe(probe, Thread.State.BLOCKED);
            }
            await(beginWaiting, "probe reaching the wait phase");
            observe(probe, Thread.State.WAITING);
            synchronized (waitMonitor) {
                maySleep.countDown();
                waitMonitor.notifyAll();
            }
            observe(probe, Thread.State.TIMED_WAITING);
            probe.interrupt();
            join(probe);
            require(sleepInterrupted.get(), "Interrupt should wake the sleeping probe.");
            observe(probe, Thread.State.TERMINATED);
        } finally {
            leaveRunnablePhase.set(true);
            synchronized (waitMonitor) {
                maySleep.countDown();
                waitMonitor.notifyAll();
            }
            stopWorkers(probe);
        }
    }

    private static void competeForLastBay() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch submitTogether = new CountDownLatch(1);
        CountDownLatch allowCharging = new CountDownLatch(1);
        ChargingStation station = new ChargingStation(
                new ChargingBay[][] {{new ChargingBay("D1", new DCFastCharger())}},
                OFF_PEAK, registration -> await(allowCharging, "permission to charge"));

        FutureTask<ChargingStation.Submission> first = contender(station, "DC01", ready, submitTogether);
        FutureTask<ChargingStation.Submission> second = contender(station, "DC02", ready, submitTogether);
        Thread firstThread = new Thread(first, "request-DC01");
        Thread secondThread = new Thread(second, "request-DC02");
        try {
            firstThread.start();
            secondThread.start();
            await(ready, "both request threads");
            submitTogether.countDown();
            ChargingStation.Submission one = first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            ChargingStation.Submission two = second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            require(one.started() != two.started(), "Exactly one request must start and one must wait.");
            require(station.getHistory().isEmpty(), "Charging must stay paused until both results arrive.");
            String winner = one.started() ? "DC01" : "DC02";
            String waiting = one.started() ? "DC02" : "DC01";
            allowCharging.countDown();
            require(station.awaitIdle(TIMEOUT), "The last-bay station did not finish.");

            List<Receipt> history = station.getHistory();
            require(history.size() == 2, "Each request should produce one receipt.");
            require(history.get(0).getRegistration().equals(winner)
                            && history.get(1).getRegistration().equals(waiting),
                    "The queued request should charge after the winner.");
            for (Receipt receipt : history) {
                require(receipt.getBayId().equals("D1"), "Both sessions must use D1.");
                require(receipt.getDeliveredKwh() == 12 && receipt.getTotalRupees() == 216,
                        "12 kWh off-peak DC should cost 216 rupees.");
            }
            trace("D1 passed from %s to %s. Both bills were Rs 216.".formatted(winner, waiting));
        } finally {
            submitTogether.countDown();
            allowCharging.countDown();
            stopWorkers(firstThread, secondThread);
        }
    }

    private static FutureTask<ChargingStation.Submission> contender(
            ChargingStation station, String registration, CountDownLatch ready, CountDownLatch submitTogether) {
        return new FutureTask<>(() -> {
            ready.countDown();
            await(submitTogether, "submission gate");
            ChargingStation.Submission result =
                    station.submit(request(registration, Charger.Type.DC, 12, OFF_PEAK));
            trace(registration + (result.started()
                    ? " reserved " + result.bayId() + " as session " + result.sessionId()
                    : " joined the queue."));
            return result;
        });
    }

    private static void cancelAndHandOff() throws Exception {
        CountDownLatch releaseAc = new CountDownLatch(1);
        CountDownLatch releaseDc = new CountDownLatch(1);
        CountDownLatch dcInWorker = new CountDownLatch(1);
        CountDownLatch queuedDcStarted = new CountDownLatch(1);
        ChargingStation station = new ChargingStation(new ChargingBay[][] {{
            new ChargingBay("A1", new ACCharger()), new ChargingBay("D1", new DCFastCharger())
        }}, OFF_PEAK, registration -> {
            switch (registration) {
                case "AC11" -> await(releaseAc, "AC release");
                case "DC11" -> {
                    dcInWorker.countDown();
                    await(releaseDc, "DC release");
                }
                case "DC12" -> queuedDcStarted.countDown();
                default -> { }
            }
        });

        try {
            require(station.submit(request("AC11", Charger.Type.AC, 1, OFF_PEAK)).started(),
                    "AC11 should take A1.");
            ChargingStation.Submission dc = station.submit(request("DC11", Charger.Type.DC, 12, OFF_PEAK));
            require(dc.started() && dc.bayId().equals("D1"), "DC11 should take D1.");
            require(!station.submit(request("AC12", Charger.Type.AC, 1, OFF_PEAK)).started(), "AC12 should queue.");
            require(!station.submit(request("DC12", Charger.Type.DC, 4, OFF_PEAK)).started(), "DC12 should queue.");
            require(!station.submit(request("AC13", Charger.Type.AC, 1, OFF_PEAK)).started(), "AC13 should queue.");
            await(dcInWorker, "DC11 entering its charging worker");
            trace("A1 and D1 both have active sessions. Cancelling session " + dc.sessionId());
            require(station.cancel(dc.sessionId()), "DC cancellation should succeed.");
            require(!station.cancel(dc.sessionId()), "Cancellation should be accepted only once.");
            await(queuedDcStarted, "DC12 taking over D1 while the AC bay is still held");

            releaseAc.countDown();
            require(station.awaitIdle(TIMEOUT), "The mixed station did not finish.");
            List<Receipt> history = station.getHistory();
            require(history.size() == 4, "Expected four completed sessions.");
            require(history.stream().noneMatch(receipt -> receipt.getSessionId() == dc.sessionId()),
                    "A cancelled session should produce no receipt.");
            require(history.stream().anyMatch(receipt -> receipt.getRegistration().equals("DC12")
                            && receipt.getBayId().equals("D1") && receipt.getDeliveredKwh() == 4),
                    "DC12 should inherit D1 and its final tick should stop at 4 kWh.");
            List<String> acOrder = history.stream().filter(receipt -> receipt.getBayId().equals("A1"))
                    .map(Receipt::getRegistration).toList();
            require(acOrder.equals(List.of("AC11", "AC12", "AC13")), "The AC queue lost its original order.");
            trace("DC12 inherited D1. No bill for DC11. AC12 and AC13 kept their queue order.");
        } finally {
            releaseAc.countDown();
            releaseDc.countDown();
        }
    }

    private static void verifyPeakPricing() throws Exception {
        BillingService billing = new BillingService();
        DCFastCharger charger = new DCFastCharger();
        LocalDateTime day = LocalDateTime.of(2026, 12, 14, 0, 0);
        require(billing.rateAt(charger, day.withHour(17).withMinute(59)) == 18
                        && billing.rateAt(charger, day.withHour(18)) == 21
                        && billing.rateAt(charger, day.withHour(21).withMinute(59)) == 21
                        && billing.rateAt(charger, day.withHour(22)) == 18
                        && billing.rateAt(new ACCharger(), day.withHour(18)) == 15,
                "Peak pricing check failed. This mode needs the CE-IV BillingService.");

        Clock peak = Clock.fixed(day.withHour(18).toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        ChargingStation station = new ChargingStation(
                new ChargingBay[][] {{new ChargingBay("D1", charger)}}, peak, registration -> {});
        require(station.submit(request("DC18", Charger.Type.DC, 12, peak)).started(), "Expected a peak session.");
        require(station.awaitIdle(TIMEOUT), "Peak session did not finish.");
        require(station.getHistory().size() == 1 && station.getHistory().get(0).getTotalRupees() == 252,
                "12 kWh peak DC should cost 252 rupees.");
        trace("Tariff boundary checks passed. The 18:00 DC session cost Rs 252.");
    }

    private static void demonstrateProcesses() throws Exception {
        Path bin = Path.of(System.getProperty("java.home"), "bin");
        Path java = Files.exists(bin.resolve("java.exe")) ? bin.resolve("java.exe") : bin.resolve("java");
        String classpath = System.getProperty("java.class.path");
        List<Process> children = new ArrayList<>();
        trace("Parent JVM process " + ProcessHandle.current().pid());
        try {
            for (int index = 0; index < 2; index++) {
                Process child = new ProcessBuilder(java.toString(), "-cp", classpath,
                        ConcurrentRequestDemo.class.getName(), "--child").inheritIO().start();
                children.add(child);
            }
            require(children.get(0).pid() != children.get(1).pid(), "Expected distinct JVM processes.");
            for (Process child : children) {
                require(child.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS), "Child JVM timed out.");
                require(child.exitValue() == 0, "Child JVM failed.");
            }
        } finally {
            for (Process child : children) {
                if (child.isAlive()) {
                    child.destroyForcibly();
                }
            }
            for (Process child : children) {
                require(child.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS), "Child JVM did not shut down.");
            }
        }
    }

    private static ChargingRequest request(String registration, Charger.Type type, int kwh, Clock clock) {
        Vehicle vehicle = new Vehicle("Demo driver", registration, Set.of(type), 60);
        return new ChargingRequest(vehicle, type, 0, kwh, LocalDateTime.now(clock));
    }

    private static void await(CountDownLatch latch, String phase) throws InterruptedException {
        require(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "Timed out waiting for " + phase + ".");
    }

    private static void observe(Thread worker, Thread.State expected) throws InterruptedException {
        long started = System.nanoTime();
        Thread.State observed = worker.getState();
        while (observed != expected && System.nanoTime() - started < TIMEOUT.toNanos()) {
            Thread.sleep(1);
            observed = worker.getState();
        }
        require(observed == expected, "Expected " + expected + " but last observed " + observed + ".");
        trace(worker.getName() + " observed as " + observed);
    }

    private static void join(Thread worker) throws InterruptedException {
        worker.join(TIMEOUT.toMillis());
        require(!worker.isAlive(), worker.getName() + " did not stop.");
    }

    private static void stopWorkers(Thread... workers) throws InterruptedException {
        for (Thread worker : workers) {
            if (worker.isAlive()) {
                worker.interrupt();
            }
        }
        for (Thread worker : workers) {
            join(worker);
        }
    }

    private static void trace(String message) {
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - START_NANOS);
        System.out.printf("%5d ms [%s] %s%n", millis, Thread.currentThread().getName(), message);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
