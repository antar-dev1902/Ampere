package ampere.billing;

import ampere.charger.Charger;
import ampere.session.Receipt;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.ListIterator;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Creates read-only billing reports from a defensive copy of completed receipts.
 * Combines collection reports (ListIterator, TreeMap, Comparator) with CE-IV Stream API reports.
 */
public class SessionReportService {

    public record Totals(long count, long energyKwh, long revenueRupees) {}

    private final List<Receipt> history;

    public SessionReportService(List<Receipt> history) {
        if (history == null) {
            throw new IllegalArgumentException("History list must not be null.");
        }
        // Keep an unmodifiable copy so reports never mutate station history.
        this.history = Collections.unmodifiableList(new ArrayList<>(history));
    }

    // Returns receipts from newest to oldest using ListIterator
    public List<Receipt> reverseHistory() {
        List<Receipt> reversed = new ArrayList<>();
        ListIterator<Receipt> iterator = history.listIterator(history.size());
        while (iterator.hasPrevious()) {
            reversed.add(iterator.previous());
        }
        return Collections.unmodifiableList(reversed);
    }

    // Returns receipts sorted by highest cost first, then lowest session ID
    public List<Receipt> byCost() {
        List<Receipt> sorted = new ArrayList<>(history);
        Collections.sort(sorted, new SessionCostComparator());
        return Collections.unmodifiableList(sorted);
    }

    // Returns all receipts matching the given vehicle registration
    public List<Receipt> forRegistration(String registration) {
        String target = normalizeRegistration(registration);
        List<Receipt> matches = new ArrayList<>();
        for (Receipt receipt : history) {
            if (receipt.getRegistration().equals(target)) {
                matches.add(receipt);
            }
        }
        return Collections.unmodifiableList(matches);
    }

    // Finds one receipt by session ID, or returns Optional.empty() if not found
    public Optional<Receipt> find(long sessionId) {
        for (Receipt receipt : history) {
            if (receipt.getSessionId() == sessionId) {
                return Optional.of(receipt);
            }
        }
        return Optional.empty();
    }

    // Adds up total sessions, total kWh, and total rupees across all receipts
    public Totals totals() {
        long count = 0;
        long energy = 0;
        long revenue = 0;

        for (Receipt receipt : history) {
            count++;
            energy = energy + receipt.getDeliveredKwh();
            revenue = revenue + receipt.getTotalRupees();
        }
        return new Totals(count, energy, revenue);
    }

    // Groups totals by finish date in sorted date order using TreeMap
    public Map<LocalDate, Totals> totalsByDate() {
        Map<LocalDate, Totals> grouped = new TreeMap<>();

        for (Receipt receipt : history) {
            LocalDate date = receipt.getFinishedAt().toLocalDate();
            Totals oldTotals = grouped.get(date);

            if (oldTotals == null) {
                grouped.put(date, new Totals(1, receipt.getDeliveredKwh(), receipt.getTotalRupees()));
            } else {
                long newCount = oldTotals.count() + 1;
                long newEnergy = oldTotals.energyKwh() + receipt.getDeliveredKwh();
                long newRevenue = oldTotals.revenueRupees() + receipt.getTotalRupees();
                grouped.put(date, new Totals(newCount, newEnergy, newRevenue));
            }
        }
        return Collections.unmodifiableMap(grouped);
    }

    /**
     * Searches receipts using optional filters (registration, finish date, charger type),
     * sorted by descending session ID, then paginated (1-based page index).
     */
    public List<Receipt> search(String registration,
                                LocalDate finishedDate,
                                Charger.Type type,
                                int page,
                                int pageSize) {
        if (page < 1) {
            throw new IllegalArgumentException("Page must be at least 1.");
        }
        if (pageSize < 1) {
            throw new IllegalArgumentException("Page size must be at least 1.");
        }

        // Null or blank registration skips the registration filter.
        // TODO(Member 1 integration): swap to VehicleRegistrationValidator.normalize when added.
        String normalizedReg = null;
        if (registration != null && !registration.trim().isEmpty()) {
            normalizedReg = normalizeRegistration(registration);
        }
        final String regFilter = normalizedReg;

        long offset = (page - 1L) * pageSize;

        return history.stream()
                .filter(receipt -> regFilter == null || receipt.getRegistration().equals(regFilter))
                .filter(receipt -> finishedDate == null
                        || receipt.getFinishedAt().toLocalDate().equals(finishedDate))
                .filter(receipt -> type == null || receipt.getType() == type)
                .sorted((left, right) -> Long.compare(right.getSessionId(), left.getSessionId()))
                .skip(offset)
                .limit(pageSize)
                .toList();
    }

    /**
     * Returns one normalized registration per vehicle in alphabetical order.
     */
    public List<String> uniqueRegistrations() {
        return history.stream()
                .map(Receipt::getRegistration)
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * Returns up to {@code limit} highest-cost receipts, breaking equal-cost ties
     * by ascending session ID using SessionCostComparator.
     */
    public List<Receipt> topByCost(int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("Limit cannot be negative.");
        }
        if (limit == 0) {
            return Collections.emptyList();
        }
        return history.stream()
                .sorted(new SessionCostComparator())
                .limit(limit)
                .toList();
    }

    private static String normalizeRegistration(String registration) {
        if (registration == null || registration.trim().isEmpty()) {
            throw new IllegalArgumentException("Registration must not be blank.");
        }
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < registration.length(); i++) {
            char ch = registration.charAt(i);
            if (!Character.isWhitespace(ch) && ch != '-') {
                cleaned.append(ch);
            }
        }
        String normalized = cleaned.toString().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Registration must not be blank.");
        }
        return normalized;
    }
}
