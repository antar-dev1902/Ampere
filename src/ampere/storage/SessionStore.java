package ampere.storage;

import ampere.charger.Charger;
import ampere.session.Receipt;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Saves and loads completed receipts in a database table using plain JDBC.
 * Use one instance for the main history table and another for the backup table.
 */
public class SessionStore {

    private final String table;

    public SessionStore(String table) {
        if (table == null || table.isBlank()) {
            throw new IllegalArgumentException("Table name is required.");
        }
        this.table = table;
    }

    // Loads all receipts from the table (empty list if the table has no rows)
    public List<Receipt> load() throws SQLException {
        String sql = "SELECT session_id, registration, driver_name, bay_id, type, started_at, "
                + "finished_at, delivered_kwh, rate_per_kwh, total_rupees FROM " + table
                + " ORDER BY session_id";

        List<Receipt> loaded = new ArrayList<>();
        try (Connection connection = Database.connect();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                try {
                    loaded.add(new Receipt(
                            rs.getLong("session_id"),
                            rs.getString("registration"),
                            rs.getString("driver_name"),
                            rs.getString("bay_id"),
                            Charger.Type.valueOf(rs.getString("type")),
                            LocalDateTime.parse(rs.getString("started_at")),
                            LocalDateTime.parse(rs.getString("finished_at")),
                            rs.getInt("delivered_kwh"),
                            rs.getInt("rate_per_kwh"),
                            rs.getLong("total_rupees")));
                } catch (RuntimeException e) {
                    throw new SQLException("Bad row in table " + table + ": " + e.getMessage(), e);
                }
            }
        }
        return Collections.unmodifiableList(loaded);
    }

    // Replaces the table contents with the given receipts (all or nothing)
    public void save(List<Receipt> receipts) throws SQLException {
        if (receipts == null) {
            throw new IllegalArgumentException("Receipts list must not be null.");
        }
        List<Receipt> copy = new ArrayList<>(receipts);

        String insert = "INSERT INTO " + table + " (session_id, registration, driver_name, bay_id, type, "
                + "started_at, finished_at, delivered_kwh, rate_per_kwh, total_rupees) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection connection = Database.connect()) {
            connection.setAutoCommit(false);
            try {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("DELETE FROM " + table);
                }
                try (PreparedStatement ps = connection.prepareStatement(insert)) {
                    for (Receipt receipt : copy) {
                        ps.setLong(1, receipt.getSessionId());
                        ps.setString(2, receipt.getRegistration());
                        ps.setString(3, receipt.getDriverName());
                        ps.setString(4, receipt.getBayId());
                        ps.setString(5, receipt.getType().name());
                        ps.setString(6, receipt.getStartedAt().toString());
                        ps.setString(7, receipt.getFinishedAt().toString());
                        ps.setInt(8, receipt.getDeliveredKwh());
                        ps.setInt(9, receipt.getRatePerKwh());
                        ps.setLong(10, receipt.getTotalRupees());
                        ps.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }
}
