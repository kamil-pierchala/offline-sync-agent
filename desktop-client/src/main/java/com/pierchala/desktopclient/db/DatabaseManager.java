package com.pierchala.desktopclient.db;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

public class DatabaseManager {

    private static String dbUrl = "jdbc:sqlite:client_storage.db";

    public static void setDatabaseFile(String fileName) {
        dbUrl = "jdbc:sqlite:" + fileName;
    }

    public static Connection getConnection() throws SQLException {
        return DriverManager.getConnection(dbUrl);
    }

    public static Path getDatabaseFilePath() {
        String rawPath = dbUrl.startsWith("jdbc:sqlite:")
                ? dbUrl.substring("jdbc:sqlite:".length())
                : "client_storage.db";
        return Paths.get(rawPath).toAbsolutePath();
    }

    public static void flushCheckpoint() {
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA wal_checkpoint(TRUNCATE);");
        } catch (SQLException ignored) {
            // Safe to ignore if database is not using WAL mode
        }
    }

    public static void initializeDatabase() {
        String createOrdersTableSql = """
            CREATE TABLE IF NOT EXISTS orders (
                id TEXT PRIMARY KEY,
                order_number TEXT NOT NULL,
                customer_name TEXT NOT NULL,
                total_amount NUMERIC NOT NULL,
                status TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                version INTEGER NOT NULL DEFAULT 1,
                sync_status TEXT NOT NULL
            );
            """;

        String createOrderItemsTableSql = """
            CREATE TABLE IF NOT EXISTS order_items (
                id TEXT PRIMARY KEY,
                order_id TEXT NOT NULL,
                product_name TEXT NOT NULL,
                quantity INTEGER NOT NULL,
                unit_price NUMERIC NOT NULL,
                FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE
            );
            """;

        String createMetadataTableSql = """
            CREATE TABLE IF NOT EXISTS sync_metadata (
                key TEXT PRIMARY KEY,
                val TEXT NOT NULL
            );
            """;

        String createProductsTableSql = """
            CREATE TABLE IF NOT EXISTS products (
                id TEXT PRIMARY KEY,
                product_code TEXT NOT NULL UNIQUE,
                name TEXT NOT NULL,
                unit_price NUMERIC NOT NULL,
                stock_quantity INTEGER NOT NULL,
                updated_at TEXT NOT NULL
            );
            """;

        String createCustomersTableSql = """
                CREATE TABLE IF NOT EXISTS customers (
                id TEXT PRIMARY KEY,
                company_name TEXT NOT NULL,
                tax_id TEXT NOT NULL UNIQUE,
                email TEXT NOT NULL,
                city TEXT NOT NULL,
                updated_at TEXT NOT NULL
                );
                """;

        String createSyncLogsTableSql = """
            CREATE TABLE IF NOT EXISTS sync_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp TEXT NOT NULL,
                trigger_type TEXT NOT NULL,
                status TEXT NOT NULL,
                pushed_count INTEGER NOT NULL DEFAULT 0,
                pulled_count INTEGER NOT NULL DEFAULT 0,
                details TEXT
            );
            """;

        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = ON;");
            stmt.execute(createOrdersTableSql);
            stmt.execute(createOrderItemsTableSql);
            stmt.execute(createMetadataTableSql);
            stmt.execute(createProductsTableSql);
            stmt.execute(createCustomersTableSql);
            stmt.execute(createSyncLogsTableSql);
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize SQLite database", e);
        }
    }
}