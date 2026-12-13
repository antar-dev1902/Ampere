package ampere.billing;

import ampere.session.Receipt;
import java.util.Comparator;

/**
 * Sorts receipts from highest total cost to lowest.
 * If two receipts have the same cost, the smaller session ID comes first.
 */
public class SessionCostComparator implements Comparator<Receipt> {

    public SessionCostComparator() {
    }

    @Override
    public int compare(Receipt left, Receipt right) {
        if (left == null || right == null) {
            throw new IllegalArgumentException("Receipts to compare must not be null.");
        }

        // Compare right with left so larger totalRupees comes first (descending order)
        int costOrder = Long.compare(right.getTotalRupees(), left.getTotalRupees());
        if (costOrder != 0) {
            return costOrder;
        }

        // Tie-breaker: use Receipt's natural ascending sessionId order
        return left.compareTo(right);
    }
}
