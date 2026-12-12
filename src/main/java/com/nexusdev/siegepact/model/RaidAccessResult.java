package com.nexusdev.siegepact.model;

/**
 * Result of evaluating the Mutual Consent Matrix for an action inside a claim.
 */
public enum RaidAccessResult {
    /** Actor is the claim owner or explicitly trusted in this claim. */
    ALLOWED_TRUSTED,
    /** Both actor and defender are RAIDERs (and defender is not offline-protected). */
    ALLOWED_MUTUAL_RAID,
    /** Claim belongs to a PEACEFUL player; blocked for all untrusted actors and explosions. */
    DENIED_PEACEFUL_CLAIM,
    /** Actor is PEACEFUL attempting to interact/grief inside a RAIDER's claim. */
    DENIED_PEACEFUL_ACTOR,
    /** Claim belongs to an offline RAIDER whose grace period elapsed without active Siege Lock. */
    DENIED_OFFLINE_PROTECTED,
    /** Unattributed explosion blocked against a RAIDER claim by config policy. */
    DENIED_UNATTRIBUTED;

    public boolean isAllowed() {
        return this == ALLOWED_TRUSTED || this == ALLOWED_MUTUAL_RAID;
    }

    public boolean triggersSiegeLock() {
        return this == ALLOWED_MUTUAL_RAID;
    }
}