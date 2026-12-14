package ampere.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Simple JDBC helper: opens connections and creates the tables on first use.
 *
 * Default database is SQLite (a single file, no server needed): jdbc:sqlite:data/ampere.db
 * To use MySQL instead, change URL, USER and PASSWORD below (and put the MySQL driver jar
 * on the classpath), for example:
 *   URL      = "jdbc:mysql://localhost:3306/ampere"
 *   USER     = "root"
 *   PASSWORD = "your-password"
 */
public class Database {

    private static final String URL = "jdbc:sqlite:data/ampere.db";
    private static final String USER = "";
    private static final String PASSWORD = "";

    // Every table that stores receipts uses the same columns
    public static final String SESSIONS_TABLE = "sessions";
    public static final String BACKUP_TABLE = "sessions_backup";
    public static final String EXPORTS_TABLE = "receipt_exports";

    // Opens a new connection (one per operation, so it is safe to use from any thread)
    public static Connection connect() throws SQLException {
        if (USER.isEmpty()) {
            return DriverManager.getConnection(URL);
        }
        return DriverManager.getConnection(URL, USER, PASSWORD);
    }

    // Creates the tables if they do not exist yet
    public static void createTables() throws SQLException {
        new java.io.File("data").mkdirs(); // SQLite needs this folder to exist (not needed for MySQL)
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.executeUpdate(receiptTable(SESSIONS_TABLE));
            statement.executeUpdate(receiptTable(BACKUP_TABLE));
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + EXPORTS_TABLE + " ("
                    + "session_id BIGINT PRIMARY KEY, "
                    + "summary VARCHAR(2000) NOT NULL, "
                    + "exported_at VARCHAR(30) NOT NULL)");
        }
    }

    private static String receiptTable(String name) {
        return "CREATE TABLE IF NOT EXISTS " + name + " ("
                + "session_id BIGINT PRIMARY KEY, "
                + "registration VARCHAR(20) NOT NULL, "
                + "driver_name VARCHAR(100) NOT NULL, "
                + "bay_id VARCHAR(20) NOT NULL, "
                + "type VARCHAR(10) NOT NULL, "
                + "started_at VARCHAR(30) NOT NULL, "
                + "finished_at VARCHAR(30) NOT NULL, "
                + "delivered_kwh INT NOT NULL, "
                + "rate_per_kwh INT NOT NULL, "
                + "total_rupees BIGINT NOT NULL)";
    }
}
