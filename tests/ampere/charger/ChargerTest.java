package ampere.charger;

public final class ChargerTest {
    public static void main(String[] args) {
        Charger ac = new ACCharger();
        Charger dc = new DCFastCharger();

        check(ac.getType() == Charger.Type.AC, "ACCharger should have type AC.");
        check(dc.getType() == Charger.Type.DC, "DCFastCharger should have type DC.");
        System.out.println("PASS: charger types");

        check(ac.getRatePerKwh() == 12, "AC base rate should be 12 rupees per kWh.");
        check(dc.getRatePerKwh() == 18, "DC base rate should be 18 rupees per kWh.");
        System.out.println("PASS: AC and DC base rates through Charger references");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
