package ampere.station;

import ampere.charger.ACCharger;
import ampere.charger.Charger;
import ampere.charger.DCFastCharger;
import ampere.request.ChargingRequest;
import ampere.session.Receipt;
import ampere.session.StationSnapshot;
import ampere.vehicle.Vehicle;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

public final class StationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    public static void main(String[] args) throws InterruptedException {
        testBayAndLayout();
        testWaitingQueue();
        testTwoCarsOneBay();
        testCancellation();
        testRejectedRequests();
        System.out.println("All station tests passed.");
    }

    private static void testBayAndLayout() {
        Charger charger = new ACCharger();
        ChargingBay bay = new ChargingBay("TEST1", charger);
        check("TEST1".equals(bay.getId()), "The bay should keep its ID.");
        check(bay.getCharger() == charger, "The bay should keep its charger.");
        expectException(IllegalArgumentException.class, () -> new ChargingBay(" ", charger));

        ChargingBay[][] grid = StationLayout.standardGrid();
        check(grid.length == 2, "The station should have two rows.");
        for (ChargingBay[] row : grid) {
            check(row.length == 3, "Each row should have three bays.");
            check(row[0].getCharger().getType() == Charger.Type.AC, "The first bay should be AC.");
            check(row[1].getCharger().getType() == Charger.Type.AC, "The second bay should be AC.");
            check(row[2].getCharger().getType() == Charger.Type.DC, "The third bay should be DC.");
        }
        check("A3".equals(grid[0][2].getId()), "The first DC bay should be A3.");
        check("B3".equals(grid[1][2].getId()), "The second DC bay should be B3.");

        ChargingBay[][] copy = StationLayout.copyGrid(grid);
        grid[0][0] = null;
        check("A1".equals(copy[0][0].getId()), "Changing the original row should leave the copy intact.");

        ChargingBay[][] duplicates = {{bay, bay}};
        expectException(IllegalArgumentException.class, () -> StationLayout.copyGrid(duplicates));
        System.out.println("PASS: bay and layout");
    }

    private static void testWaitingQueue() {
        WaitingQueue queue = new WaitingQueue();
        ChargingRequest ac1 = request("AC01", Charger.Type.AC);
        ChargingRequest dc1 = request("DC01", Charger.Type.DC);
        ChargingRequest ac2 = request("AC02", Charger.Type.AC);
        ChargingRequest dc2 = request("DC02", Charger.Type.DC);
        List<ChargingRequest> arrivals = List.of(ac1, dc1, ac2, dc2);
        for (ChargingRequest car : arrivals) {
            queue.add(car);
        }

        List<ChargingRequest> before = queue.snapshot();
        check(queue.removeFirstCompatible(Charger.Type.DC) == dc1, "DC01 should get the next DC bay.");
        check(queue.snapshot().equals(List.of(ac1, ac2, dc2)), "Other cars should keep their order.");
        check(before.equals(arrivals), "The earlier snapshot should still contain all four cars.");
        check(queue.removeFirstCompatible(Charger.Type.AC) == ac1, "AC01 should be first for AC.");
        check(queue.removeFirstCompatible(Charger.Type.AC) == ac2, "AC02 should be next for AC.");
        check(queue.removeFirstCompatible(Charger.Type.AC) == null, "No AC cars should be left.");
        check(queue.removeFirstCompatible(Charger.Type.DC) == dc2, "DC02 should be last.");
        check(queue.isEmpty(), "The queue should be empty.");
        System.out.println("PASS: waiting queue");
    }

    private static void testTwoCarsOneBay() throws InterruptedException {
        CountDownLatch chargingGate = new CountDownLatch(1);
        ChargingStation station = oneDcBay(chargingGate);
        Thread first = new Thread(() -> station.submit(request("DC01", Charger.Type.DC)));
        Thread second = new Thread(() -> station.submit(request("DC02", Charger.Type.DC)));
        StationSnapshot beforeCharging;

        // Hold the charging workers in place while we inspect the bay and queue.
        try {
            first.start();
            second.start();
            first.join(TIMEOUT.toMillis());
            second.join(TIMEOUT.toMillis());
            check(!first.isAlive() && !second.isAlive(), "Both submissions should finish.");

            beforeCharging = station.snapshot();
            check(beforeCharging.getActive().size() == 1, "One car should have the bay.");
            check(beforeCharging.getWaiting().size() == 1, "One car should be waiting.");
            check(!station.awaitIdle(Duration.ZERO), "The station should be busy.");
        } finally {
            chargingGate.countDown();
        }

        check(station.awaitIdle(TIMEOUT), "Both sessions should finish.");
        List<Receipt> receipts = station.getHistory();
        check(receipts.size() == 2, "Both cars should get a receipt.");

        String activeCar = beforeCharging.getActive().get(0).registration();
        String waitingCar = beforeCharging.getWaiting().get(0).registration();
        check(!activeCar.equals(waitingCar), "The active and waiting cars should be different.");
        check(activeCar.equals(receipts.get(0).getRegistration()), "The active car should finish first.");
        check(waitingCar.equals(receipts.get(1).getRegistration()), "The waiting car should finish second.");
        for (Receipt receipt : receipts) {
            check("D1".equals(receipt.getBayId()), "Both cars should use bay D1.");
            check(receipt.getDeliveredKwh() == 4, "Each car should receive 4 kWh.");
        }
        System.out.println("PASS: two cars sharing one bay");
    }

    private static void testCancellation() throws InterruptedException {
        CountDownLatch chargingGate = new CountDownLatch(1);
        ChargingStation station = oneDcBay(chargingGate);
        ChargingRequest first = request("DC11", Charger.Type.DC);
        ChargingRequest second = request("DC12", Charger.Type.DC);
        long cancelledId;
        try {
            cancelledId = station.submit(first).sessionId();
            check(!station.submit(second).started(), "DC12 should be waiting.");
            expectException(IllegalArgumentException.class, () -> station.submit(first));
            expectException(IllegalArgumentException.class, () -> station.submit(second));
            check(station.cancel(cancelledId), "The first cancellation should succeed.");
            check(!station.cancel(cancelledId), "The second cancellation should return false.");
        } finally {
            chargingGate.countDown();
        }

        check(station.awaitIdle(TIMEOUT), "DC12 should finish after taking the bay.");
        List<Receipt> receipts = station.getHistory();
        check(receipts.size() == 1, "Only DC12 should get a receipt.");
        Receipt receipt = receipts.get(0);
        check("DC12".equals(receipt.getRegistration()), "The receipt should belong to DC12.");
        check(receipt.getSessionId() != cancelledId, "The cancelled session should have no receipt.");
        check("D1".equals(receipt.getBayId()), "DC12 should use bay D1.");
        StationSnapshot snapshot = station.snapshot();
        check(!snapshot.getGrid().get(0).get(0).occupied(), "Bay D1 should be free again.");
        System.out.println("PASS: cancellation and duplicate requests");
    }

    private static void testRejectedRequests() {
        ChargingStation station = oneDcBay(new CountDownLatch(0));
        expectException(IllegalArgumentException.class, () -> station.submit(request("AC01", Charger.Type.AC)));
        station.stopAccepting();
        expectException(IllegalStateException.class, () -> station.submit(request("DC01", Charger.Type.DC)));
        System.out.println("PASS: rejected requests");
    }

    private static ChargingStation oneDcBay(CountDownLatch chargingGate) {
        ChargingBay[][] grid = {{new ChargingBay("D1", new DCFastCharger())}};
        return new ChargingStation(grid, Clock.systemDefaultZone(), registration -> chargingGate.await());
    }

    private static ChargingRequest request(String registration, Charger.Type type) {
        Vehicle car = new Vehicle("Test driver", registration, Set.of(type), 60);
        // The car starts at 0 kWh and requests 4 kWh.
        return new ChargingRequest(car, type, 0, 4, LocalDateTime.now());
    }

    private static void expectException(Class<? extends RuntimeException> expected, Runnable action) {
        String message = "Expected " + expected.getSimpleName() + ".";
        try {
            action.run();
        } catch (RuntimeException error) {
            if (!expected.isInstance(error)) {
                throw new AssertionError(message, error);
            }
            return;
        }
        throw new AssertionError(message);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
