package com.nexusdev.siegepact.managers;

import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.RaidAccessResult;
import com.nexusdev.siegepact.model.RaidMode;
import com.nexusdev.siegepact.model.RaidProfile;
import com.nexusdev.siegepact.model.SiegeEventRecord;
import com.nexusdev.siegepact.storage.DatabaseManager;
import com.nexusdev.siegepact.utils.MessageService;
import com.nexusdev.siegepact.utils.TimeFormatter;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages mutual opt-in raid states, warmups, opt-out cooldowns, offline raid protection,
 * persisted Siege Locks, off-region-safe admin bypass cache, and Folia EntityScheduler ActionBars.
 */
public final class RaidStateManager {

    private final Plugin plugin;
    private final DatabaseManager database;
    private final MessageService messages;
    private final AtomicReference<PluginConfig> configRef;
    private final AtomicReference<RaidNotificationHook> notificationHook = new AtomicReference<>(RaidNotificationHook.NO_OP);

    private final ConcurrentHashMap<UUID, RaidProfile> profiles = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, String> knownNames = new ConcurrentHashMap<>();
    private final Set<UUID> activeTimerProfiles = ConcurrentHashMap.newKeySet();
    private final Set<UUID> onlinePlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> cachedAdminBypass = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, ScheduledTask> activeActionBarTasks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> auditLogThrottles = new ConcurrentHashMap<>();
    private final AtomicInteger tickCounter = new AtomicInteger(0);

    private ScheduledTask globalTickTask;

    public RaidStateManager(Plugin plugin, DatabaseManager database, MessageService messages, PluginConfig config) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.database = Objects.requireNonNull(database, "database cannot be null");
        this.messages = Objects.requireNonNull(messages, "messages cannot be null");
        this.configRef = new AtomicReference<>(Objects.requireNonNull(config, "config cannot be null"));
    }

    public void updateConfig(PluginConfig newConfig) {
        this.configRef.set(Objects.requireNonNull(newConfig, "newConfig cannot be null"));
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> refreshAdminBypass(player), null);
        }
    }

    public void setNotificationHook(RaidNotificationHook hook) {
        this.notificationHook.set(hook != null ? hook : RaidNotificationHook.NO_OP);
    }

    public void loadFromStorage() throws SQLException {
        List<RaidProfile> loaded = database.loadAllRaidProfiles();
        profiles.clear();
        activeTimerProfiles.clear();
        for (RaidProfile profile : loaded) {
            profiles.put(profile.getUuid(), profile);
            if (profile.getLastKnownName() != null) {
                knownNames.put(profile.getUuid(), profile.getLastKnownName());
            }
            if (profile.hasActiveTimer()) {
                activeTimerProfiles.add(profile.getUuid());
            }
        }
        seedOnlinePlayers();
        plugin.getLogger().info("Loaded " + loaded.size() + " raid profile(s) (" + activeTimerProfiles.size() + " active timer(s)).");
    }

    private void seedOnlinePlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            onlinePlayers.add(uuid);
            knownNames.put(uuid, player.getName());
            player.getScheduler().run(plugin, task -> {
                refreshAdminBypass(player);
                ensureProfileNamePersisted(uuid, player.getName());
                RaidProfile profile = profiles.get(uuid);
                if (profile != null) {
                    long now = System.currentTimeMillis();
                    if (profile.isWarmingUp(now) || profile.isUnderSiege(now)) {
                        activeTimerProfiles.add(uuid);
                        ensureActionBarTask(player);
                    }
                }
            }, null);
        }
    }

    public void startGlobalTick() {
        if (globalTickTask != null && !globalTickTask.isCancelled()) {
            globalTickTask.cancel();
        }
        this.globalTickTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(
                plugin,
                task -> tickActiveProfiles(),
                20L,
                20L
        );
    }

    private void tickActiveProfiles() {
        long now = System.currentTimeMillis();
        PluginConfig cfg = configRef.get();

        Iterator<UUID> iterator = activeTimerProfiles.iterator();
        while (iterator.hasNext()) {
            UUID uuid = iterator.next();
            RaidProfile profile = profiles.get(uuid);
            if (profile == null) {
                iterator.remove();
                continue;
            }

            if (profile.completeWarmupIfElapsed(now)) {
                database.saveRaidProfileAsync(profile.snapshot());
                String name = resolvePlayerName(uuid);

                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    online.getScheduler().run(plugin, t ->
                                    messages.send(online, "raid-enabled-self", "<prefix><red>Raider mode is now active!"),
                            null
                    );
                }

                if (cfg.isBroadcastRaiderOptIn()) {
                    messages.broadcast(
                            "raid-enabled-broadcast",
                            "<prefix><white><player></white> has entered <red>RAIDER</red> mode!",
                            Placeholder.unparsed("player", name)
                    );
                }

                notificationHook.get().onRaiderEnabled(uuid, name);
            }

            if (profile.expireSiegeIfElapsed(now)) {
                database.saveRaidProfileAsync(profile.snapshot());
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    online.getScheduler().run(plugin, t ->
                                    messages.send(online, "siege-expired", "<prefix><green>Your Siege Lock has expired."),
                            null
                    );
                }
            }

            if (!profile.hasActiveTimer()) {
                iterator.remove();
            }
        }

        if (tickCounter.incrementAndGet() % 60 == 0 && !auditLogThrottles.isEmpty()) {
            long expiryCutoff = now - cfg.getAuditLogThrottleMillis();
            auditLogThrottles.entrySet().removeIf(entry -> entry.getValue() < expiryCutoff);
        }
    }

    public RaidProfile getProfile(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid cannot be null");
        return profiles.computeIfAbsent(uuid, RaidProfile::createDefault);
    }

    public RaidMode getMode(UUID uuid) {
        if (uuid == null) {
            return RaidMode.PEACEFUL;
        }
        RaidProfile profile = profiles.get(uuid);
        return profile != null ? profile.getMode() : RaidMode.PEACEFUL;
    }

    public boolean isRaider(UUID uuid) {
        return getMode(uuid) == RaidMode.RAIDER;
    }

    public boolean isUnderSiege(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        RaidProfile profile = profiles.get(uuid);
        return profile != null && profile.isUnderSiege(System.currentTimeMillis());
    }

    public long getRemainingSiegeMillis(UUID uuid) {
        if (uuid == null) {
            return 0L;
        }
        RaidProfile profile = profiles.get(uuid);
        return profile != null ? profile.getRemainingSiegeMillis(System.currentTimeMillis()) : 0L;
    }

    public long getRemainingWarmupMillis(UUID uuid) {
        if (uuid == null) {
            return 0L;
        }
        RaidProfile profile = profiles.get(uuid);
        return profile != null ? profile.getRemainingWarmupMillis(System.currentTimeMillis()) : 0L;
    }

    public long getRemainingOptOutCooldownMillis(UUID uuid) {
        if (uuid == null) {
            return 0L;
        }
        RaidProfile profile = profiles.get(uuid);
        return profile != null
                ? profile.getRemainingOptOutCooldownMillis(System.currentTimeMillis(), configRef.get().getMinRaiderDurationMillis())
                : 0L;
    }

    public boolean isOnline(UUID uuid) {
        return uuid != null && (onlinePlayers.contains(uuid) || Bukkit.getPlayer(uuid) != null);
    }

    /**
     * MUST be called on the player's owning Folia entity/region thread.
     */
    public void refreshAdminBypass(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        if (player.hasPermission("siegepact.admin")) {
            cachedAdminBypass.add(player.getUniqueId());
        } else {
            cachedAdminBypass.remove(player.getUniqueId());
        }
    }

    /**
     * Lock-free admin bypass check safe on ANY Folia region thread (e.g., cross-region TNT explosions).
     */
    public boolean hasAdminBypassCached(UUID uuid) {
        return uuid != null && cachedAdminBypass.contains(uuid);
    }

    /**
     * Persists a player's username so Peaceful claim owners never display truncated UUIDs after restarts.
     */
    public void ensureProfileNamePersisted(UUID uuid, String name) {
        if (uuid == null || name == null || name.isBlank()) {
            return;
        }
        knownNames.put(uuid, name);
        RaidProfile profile = getProfile(uuid);
        if (profile.updateLastKnownName(name)) {
            database.saveRaidProfileAsync(profile.snapshot());
        }
    }

    /**
     * Lock-free, zero-disk-I/O player name resolution safe on any Folia region or global thread.
     */
    public String resolvePlayerName(UUID uuid) {
        if (uuid == null) {
            return "Unknown";
        }
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) {
            String name = online.getName();
            knownNames.put(uuid, name);
            return name;
        }
        String cached = knownNames.get(uuid);
        if (cached != null) {
            return cached;
        }
        RaidProfile profile = profiles.get(uuid);
        if (profile != null && profile.getLastKnownName() != null) {
            knownNames.put(uuid, profile.getLastKnownName());
            return profile.getLastKnownName();
        }
        return uuid.toString().substring(0, 8);
    }

    /**
     * Reverse lookup from cached/known username to UUID (case-insensitive) for offline untrust/admin commands.
     */
    public UUID resolveKnownUuidByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online.getUniqueId();
        }
        for (var entry : knownNames.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(name)) {
                return entry.getKey();
            }
        }
        return null;
    }

    public boolean isOfflineProtected(UUID ownerUuid) {
        PluginConfig cfg = configRef.get();
        if (!cfg.isOfflineRaidProtectionEnabled()) {
            return false;
        }
        if (isOnline(ownerUuid)) {
            return false;
        }
        RaidProfile profile = profiles.get(ownerUuid);
        if (profile == null || profile.getMode() != RaidMode.RAIDER) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (profile.isUnderSiege(now)) {
            return false;
        }
        long lastLogout = profile.getLastLogoutAt();
        if (lastLogout <= 0L) {
            return true;
        }
        return (now - lastLogout) >= cfg.getLogoutGraceMillis();
    }

    public RaidAccessResult evaluateRaidAccess(UUID actorUuid, Claim claim) {
        Objects.requireNonNull(claim, "claim cannot be null");

        if (actorUuid != null && claim.isTrusted(actorUuid)) {
            return RaidAccessResult.ALLOWED_TRUSTED;
        }

        UUID ownerUuid = claim.getOwnerUuid();
        RaidMode ownerMode = getMode(ownerUuid);

        if (ownerMode == RaidMode.PEACEFUL) {
            return RaidAccessResult.DENIED_PEACEFUL_CLAIM;
        }

        if (actorUuid == null) {
            if (isOfflineProtected(ownerUuid)) {
                return RaidAccessResult.DENIED_OFFLINE_PROTECTED;
            }
            return configRef.get().isAllowUnattributedExplosionsOnRaiders()
                    ? RaidAccessResult.ALLOWED_MUTUAL_RAID
                    : RaidAccessResult.DENIED_UNATTRIBUTED;
        }

        RaidMode actorMode = getMode(actorUuid);
        if (actorMode == RaidMode.PEACEFUL) {
            return RaidAccessResult.DENIED_PEACEFUL_ACTOR;
        }

        if (isOfflineProtected(ownerUuid)) {
            return RaidAccessResult.DENIED_OFFLINE_PROTECTED;
        }

        return RaidAccessResult.ALLOWED_MUTUAL_RAID;
    }

    public void triggerSiegeLock(UUID attackerUuid, Claim defenderClaim, String actionName) {
        Objects.requireNonNull(defenderClaim, "defenderClaim cannot be null");
        long now = System.currentTimeMillis();
        PluginConfig cfg = configRef.get();
        long durationMs = cfg.getSiegeDurationMillis();
        long newSiegeUntil = now + durationMs;

        UUID defenderUuid = defenderClaim.getOwnerUuid();
        RaidProfile defenderProfile = getProfile(defenderUuid);
        boolean defenderNewlySieged = defenderProfile.applySiegeLock(now, newSiegeUntil);
        activeTimerProfiles.add(defenderUuid);
        database.saveRaidProfileAsync(defenderProfile.snapshot());

        boolean attackerNewlySieged = false;
        if (attackerUuid != null && !attackerUuid.equals(defenderUuid)) {
            RaidProfile attackerProfile = getProfile(attackerUuid);
            attackerNewlySieged = attackerProfile.applySiegeLock(now, newSiegeUntil);
            activeTimerProfiles.add(attackerUuid);
            database.saveRaidProfileAsync(attackerProfile.snapshot());
        }

        String pairKey = (attackerUuid != null ? attackerUuid.toString() : "UNATTRIBUTED") + "->" + defenderUuid;
        Long lastLogged = auditLogThrottles.get(pairKey);
        if (defenderNewlySieged || lastLogged == null || (now - lastLogged) >= cfg.getAuditLogThrottleMillis()) {
            auditLogThrottles.put(pairKey, now);
            database.insertSiegeEventAsync(new SiegeEventRecord(
                    attackerUuid,
                    defenderUuid,
                    defenderClaim.getWorldUuid(),
                    defenderClaim.getChunkX(),
                    defenderClaim.getChunkZ(),
                    actionName,
                    now
            ));
        }

        String formattedRemaining = TimeFormatter.formatDuration(durationMs);
        String attackerName = attackerUuid != null ? resolvePlayerName(attackerUuid) : "Explosive";
        String defenderName = resolvePlayerName(defenderUuid);
        World world = Bukkit.getWorld(defenderClaim.getWorldUuid());
        String worldName = world != null ? world.getName() : defenderClaim.getWorldUuid().toString();

        if (defenderNewlySieged) {
            Player defenderOnline = Bukkit.getPlayer(defenderUuid);
            if (defenderOnline != null) {
                defenderOnline.getScheduler().run(plugin, task -> {
                    messages.sendTitle(
                            defenderOnline,
                            "siege-alert-title", "<dark_red><bold>UNDER SIEGE!</bold></dark_red>",
                            "siege-alert-subtitle", "<red><attacker></red> breached (<chunk_x>, <chunk_z>)",
                            Placeholder.unparsed("attacker", attackerName),
                            Placeholder.unparsed("chunk_x", String.valueOf(defenderClaim.getChunkX())),
                            Placeholder.unparsed("chunk_z", String.valueOf(defenderClaim.getChunkZ()))
                    );
                    messages.send(
                            defenderOnline,
                            "siege-alert-chat",
                            "<prefix><dark_red>SIEGE LOCK ACTIVATED!</dark_red> <attacker> attacked (<chunk_x>, <chunk_z>).",
                            Placeholder.unparsed("attacker", attackerName),
                            Placeholder.unparsed("chunk_x", String.valueOf(defenderClaim.getChunkX())),
                            Placeholder.unparsed("chunk_z", String.valueOf(defenderClaim.getChunkZ())),
                            Placeholder.unparsed("world", worldName),
                            Placeholder.unparsed("remaining", formattedRemaining)
                    );
                    ensureActionBarTask(defenderOnline);
                }, null);
            }

            notificationHook.get().onSiegeStarted(
                    attackerUuid,
                    attackerName,
                    defenderUuid,
                    defenderName,
                    worldName,
                    defenderClaim.getChunkX(),
                    defenderClaim.getChunkZ(),
                    durationMs
            );
        }

        if (attackerNewlySieged && attackerUuid != null) {
            Player attackerOnline = Bukkit.getPlayer(attackerUuid);
            if (attackerOnline != null) {
                attackerOnline.getScheduler().run(plugin, task -> {
                    messages.send(
                            attackerOnline,
                            "siege-attacker-chat",
                            "<prefix><gold>SIEGE LOCK ACTIVATED!</gold> Raiding <defender> (<remaining>).",
                            Placeholder.unparsed("defender", defenderName),
                            Placeholder.unparsed("remaining", formattedRemaining)
                    );
                    ensureActionBarTask(attackerOnline);
                }, null);
            }
        }
    }

    public ToggleResult requestEnableRaider(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        long now = System.currentTimeMillis();
        PluginConfig cfg = configRef.get();
        RaidProfile profile = getProfile(player.getUniqueId());
        knownNames.put(player.getUniqueId(), player.getName());

        ToggleResult result;
        boolean notifyRaiderEnabled = false;
        boolean startActionBar = false;

        synchronized (profile) {
            profile.updateLastKnownName(player.getName());
            if (profile.getMode() == RaidMode.RAIDER) {
                return new ToggleResult(ToggleStatus.ALREADY_RAIDER, 0L);
            }
            if (profile.isWarmingUp(now)) {
                return new ToggleResult(ToggleStatus.ALREADY_WARMING_UP, profile.getRemainingWarmupMillis(now));
            }

            long warmupMs = cfg.getWarmupMillis();
            if (warmupMs <= 0L) {
                profile.promoteToRaider(now);
                database.saveRaidProfileAsync(profile.snapshot());
                notifyRaiderEnabled = true;
                result = new ToggleResult(ToggleStatus.ENABLED_IMMEDIATELY, 0L);
            } else {
                profile.startWarmup(now + warmupMs);
                activeTimerProfiles.add(player.getUniqueId());
                database.saveRaidProfileAsync(profile.snapshot());
                startActionBar = true;
                result = new ToggleResult(ToggleStatus.WARMUP_STARTED, warmupMs);
            }
        }

        if (notifyRaiderEnabled) {
            if (cfg.isBroadcastRaiderOptIn()) {
                messages.broadcast(
                        "raid-enabled-broadcast",
                        "<prefix><white><player></white> has entered <red>RAIDER</red> mode!",
                        Placeholder.unparsed("player", player.getName())
                );
            }
            notificationHook.get().onRaiderEnabled(player.getUniqueId(), player.getName());
        }
        if (startActionBar) {
            ensureActionBarTask(player);
        }
        return result;
    }

    public ToggleResult requestDisableRaider(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        long now = System.currentTimeMillis();
        PluginConfig cfg = configRef.get();
        RaidProfile profile = getProfile(player.getUniqueId());

        ToggleResult result;
        boolean cancelBar = false;

        synchronized (profile) {
            if (profile.getMode() == RaidMode.PEACEFUL) {
                if (profile.isWarmingUp(now)) {
                    profile.cancelWarmup();
                    if (!profile.hasActiveTimer()) {
                        activeTimerProfiles.remove(player.getUniqueId());
                    }
                    database.saveRaidProfileAsync(profile.snapshot());
                    cancelBar = true;
                    result = new ToggleResult(ToggleStatus.WARMUP_CANCELLED, 0L);
                } else {
                    return new ToggleResult(ToggleStatus.ALREADY_PEACEFUL, 0L);
                }
            } else if (profile.isUnderSiege(now)) {
                return new ToggleResult(ToggleStatus.BLOCKED_BY_SIEGE, profile.getRemainingSiegeMillis(now));
            } else {
                long remainingCooldown = profile.getRemainingOptOutCooldownMillis(now, cfg.getMinRaiderDurationMillis());
                if (remainingCooldown > 0L) {
                    return new ToggleResult(ToggleStatus.BLOCKED_BY_COOLDOWN, remainingCooldown);
                }
                profile.switchToPeaceful(now);
                activeTimerProfiles.remove(player.getUniqueId());
                database.saveRaidProfileAsync(profile.snapshot());
                cancelBar = true;
                result = new ToggleResult(ToggleStatus.DISABLED_SUCCESS, 0L);
            }
        }

        if (cancelBar) {
            cancelActionBarTask(player.getUniqueId());
        }
        return result;
    }

    public void forcePeaceful(UUID targetUuid) {
        Objects.requireNonNull(targetUuid, "targetUuid cannot be null");
        RaidProfile profile = getProfile(targetUuid);
        synchronized (profile) {
            profile.switchToPeaceful(System.currentTimeMillis());
            activeTimerProfiles.remove(targetUuid);
            database.saveRaidProfileAsync(profile.snapshot());
        }
        cancelActionBarTask(targetUuid);
    }

    public void clearCooldown(UUID targetUuid) {
        Objects.requireNonNull(targetUuid, "targetUuid cannot be null");
        RaidProfile profile = getProfile(targetUuid);
        boolean stillWarmingUp;
        synchronized (profile) {
            profile.clearCooldownAndSiege();
            long now = System.currentTimeMillis();
            if (!profile.hasActiveTimer()) {
                activeTimerProfiles.remove(targetUuid);
            }
            stillWarmingUp = profile.isWarmingUp(now);
            database.saveRaidProfileAsync(profile.snapshot());
        }
        if (!stillWarmingUp) {
            cancelActionBarTask(targetUuid);
        }
    }

    public void onPlayerJoin(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        UUID uuid = player.getUniqueId();
        onlinePlayers.add(uuid);
        refreshAdminBypass(player);
        ensureProfileNamePersisted(uuid, player.getName());

        RaidProfile profile = profiles.get(uuid);
        if (profile != null) {
            long now = System.currentTimeMillis();
            if (profile.isWarmingUp(now) || profile.isUnderSiege(now)) {
                activeTimerProfiles.add(uuid);
                ensureActionBarTask(player);
            }
        }
    }

    public void onPlayerQuit(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid cannot be null");
        onlinePlayers.remove(uuid);
        cachedAdminBypass.remove(uuid);
        cancelActionBarTask(uuid);
        messages.clearPlayerState(uuid);

        RaidProfile profile = profiles.get(uuid);
        if (profile != null) {
            profile.recordLogout(System.currentTimeMillis());
            database.saveRaidProfileAsync(profile.snapshot());
        }
    }

    public void ensureActionBarTask(Player player) {
        UUID uuid = player.getUniqueId();
        ScheduledTask existing = activeActionBarTasks.get(uuid);
        if (existing != null && !existing.isCancelled()) {
            return;
        }

        AtomicReference<ScheduledTask> taskHolder = new AtomicReference<>();
        ScheduledTask scheduled = player.getScheduler().runAtFixedRate(
                plugin,
                task -> {
                    RaidProfile profile = profiles.get(uuid);
                    if (profile == null) {
                        task.cancel();
                        activeActionBarTasks.remove(uuid, task);
                        return;
                    }
                    long now = System.currentTimeMillis();
                    if (profile.isUnderSiege(now)) {
                        messages.sendActionBar(
                                player,
                                "actionbar-siege",
                                "<dark_red><bold>⚔ SIEGE LOCK:</bold></dark_red> <red><remaining></red>",
                                Placeholder.unparsed("remaining", TimeFormatter.formatDuration(profile.getRemainingSiegeMillis(now)))
                        );
                    } else if (profile.isWarmingUp(now)) {
                        messages.sendActionBar(
                                player,
                                "actionbar-warmup",
                                "<gold>⚔ Raider Warmup: <white><remaining></white>",
                                Placeholder.unparsed("remaining", TimeFormatter.formatDuration(profile.getRemainingWarmupMillis(now)))
                        );
                    } else {
                        task.cancel();
                        activeActionBarTasks.remove(uuid, task);
                    }
                },
                () -> {
                    ScheduledTask ref = taskHolder.get();
                    if (ref != null) {
                        activeActionBarTasks.remove(uuid, ref);
                    }
                },
                1L,
                20L
        );

        if (scheduled == null) {
            return;
        }
        taskHolder.set(scheduled);

        ScheduledTask raced = activeActionBarTasks.putIfAbsent(uuid, scheduled);
        if (raced != null && !raced.isCancelled()) {
            scheduled.cancel();
        } else if (raced != null) {
            activeActionBarTasks.replace(uuid, raced, scheduled);
        }
    }

    private void cancelActionBarTask(UUID uuid) {
        ScheduledTask existing = activeActionBarTasks.remove(uuid);
        if (existing != null && !existing.isCancelled()) {
            existing.cancel();
        }
    }

    /**
     * Cancels scheduled tasks and enqueues final logout snapshots into the FIFO SQLite queue
     * so DatabaseManager.shutdown() flushes everything in strict causal order.
     */
    public void shutdown() {
        if (globalTickTask != null && !globalTickTask.isCancelled()) {
            globalTickTask.cancel();
        }
        for (ScheduledTask task : activeActionBarTasks.values()) {
            if (task != null && !task.isCancelled()) {
                task.cancel();
            }
        }
        activeActionBarTasks.clear();
        activeTimerProfiles.clear();
        auditLogThrottles.clear();
        cachedAdminBypass.clear();

        long now = System.currentTimeMillis();
        for (UUID onlineUuid : onlinePlayers) {
            RaidProfile profile = profiles.get(onlineUuid);
            if (profile != null) {
                profile.recordLogout(now);
                database.saveRaidProfileAsync(profile.snapshot());
            }
        }
        onlinePlayers.clear();
    }

    public enum ToggleStatus {
        WARMUP_STARTED,
        ENABLED_IMMEDIATELY,
        ALREADY_RAIDER,
        ALREADY_WARMING_UP,
        WARMUP_CANCELLED,
        DISABLED_SUCCESS,
        ALREADY_PEACEFUL,
        BLOCKED_BY_SIEGE,
        BLOCKED_BY_COOLDOWN
    }

    public record ToggleResult(ToggleStatus status, long remainingMillis) {
    }
}