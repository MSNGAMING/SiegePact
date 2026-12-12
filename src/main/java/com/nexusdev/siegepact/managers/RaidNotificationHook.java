package com.nexusdev.siegepact.managers;

import java.util.UUID;

/**
 * Decoupled notification callback for external integrations (e.g., Phase 3 Discord webhooks).
 */
public interface RaidNotificationHook {

    RaidNotificationHook NO_OP = new RaidNotificationHook() {
        @Override
        public void onSiegeStarted(UUID attackerUuid, String attackerName, UUID defenderUuid, String defenderName, String worldName, int chunkX, int chunkZ, long durationMillis) {
        }

        @Override
        public void onRaiderEnabled(UUID playerUuid, String playerName) {
        }
    };

    void onSiegeStarted(
            UUID attackerUuid,
            String attackerName,
            UUID defenderUuid,
            String defenderName,
            String worldName,
            int chunkX,
            int chunkZ,
            long durationMillis
    );

    void onRaiderEnabled(UUID playerUuid, String playerName);
}