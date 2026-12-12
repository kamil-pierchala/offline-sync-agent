package com.pierchala.desktopclient.model;

public record SyncLogEntry(
        long id,
        String timestamp,
        String triggerType,
        String status,
        int pushedCount,
        int pulledCount,
        String details
) {
}