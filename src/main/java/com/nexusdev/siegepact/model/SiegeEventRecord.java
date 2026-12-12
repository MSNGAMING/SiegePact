package com.nexusdev.siegepact.model;

import java.util.UUID;

/**
 * Immutable audit record persisted to the siege_events SQLite table.
 */
public record SiegeEventRecord(
        UUID attackerUuid,
        UUID defenderUuid,
        UUID worldUuid,
        int chunkX,
        int chunkZ,
        String action,
        long createdAt
) {
}