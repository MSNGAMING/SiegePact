package com.nexusdev.siegepact.model;

import java.util.Objects;
import java.util.UUID;

/**
 * Thread-safe per-player raid state persisted to SQLite.
 * Stores lastKnownName so region and global tick threads never perform blocking OfflinePlayer disk I/O.
 */
public final class RaidProfile {

    private final UUID uuid;
    private volatile String lastKnownName;
    private volatile RaidMode mode;
    private volatile long modeChangedAt;
    private volatile long warmupUntil;
    private volatile long siegeUntil;
    private volatile long lastLogoutAt;

    public RaidProfile(
            UUID uuid,
            String lastKnownName,
            RaidMode mode,
            long modeChangedAt,
            long warmupUntil,
            long siegeUntil,
            long lastLogoutAt
    ) {
        this.uuid = Objects.requireNonNull(uuid, "uuid cannot be null");
        this.lastKnownName = (lastKnownName != null && !lastKnownName.isBlank()) ? lastKnownName : null;
        this.mode = Objects.requireNonNull(mode, "mode cannot be null");
        this.modeChangedAt = modeChangedAt;
        this.warmupUntil = warmupUntil;
        this.siegeUntil = siegeUntil;
        this.lastLogoutAt = lastLogoutAt;
    }

    public static RaidProfile createDefault(UUID uuid) {
        return new RaidProfile(uuid, null, RaidMode.PEACEFUL, 0L, 0L, 0L, 0L);
    }

    public UUID getUuid() {
        return uuid;
    }

    public String getLastKnownName() {
        return lastKnownName;
    }

    public RaidMode getMode() {
        return mode;
    }

    public long getModeChangedAt() {
        return modeChangedAt;
    }

    public long getWarmupUntil() {
        return warmupUntil;
    }

    public long getSiegeUntil() {
        return siegeUntil;
    }

    public long getLastLogoutAt() {
        return lastLogoutAt;
    }

    public boolean hasActiveTimer() {
        return warmupUntil > 0L || siegeUntil > 0L;
    }

    public boolean isUnderSiege(long now) {
        return siegeUntil > now;
    }

    public boolean isWarmingUp(long now) {
        return mode == RaidMode.PEACEFUL && warmupUntil > now;
    }

    public long getRemainingSiegeMillis(long now) {
        return Math.max(0L, siegeUntil - now);
    }

    public long getRemainingWarmupMillis(long now) {
        if (mode != RaidMode.PEACEFUL) {
            return 0L;
        }
        return Math.max(0L, warmupUntil - now);
    }

    public long getRemainingOptOutCooldownMillis(long now, long minDurationMillis) {
        if (mode != RaidMode.RAIDER || minDurationMillis <= 0L) {
            return 0L;
        }
        long unlockAt = modeChangedAt + minDurationMillis;
        return Math.max(0L, unlockAt - now);
    }

    public synchronized boolean updateLastKnownName(String name) {
        if (name == null || name.isBlank() || name.equals(this.lastKnownName)) {
            return false;
        }
        this.lastKnownName = name;
        return true;
    }

    public synchronized void startWarmup(long warmupEndMillis) {
        this.warmupUntil = warmupEndMillis;
    }

    public synchronized void cancelWarmup() {
        this.warmupUntil = 0L;
    }

    public synchronized void promoteToRaider(long now) {
        this.mode = RaidMode.RAIDER;
        this.modeChangedAt = now;
        this.warmupUntil = 0L;
    }

    public synchronized void switchToPeaceful(long now) {
        this.mode = RaidMode.PEACEFUL;
        this.modeChangedAt = now;
        this.warmupUntil = 0L;
        this.siegeUntil = 0L;
    }

    public synchronized void clearCooldownAndSiege() {
        this.modeChangedAt = 0L;
        this.siegeUntil = 0L;
    }

    public synchronized boolean applySiegeLock(long now, long newSiegeUntil) {
        boolean wasUnderSiege = this.siegeUntil > now;
        if (newSiegeUntil > this.siegeUntil) {
            this.siegeUntil = newSiegeUntil;
        }
        return !wasUnderSiege;
    }

    public synchronized boolean expireSiegeIfElapsed(long now) {
        if (this.siegeUntil > 0L && now >= this.siegeUntil) {
            this.siegeUntil = 0L;
            return true;
        }
        return false;
    }

    public synchronized boolean completeWarmupIfElapsed(long now) {
        if (this.mode == RaidMode.PEACEFUL && this.warmupUntil > 0L && now >= this.warmupUntil) {
            this.mode = RaidMode.RAIDER;
            this.modeChangedAt = now;
            this.warmupUntil = 0L;
            return true;
        }
        return false;
    }

    public synchronized void recordLogout(long now) {
        this.lastLogoutAt = now;
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(uuid, lastKnownName, mode, modeChangedAt, warmupUntil, siegeUntil, lastLogoutAt);
    }

    public record Snapshot(
            UUID uuid,
            String lastKnownName,
            RaidMode mode,
            long modeChangedAt,
            long warmupUntil,
            long siegeUntil,
            long lastLogoutAt
    ) {
    }
}