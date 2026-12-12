package com.nexusdev.siegepact.model;

import java.util.Locale;

/**
 * Trust tiers within a claimed chunk.
 * MEMBER can build, interact, and access containers.
 * MANAGER can additionally trust/untrust MEMBERs in that chunk.
 */
public enum TrustRole {
    MEMBER,
    MANAGER;

    public static TrustRole fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return MEMBER;
        }
        try {
            return TrustRole.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return MEMBER;
        }
    }
}