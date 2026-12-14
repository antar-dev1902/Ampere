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
import java.util.concurrent.TimeUnit;

public final class StationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    public static void main(String[] args) throws InterruptedException {
        testBayAndLayout();
        testWaitingQueue();
        testLastBayHandoff();
        testCancellation();
        testRejectedRequests();
        System.out.println("All station tests passed.");
    }

    private static void testBayAndLayout() {
        Charger charger = new ACCharger();
        ChargingBay bay = new ChargingBay("TEST1", charger);
        check(bay.getId().equals("TEST1"), "Bay should keep its ID.");
        check(bay.getCharger() == charger, "Bay should keep its charger.");
        expectException(IllegalArgumentException.class, () -> new ChargingBay(" ", charger));

        ChargingBay[][] grid = StationLayout.standardGrid();
        check(grid.length == 2 && grid[0].length == 3 && grid[1].length == 3,
                "Standard layout should have two rows of three bays.");
        for (ChargingBay[] row : grid) {
            check(row[0].getCharger().getType() == Charger.Type.AC
                            && row[1].getCharger().getType() == Charger.Type.AC
                            && row[2].getCharger().getType() == Charger.Type.DC,
                    "Each row should contain AC, AC, then DC.");
        }
        check(grid[0][2].getId().equals("A3") && grid[1][2].getId().equals("B3"),
                "The two DC bays should be A3 and B3.");

        ChargingBay[][] copy = StationLayout.copyGrid(grid);
        grid[0][0] = null;
        check(copy[0][0].getId().equals("A1"), "Changing the original row should not change its copy.");
        expectException(IllegalArgumentException.class,
                () -> StationLayout.copyGrid(new ChargingBay[][] {{bay, bay}}));
        System.out.println("PASS: bay validation, six-bay layout, row copying, and duplicate bay IDs");
    }

    private static void testWaitingQueue() {
        WaitingQueue queue = new WaitingQueue();
        ChargingRequest firstAc = request("AC01", Charger.Type.AC);
        ChargingRequest firstDc = request("DC01", Charger.Type.DC);
        ChargingRequest secondAc = request("AC02", Charger.Type.AC);
        ChargingRequest secondDc = request("DC02", Charger.Type.DC);
        queue.add(firstAc);
        queue.add(firstDc);
        queue.add(secondAc);
        queue.add(secondDc);

        List<ChargingRequest> original = queue.snapshot();
        check(queue.removeFirstCompatible(Charger.Type.DC) == firstDc,
                "The first compatible DC request should come out first.");
        check(queue.snapshot().equals(List.of(firstAc, secondAc, secondDc)),
                "Requests left in the queue should keep their order.");
        check(original.size() == 4, "The earlier queue snapshot should remain intact.");
        check(queue.removeFirstCompatible(Charger.Type.AC) == firstAc, "AC requests should stay in order.");
        check(queue.removeFirstCompatible(Charger.Type.AC) == secondAc, "The second AC request should follow.");
        check(queue.removeFirstCompatible(Charger.Type.AC) == null, "No AC request should remain.");
        check(queue.removeFirstCompatible(Charger.Type.DC) == secondDc && queue.isEmpty(),
                "The second DC request should be the last remaining request.");
        System.out.println("PASS: compatible selection, queue order, and independent snapshots");
    }

    private static void testLastBayHandoff() throws InterruptedException {
        CountDownLatch allowCharging = new CountDownLatch(1);
        ChargingStation station = oneDcBay(allowCharging);
        Thread first = new Thread(() -> station.submit(request("DC01", Charger.Type.DC)), "test-DC01");
        Thread second = new Thread(() -> station.submit(request("DC02", Charger.Type.DC)), "test-DC02");
        String winner;
        String queued;

        try {
            first.start();
            second.start();
            first.join(TIMEOUT.toMillis());
            second.join(TIMEOUT.toMillis());
            check(!first.isAlive() && !second.isAlive(), "Both requests should finish submitting.");

            StationSnapshot snapshot = station.snapshot();
            check(snapshot.getActive().size() == 1, "Only one vehicle may occupy D1.");
            check(snapshot.getWaiting().size() == 1, "The other vehicle should be waiting.");
            winner = snapshot.getActive().get(0).registration();
            queued = snapshot.getWaiting().get(0).registration();
            check(!winner.equals(queued), "The two requests should belong to different vehicles.");
            check(!station.awaitIdle(Duration.ZERO), "The station should be busy.");
        } finally {
            allowCharging.countDown();
        }

        check(station.awaitIdle(TIMEOUT), "Both sessions should finish after opening the gate.");
        List<Receipt> receipts = station.getHistory();
        check(receipts.size() == 2, "Both vehicles should receive a receipt.");
        check(receipts.get(0).getRegistration().equals(winner)
                        && receipts.get(1).getRegistration().equals(queued),
                "The queued vehicle should finish after the first vehicle.");
        for (Receipt receipt : receipts) {
            check(receipt.getBayId().equals("D1"), "Both vehicles should use D1.");
            check(receipt.getDeliveredKwh() == 4, "The last charging tick should stop at 4 kWh.");
        }
        System.out.println("PASS: no double booking, same-bay handoff, and capped charging ticks");
    }

    private static void testCancellation() throws InterruptedException {
        CountDownLatch allowCharging = new CountDownLatch(1);
        ChargingStation station = oneDcBay(allowCharging);
        long cancelledId;

        try {
            cancelledId = station.submit(request("DC11", Charger.Type.DC)).sessionId();
            check(!station.submit(request("DC12", Charger.Type.DC)).started(), "DC12 should wait.");
            expectException(IllegalArgumentException.class,
                    () -> station.submit(request("DC11", Charger.Type.DC)));
            expectException(IllegalArgumentException.class,
                    () -> station.submit(request("DC12", Charger.Type.DC)));
            check(station.cancel(cancelledId), "The first cancellation should succeed.");
            check(!station.cancel(cancelledId), "A repeated cancellation should be rejected.");
        } finally {
            allowCharging.countDown();
        }

        check(station.awaitIdle(TIMEOUT), "The waiting vehicle should finish after cancellation.");
        List<Receipt> receipts = station.getHistory();
        check(receipts.size() == 1, "Only the waiting vehicle should receive a receipt.");
        Receipt receipt = receipts.get(0);
        check(receipt.getSessionId() != cancelledId && receipt.getRegistration().equals("DC12"),
                "The receipt must belong to DC12.");
        check(receipt.getBayId().equals("D1"), "DC12 should inherit the cancelled session's bay.");
        check(!station.snapshot().getGrid().get(0).get(0).occupied(), "D1 should be free again.");
        System.out.println("PASS: duplicate rejection, cancellation without billing, and bay release");
    }

    private static void testRejectedRequests() {
        ChargingStation station = oneDcBay(new CountDownLatch(0));
        expectException(IllegalArgumentException.class,
                () -> station.submit(request("AC01", Charger.Type.AC)));
        station.stopAccepting();
        expectException(IllegalStateException.class,
                () -> station.submit(request("DC01", Charger.Type.DC)));
        System.out.println("PASS: incompatible charger and closed station reject new requests");
    }

    private static ChargingStation oneDcBay(CountDownLatch allowCharging) {
        ChargingBay[][] layout = {{new ChargingBay("D1", new DCFastCharger())}};
        return new ChargingStation(layout, Clock.systemDefaultZone(), registration -> {
            if (!allowCharging.await(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new AssertionError("Timed out waiting for charging permission.");
            }
        });
    }

    private static ChargingRequest request(String registration, Charger.Type type) {
        Vehicle vehicle = new Vehicle("Test driver", registration, Set.of(type), 60);
        return new ChargingRequest(vehicle, type, 0, 4, LocalDateTime.now());
    }

    private static void expectException(Class<? extends RuntimeException> expected, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException error) {
            if (expected.isInstance(error)) {
                return;
            }
            throw new AssertionError("Expected " + expected.getSimpleName() + ".", error);
        }
        throw new AssertionError("Expected " + expected.getSimpleName() + ".");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
