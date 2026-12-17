package ampere.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Opens MySQL connections and creates the tables on first use.
 */
public class Database {

    private static final String URL =
            System.getenv().getOrDefault("AMPERE_DB_URL", "jdbc:mysql://localhost:3306/ampere"
                    + "?createDatabaseIfNotExist=true&connectTimeout=5000&socketTimeout=5000");
    private static final String USER = System.getenv().getOrDefault("AMPERE_DB_USER", "root");
    private static String password = System.getenv("AMPERE_DB_PASSWORD");

    // Every table that stores receipts uses the same columns
    public static final String SESSIONS_TABLE = "sessions";
    public static final String BACKUP_TABLE = "sessions_backup";
    public static final String EXPORTS_TABLE = "receipt_exports";

    // Opens a new connection (one per operation, so it is safe to use from any thread)
    public static Connection connect() throws SQLException {
        return DriverManager.getConnection(URL, USER, password);
    }

    // MySQL gives each accepted request a unique ID, even in two open terminals.
    public static long nextSessionId() {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO session_ids () VALUES ()", Statement.RETURN_GENERATED_KEYS);
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
                throw new IllegalStateException("MySQL did not return a session ID.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not reserve a session ID: " + e.getMessage(), e);
        }
    }

    // Creates the tables if they do not exist yet
    public static void createTables() throws SQLException {
        if (password == null && System.console() != null) {
            char[] entered = System.console().readPassword("MySQL password for %s: ", USER);
            if (entered == null) {
                throw new SQLException("Password entry cancelled.");
            }
            password = new String(entered);
            java.util.Arrays.fill(entered, ' ');
        }

        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.executeUpdate(receiptTable(SESSIONS_TABLE));
            statement.executeUpdate(receiptTable(BACKUP_TABLE));
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + EXPORTS_TABLE + " ("
                    + "session_id BIGINT PRIMARY KEY, "
                    + "summary LONGTEXT NOT NULL, "
                    + "exported_at VARCHAR(30) NOT NULL)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS session_ids ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY)");
            // Start above existing IDs when upgrading an older database.
            for (String table : new String[] {SESSIONS_TABLE, BACKUP_TABLE, EXPORTS_TABLE}) {
                statement.executeUpdate("INSERT IGNORE INTO session_ids (id) "
                        + "SELECT MAX(session_id) FROM " + table + " HAVING MAX(session_id) IS NOT NULL");
            }
        }
    }

    private static String receiptTable(String name) {
        return "CREATE TABLE IF NOT EXISTS " + name + " ("
                + "session_id BIGINT PRIMARY KEY, "
                + "registration VARCHAR(20) NOT NULL, "
                + "driver_name LONGTEXT NOT NULL, "
                + "bay_id VARCHAR(20) NOT NULL, "
                + "type VARCHAR(10) NOT NULL, "
                + "started_at VARCHAR(30) NOT NULL, "
                + "finished_at VARCHAR(30) NOT NULL, "
                + "delivered_kwh INT NOT NULL, "
                + "rate_per_kwh INT NOT NULL, "
                + "total_rupees BIGINT NOT NULL)";
    }
}
