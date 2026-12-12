package com.nexusdev.siegepact.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Immutable, startup-validated configuration snapshot.
 */
public final class PluginConfig {

    private final String databaseFile;
    private final int poolSize;
    private final int busyTimeoutMs;

    private final int baseMaxChunks;
    private final int raiderBonusChunks;
    private final Set<String> disabledWorlds;
    private final int visualizerDurationSeconds;
    private final long visualizerIntervalTicks;
    private final double visualizerParticleSpacing;

    private final long warmupMillis;
    private final long minRaiderDurationMillis;
    private final long siegeDurationMillis;
    private final boolean broadcastRaiderOptIn;
    private final boolean allowPvpInPeacefulClaims;
    private final long auditLogThrottleMillis;
    private final boolean offlineRaidProtectionEnabled;
    private final long logoutGraceMillis;

    private final long denialMessageCooldownMillis;
    private final boolean allowUnattributedExplosionsOnRaiders;
    private final boolean preventFireSpreadInPeaceful;
    private final boolean preventMobGriefInPeaceful;

    private final boolean discordEnabled;
    private final String discordWebhookUrl;
    private final boolean discordNotifyOnSiegeStart;
    private final boolean discordNotifyOnRaiderEnable;
    private final int discordEmbedColorSiege;
    private final int discordEmbedColorRaider;

    private final String prefix;
    private final Map<String, String> messages;

    private PluginConfig(
            String databaseFile,
            int poolSize,
            int busyTimeoutMs,
            int baseMaxChunks,
            int raiderBonusChunks,
            Set<String> disabledWorlds,
            int visualizerDurationSeconds,
            long visualizerIntervalTicks,
            double visualizerParticleSpacing,
            long warmupMillis,
            long minRaiderDurationMillis,
            long siegeDurationMillis,
            boolean broadcastRaiderOptIn,
            boolean allowPvpInPeacefulClaims,
            long auditLogThrottleMillis,
            boolean offlineRaidProtectionEnabled,
            long logoutGraceMillis,
            long denialMessageCooldownMillis,
            boolean allowUnattributedExplosionsOnRaiders,
            boolean preventFireSpreadInPeaceful,
            boolean preventMobGriefInPeaceful,
            boolean discordEnabled,
            String discordWebhookUrl,
            boolean discordNotifyOnSiegeStart,
            boolean discordNotifyOnRaiderEnable,
            int discordEmbedColorSiege,
            int discordEmbedColorRaider,
            String prefix,
            Map<String, String> messages
    ) {
        this.databaseFile = databaseFile;
        this.poolSize = poolSize;
        this.busyTimeoutMs = busyTimeoutMs;
        this.baseMaxChunks = baseMaxChunks;
        this.raiderBonusChunks = raiderBonusChunks;
        this.disabledWorlds = Collections.unmodifiableSet(disabledWorlds);
        this.visualizerDurationSeconds = visualizerDurationSeconds;
        this.visualizerIntervalTicks = visualizerIntervalTicks;
        this.visualizerParticleSpacing = visualizerParticleSpacing;
        this.warmupMillis = warmupMillis;
        this.minRaiderDurationMillis = minRaiderDurationMillis;
        this.siegeDurationMillis = siegeDurationMillis;
        this.broadcastRaiderOptIn = broadcastRaiderOptIn;
        this.allowPvpInPeacefulClaims = allowPvpInPeacefulClaims;
        this.auditLogThrottleMillis = auditLogThrottleMillis;
        this.offlineRaidProtectionEnabled = offlineRaidProtectionEnabled;
        this.logoutGraceMillis = logoutGraceMillis;
        this.denialMessageCooldownMillis = denialMessageCooldownMillis;
        this.allowUnattributedExplosionsOnRaiders = allowUnattributedExplosionsOnRaiders;
        this.preventFireSpreadInPeaceful = preventFireSpreadInPeaceful;
        this.preventMobGriefInPeaceful = preventMobGriefInPeaceful;
        this.discordEnabled = discordEnabled;
        this.discordWebhookUrl = discordWebhookUrl;
        this.discordNotifyOnSiegeStart = discordNotifyOnSiegeStart;
        this.discordNotifyOnRaiderEnable = discordNotifyOnRaiderEnable;
        this.discordEmbedColorSiege = discordEmbedColorSiege;
        this.discordEmbedColorRaider = discordEmbedColorRaider;
        this.prefix = prefix;
        this.messages = Collections.unmodifiableMap(messages);
    }

    public static PluginConfig load(FileConfiguration cfg, Logger logger) {
        Objects.requireNonNull(cfg, "cfg cannot be null");
        Objects.requireNonNull(logger, "logger cannot be null");

        String dbFile = cfg.getString("storage.database-file", "siegepact.db");
        if (dbFile == null || dbFile.isBlank()) {
            logger.warning("[Config] 'storage.database-file' was blank; defaulting to 'siegepact.db'.");
            dbFile = "siegepact.db";
        }
        int poolSize = clampInt(cfg.getInt("storage.pool-size", 1), 1, 8, "storage.pool-size", logger);
        int busyTimeout = clampInt(cfg.getInt("storage.busy-timeout-ms", 5000), 1000, 60000, "storage.busy-timeout-ms", logger);

        int baseMaxChunks = clampInt(cfg.getInt("claims.base-max-chunks", 12), 1, 10000, "claims.base-max-chunks", logger);
        int raiderBonusChunks = clampInt(cfg.getInt("claims.raider-bonus-chunks", 6), 0, 10000, "claims.raider-bonus-chunks", logger);

        Set<String> disabledWorlds = new HashSet<>();
        List<String> rawWorlds = cfg.getStringList("claims.disabled-worlds");
        for (String worldName : rawWorlds) {
            if (worldName != null && !worldName.isBlank()) {
                disabledWorlds.add(worldName.toLowerCase(Locale.ROOT));
            }
        }

        int vizDuration = clampInt(cfg.getInt("claims.visualizer.duration-seconds", 15), 3, 120, "claims.visualizer.duration-seconds", logger);
        long vizInterval = clampInt(cfg.getInt("claims.visualizer.interval-ticks", 10), 2, 40, "claims.visualizer.interval-ticks", logger);
        double vizSpacing = cfg.getDouble("claims.visualizer.particle-spacing", 1.0);
        if (vizSpacing < 0.25 || vizSpacing > 4.0) {
            logger.warning("[Config] 'claims.visualizer.particle-spacing' (" + vizSpacing + ") out of bounds [0.25..4.0]; clamping to 1.0.");
            vizSpacing = 1.0;
        }

        int warmupMinutes = clampInt(cfg.getInt("raid.warmup-minutes", 5), 0, 1440, "raid.warmup-minutes", logger);
        int minRaiderHours = clampInt(cfg.getInt("raid.min-raider-duration-hours", 24), 0, 720, "raid.min-raider-duration-hours", logger);
        int siegeMinutes = clampInt(cfg.getInt("raid.siege-duration-minutes", 30), 1, 1440, "raid.siege-duration-minutes", logger);
        boolean broadcastOptIn = cfg.getBoolean("raid.broadcast-raider-opt-in", true);
        boolean allowPvpPeaceful = cfg.getBoolean("raid.allow-pvp-in-peaceful-claims", false);
        int auditThrottleSec = clampInt(cfg.getInt("raid.audit-log-throttle-seconds", 10), 1, 300, "raid.audit-log-throttle-seconds", logger);
        boolean offlineProtection = cfg.getBoolean("raid.offline-raid-protection.enabled", true);
        int logoutGraceMinutes = clampInt(cfg.getInt("raid.offline-raid-protection.logout-grace-minutes", 15), 0, 1440, "raid.offline-raid-protection.logout-grace-minutes", logger);

        int denyCooldownSec = clampInt(cfg.getInt("protection.denial-message-cooldown-seconds", 2), 0, 60, "protection.denial-message-cooldown-seconds", logger);
        boolean allowUnattributed = cfg.getBoolean("protection.explosions.allow-unattributed-on-raiders", false);
        boolean preventFire = cfg.getBoolean("protection.prevent-fire-spread-in-peaceful", true);
        boolean preventMobGrief = cfg.getBoolean("protection.prevent-mob-grief-in-peaceful", true);

        boolean discordEnabled = cfg.getBoolean("discord.enabled", false);
        String webhookUrl = cfg.getString("discord.webhook-url", "");
        if (discordEnabled && !isValidHttpsUrl(webhookUrl)) {
            logger.warning("[Config] 'discord.enabled' is true, but 'discord.webhook-url' is missing or not a valid HTTPS URL. Disabling Discord integration.");
            discordEnabled = false;
        }
        boolean discordNotifySiege = cfg.getBoolean("discord.notify-on-siege-start", true);
        boolean discordNotifyRaider = cfg.getBoolean("discord.notify-on-raider-enable", true);
        int colorSiege = clampInt(cfg.getInt("discord.embed-color-siege", 15548997), 0, 0xFFFFFF, "discord.embed-color-siege", logger);
        int colorRaider = clampInt(cfg.getInt("discord.embed-color-raider", 15105570), 0, 0xFFFFFF, "discord.embed-color-raider", logger);

        Map<String, String> messageMap = new HashMap<>();
        ConfigurationSection msgSection = cfg.getConfigurationSection("messages");
        if (msgSection == null) {
            logger.warning("[Config] 'messages' section missing in config.yml; fallback strings will be used.");
        } else {
            for (String key : msgSection.getKeys(false)) {
                String value = msgSection.getString(key);
                if (value != null) {
                    messageMap.put(key, value);
                }
            }
        }
        String prefix = messageMap.getOrDefault("prefix", "<dark_gray>[<red><bold>SiegePact</bold></red><dark_gray>] <reset>");

        return new PluginConfig(
                dbFile,
                poolSize,
                busyTimeout,
                baseMaxChunks,
                raiderBonusChunks,
                disabledWorlds,
                vizDuration,
                vizInterval,
                vizSpacing,
                warmupMinutes * 60_000L,
                minRaiderHours * 3_600_000L,
                siegeMinutes * 60_000L,
                broadcastOptIn,
                allowPvpPeaceful,
                auditThrottleSec * 1_000L,
                offlineProtection,
                logoutGraceMinutes * 60_000L,
                denyCooldownSec * 1_000L,
                allowUnattributed,
                preventFire,
                preventMobGrief,
                discordEnabled,
                webhookUrl == null ? "" : webhookUrl.trim(),
                discordNotifySiege,
                discordNotifyRaider,
                colorSiege,
                colorRaider,
                prefix,
                messageMap
        );
    }

    private static int clampInt(int value, int min, int max, String path, Logger logger) {
        if (value < min) {
            logger.warning("[Config] '" + path + "' (" + value + ") is below minimum " + min + "; clamping to " + min + ".");
            return min;
        }
        if (value > max) {
            logger.warning("[Config] '" + path + "' (" + value + ") exceeds maximum " + max + "; clamping to " + max + ".");
            return max;
        }
        return value;
    }

    private static boolean isValidHttpsUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public String getDatabaseFile() { return databaseFile; }
    public int getPoolSize() { return poolSize; }
    public int getBusyTimeoutMs() { return busyTimeoutMs; }
    public int getBaseMaxChunks() { return baseMaxChunks; }
    public int getRaiderBonusChunks() { return raiderBonusChunks; }
    public boolean isWorldDisabled(String worldName) { return worldName != null && disabledWorlds.contains(worldName.toLowerCase(Locale.ROOT)); }
    public Set<String> getDisabledWorlds() { return disabledWorlds; }
    public int getVisualizerDurationSeconds() { return visualizerDurationSeconds; }
    public long getVisualizerIntervalTicks() { return visualizerIntervalTicks; }
    public double getVisualizerParticleSpacing() { return visualizerParticleSpacing; }
    public long getWarmupMillis() { return warmupMillis; }
    public long getMinRaiderDurationMillis() { return minRaiderDurationMillis; }
    public long getSiegeDurationMillis() { return siegeDurationMillis; }
    public boolean isBroadcastRaiderOptIn() { return broadcastRaiderOptIn; }
    public boolean isAllowPvpInPeacefulClaims() { return allowPvpInPeacefulClaims; }
    public long getAuditLogThrottleMillis() { return auditLogThrottleMillis; }
    public boolean isOfflineRaidProtectionEnabled() { return offlineRaidProtectionEnabled; }
    public long getLogoutGraceMillis() { return logoutGraceMillis; }
    public long getDenialMessageCooldownMillis() { return denialMessageCooldownMillis; }
    public boolean isAllowUnattributedExplosionsOnRaiders() { return allowUnattributedExplosionsOnRaiders; }
    public boolean isPreventFireSpreadInPeaceful() { return preventFireSpreadInPeaceful; }
    public boolean isPreventMobGriefInPeaceful() { return preventMobGriefInPeaceful; }
    public boolean isDiscordEnabled() { return discordEnabled; }
    public String getDiscordWebhookUrl() { return discordWebhookUrl; }
    public boolean isDiscordNotifyOnSiegeStart() { return discordNotifyOnSiegeStart; }
    public boolean isDiscordNotifyOnRaiderEnable() { return discordNotifyOnRaiderEnable; }
    public int getDiscordEmbedColorSiege() { return discordEmbedColorSiege; }
    public int getDiscordEmbedColorRaider() { return discordEmbedColorRaider; }
    public String getPrefix() { return prefix; }
    public String getRawMessage(String key, String fallback) { return messages.getOrDefault(key, fallback); }
}