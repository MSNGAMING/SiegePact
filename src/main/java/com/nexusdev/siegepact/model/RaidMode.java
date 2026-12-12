package com.nexusdev.siegepact.model;

import java.util.Locale;

/**
 * Mutual opt-in raid stance persisted per player.
 */
public enum RaidMode {
    PEACEFUL,
    RAIDER;

    public static RaidMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return PEACEFUL;
        }
        try {
            return RaidMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return PEACEFUL;
        }
    }
}