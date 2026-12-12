package com.pierchala.desktopclient.db;

import com.pierchala.desktopclient.model.SyncLogEntry;

import java.sql.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class SyncLogDao {

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public void insertLog(String triggerType, String status, int pushedCount, int pulledCount, String details) {
        String sql = "INSERT INTO sync_logs (timestamp, trigger_type, status, pushed_count, pulled_count, details) VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, FORMATTER.format(Instant.now()));
            ps.setString(2, triggerType);
            ps.setString(3, status);
            ps.setInt(4, pushedCount);
            ps.setInt(5, pulledCount);
            ps.setString(6, details);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to insert sync log entry", e);
        }
    }

    public List<SyncLogEntry> findRecent(int limit) {
        List<SyncLogEntry> logs = new ArrayList<>();
        String sql = "SELECT id, timestamp, trigger_type, status, pushed_count, pulled_count, details FROM sync_logs ORDER BY id DESC LIMIT ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    logs.add(new SyncLogEntry(
                            rs.getLong("id"),
                            rs.getString("timestamp"),
                            rs.getString("trigger_type"),
                            rs.getString("status"),
                            rs.getInt("pushed_count"),
                            rs.getInt("pulled_count"),
                            rs.getString("details")
                    ));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to fetch sync logs", e);
        }
        return logs;
    }

    public void clearAll() {
        try (Connection conn = DatabaseManager.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("DELETE FROM sync_logs");
        } catch (SQLException e) {
            throw new RuntimeException("Failed to clear sync logs", e);
        }
    }
}