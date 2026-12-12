package com.nexusdev.siegepact.managers;

import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.TrustRole;
import com.nexusdev.siegepact.storage.DatabaseManager;
import com.nexusdev.siegepact.utils.ChunkKey;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * O(1) spatial claim index backed by FIFO async SQLite persistence.
 * Uses a fixed 256-stripe lock array (zero unbounded lock-map growth) for structural mutations
 * while keeping hot-path reads 100% lock-free.
 */
public final class ClaimManager {

    private static final String CHUNK_PERM_PREFIX = "siegepact.chunks.";
    private static final int LOCK_STRIPES = 256;

    private final Plugin plugin;
    private final DatabaseManager database;
    private final RaidStateManager raidStateManager;
    private final AtomicReference<PluginConfig> configRef;

    private final ConcurrentHashMap<UUID, ConcurrentHashMap<Long, Claim>> claimsByWorld = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Set<Claim>> claimsByOwner = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Integer> cachedPermBaseCaps = new ConcurrentHashMap<>();
    private final Object[] ownerLockStripes = new Object[LOCK_STRIPES];

    public ClaimManager(
            Plugin plugin,
            DatabaseManager database,
            RaidStateManager raidStateManager,
            PluginConfig config
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.database = Objects.requireNonNull(database, "database cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.configRef = new AtomicReference<>(Objects.requireNonNull(config, "config cannot be null"));
        for (int i = 0; i < LOCK_STRIPES; i++) {
            ownerLockStripes[i] = new Object();
        }
    }

    public void updateConfig(PluginConfig newConfig) {
        this.configRef.set(Objects.requireNonNull(newConfig, "newConfig cannot be null"));
        seedOnlinePlayerCaps();
    }

    public void loadFromStorage() throws SQLException {
        List<Claim> loaded = database.loadAllClaims();
        claimsByWorld.clear();
        claimsByOwner.clear();

        for (Claim claim : loaded) {
            claimsByWorld
                    .computeIfAbsent(claim.getWorldUuid(), k -> new ConcurrentHashMap<>())
                    .put(claim.getChunkKey(), claim);
            claimsByOwner
                    .computeIfAbsent(claim.getOwnerUuid(), k -> ConcurrentHashMap.newKeySet())
                    .add(claim);
        }
        seedOnlinePlayerCaps();
        plugin.getLogger().info("Loaded " + loaded.size() + " chunk claim(s) into O(1) spatial cache.");
    }

    public void seedOnlinePlayerCaps() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> refreshPermissionCap(player), null);
        }
    }

    public int refreshPermissionCap(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        int baseCap = configRef.get().getBaseMaxChunks();
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) {
                continue;
            }
            String perm = info.getPermission();
            if (perm.startsWith(CHUNK_PERM_PREFIX)) {
                String suffix = perm.substring(CHUNK_PERM_PREFIX.length());
                try {
                    int parsed = Integer.parseInt(suffix);
                    if (parsed > baseCap) {
                        baseCap = parsed;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        cachedPermBaseCaps.put(player.getUniqueId(), baseCap);
        return baseCap;
    }

    public void clearPlayerTransientState(UUID uuid) {
        if (uuid != null) {
            cachedPermBaseCaps.remove(uuid);
        }
    }

    public Claim getClaim(UUID worldUuid, int chunkX, int chunkZ) {
        if (worldUuid == null) {
            return null;
        }
        ConcurrentHashMap<Long, Claim> worldMap = claimsByWorld.get(worldUuid);
        if (worldMap == null) {
            return null;
        }
        return worldMap.get(ChunkKey.pack(chunkX, chunkZ));
    }

    public Claim getClaim(Location location) {
        if (location == null || location.getWorld() == null) {
            return null;
        }
        return getClaim(location.getWorld().getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    public int getClaimCount(UUID ownerUuid) {
        if (ownerUuid == null) {
            return 0;
        }
        Set<Claim> owned = claimsByOwner.get(ownerUuid);
        return owned != null ? owned.size() : 0;
    }

    public List<Claim> getClaimsOwnedBy(UUID ownerUuid) {
        if (ownerUuid == null) {
            return Collections.emptyList();
        }
        Set<Claim> owned = claimsByOwner.get(ownerUuid);
        if (owned == null || owned.isEmpty()) {
            return Collections.emptyList();
        }
        return List.copyOf(owned);
    }

    public int getMaxChunksCached(UUID playerUuid) {
        PluginConfig cfg = configRef.get();
        int baseCap = cachedPermBaseCaps.getOrDefault(playerUuid, cfg.getBaseMaxChunks());
        if (baseCap < cfg.getBaseMaxChunks()) {
            baseCap = cfg.getBaseMaxChunks();
        }
        int bonus = raidStateManager.isRaider(playerUuid) ? cfg.getRaiderBonusChunks() : 0;
        return baseCap + bonus;
    }

    public int getMaxChunks(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        int baseCap = refreshPermissionCap(player);
        int bonus = raidStateManager.isRaider(player.getUniqueId()) ? configRef.get().getRaiderBonusChunks() : 0;
        return baseCap + bonus;
    }

    public ClaimActionResult claimChunk(Player player, World world, int chunkX, int chunkZ) {
        Objects.requireNonNull(player, "player cannot be null");
        Objects.requireNonNull(world, "world cannot be null");

        UUID ownerUuid = player.getUniqueId();
        int maxCap = getMaxChunks(player);

        PluginConfig cfg = configRef.get();
        if (cfg.isWorldDisabled(world.getName())) {
            return new ClaimActionResult(ClaimActionStatus.WORLD_DISABLED, null, getClaimCount(ownerUuid), maxCap);
        }

        synchronized (lockFor(ownerUuid)) {
            int currentCount = getClaimCount(ownerUuid);
            if (currentCount >= maxCap) {
                return new ClaimActionResult(ClaimActionStatus.LIMIT_REACHED, null, currentCount, maxCap);
            }

            UUID worldUuid = world.getUID();
            long key = ChunkKey.pack(chunkX, chunkZ);
            Claim candidate = new Claim(worldUuid, chunkX, chunkZ, ownerUuid, System.currentTimeMillis());

            ConcurrentHashMap<Long, Claim> worldMap = claimsByWorld.computeIfAbsent(worldUuid, k -> new ConcurrentHashMap<>());
            Claim existing = worldMap.putIfAbsent(key, candidate);
            if (existing != null) {
                return new ClaimActionResult(ClaimActionStatus.ALREADY_CLAIMED, existing, currentCount, maxCap);
            }

            claimsByOwner.computeIfAbsent(ownerUuid, k -> ConcurrentHashMap.newKeySet()).add(candidate);
            raidStateManager.ensureProfileNamePersisted(ownerUuid, player.getName());
            database.saveClaimAsync(candidate);
            return new ClaimActionResult(ClaimActionStatus.SUCCESS, candidate, currentCount + 1, maxCap);
        }
    }

    public ClaimActionResult unclaimChunk(UUID actorUuid, UUID worldUuid, int chunkX, int chunkZ, boolean adminBypass) {
        Objects.requireNonNull(worldUuid, "worldUuid cannot be null");

        ConcurrentHashMap<Long, Claim> worldMap = claimsByWorld.get(worldUuid);
        if (worldMap == null) {
            return new ClaimActionResult(ClaimActionStatus.NOT_CLAIMED, null, 0, 0);
        }

        long key = ChunkKey.pack(chunkX, chunkZ);
        Claim target = worldMap.get(key);
        if (target == null) {
            return new ClaimActionResult(ClaimActionStatus.NOT_CLAIMED, null, 0, 0);
        }

        UUID ownerUuid = target.getOwnerUuid();
        synchronized (lockFor(ownerUuid)) {
            Claim current = worldMap.get(key);
            if (current != target) {
                return new ClaimActionResult(ClaimActionStatus.NOT_CLAIMED, null, 0, 0);
            }
            if (!adminBypass && !current.isOwner(actorUuid)) {
                return new ClaimActionResult(ClaimActionStatus.NOT_OWNER, current, 0, 0);
            }

            worldMap.remove(key, current);
            Set<Claim> owned = claimsByOwner.get(ownerUuid);
            if (owned != null) {
                owned.remove(current);
            }

            database.deleteClaimAsync(worldUuid, chunkX, chunkZ, ownerUuid);
            return new ClaimActionResult(
                    ClaimActionStatus.SUCCESS,
                    current,
                    getClaimCount(ownerUuid),
                    getMaxChunksCached(ownerUuid)
            );
        }
    }

    public int unclaimAll(UUID ownerUuid) {
        Objects.requireNonNull(ownerUuid, "ownerUuid cannot be null");
        synchronized (lockFor(ownerUuid)) {
            Set<Claim> owned = claimsByOwner.remove(ownerUuid);
            if (owned == null || owned.isEmpty()) {
                return 0;
            }

            List<Claim> snapshot = new ArrayList<>(owned);
            int removedCount = 0;
            for (Claim claim : snapshot) {
                ConcurrentHashMap<Long, Claim> worldMap = claimsByWorld.get(claim.getWorldUuid());
                if (worldMap != null && worldMap.remove(claim.getChunkKey(), claim)) {
                    removedCount++;
                }
            }

            if (removedCount > 0) {
                database.deleteAllClaimsByOwnerAsync(ownerUuid);
            }
            return removedCount;
        }
    }

    public TrustActionStatus trustPlayer(
            UUID actorUuid,
            UUID worldUuid,
            int chunkX,
            int chunkZ,
            UUID targetUuid,
            TrustRole role
    ) {
        Claim claim = getClaim(worldUuid, chunkX, chunkZ);
        if (claim == null) {
            return TrustActionStatus.NOT_CLAIMED;
        }

        synchronized (lockFor(claim.getOwnerUuid())) {
            if (getClaim(worldUuid, chunkX, chunkZ) != claim) {
                return TrustActionStatus.NOT_CLAIMED;
            }
            if (claim.isOwner(targetUuid)) {
                return TrustActionStatus.TARGET_IS_OWNER;
            }
            if (role == TrustRole.MANAGER && !claim.isOwner(actorUuid)) {
                return TrustActionStatus.NO_PERMISSION;
            }
            if (!claim.isManagerOrOwner(actorUuid)) {
                return TrustActionStatus.NO_PERMISSION;
            }

            claim.setTrusted(targetUuid, role);
            database.upsertTrustAsync(worldUuid, chunkX, chunkZ, targetUuid, role);
            return TrustActionStatus.SUCCESS;
        }
    }

    public TrustActionStatus untrustPlayer(UUID actorUuid, UUID worldUuid, int chunkX, int chunkZ, UUID targetUuid) {
        Claim claim = getClaim(worldUuid, chunkX, chunkZ);
        if (claim == null) {
            return TrustActionStatus.NOT_CLAIMED;
        }

        synchronized (lockFor(claim.getOwnerUuid())) {
            if (getClaim(worldUuid, chunkX, chunkZ) != claim) {
                return TrustActionStatus.NOT_CLAIMED;
            }
            if (!claim.isManagerOrOwner(actorUuid)) {
                return TrustActionStatus.NO_PERMISSION;
            }
            TrustRole currentTargetRole = claim.getTrustRole(targetUuid);
            if (currentTargetRole == null) {
                return TrustActionStatus.NOT_TRUSTED;
            }
            if (currentTargetRole == TrustRole.MANAGER && !claim.isOwner(actorUuid)) {
                return TrustActionStatus.NO_PERMISSION;
            }

            claim.removeTrusted(targetUuid);
            database.deleteTrustAsync(worldUuid, chunkX, chunkZ, targetUuid);
            return TrustActionStatus.SUCCESS;
        }
    }

    private Object lockFor(UUID ownerUuid) {
        return ownerLockStripes[Math.floorMod(ownerUuid.hashCode(), LOCK_STRIPES)];
    }

    public enum ClaimActionStatus {
        SUCCESS,
        ALREADY_CLAIMED,
        WORLD_DISABLED,
        LIMIT_REACHED,
        NOT_CLAIMED,
        NOT_OWNER
    }

    public record ClaimActionResult(ClaimActionStatus status, Claim claim, int usedChunks, int maxChunks) {
    }

    public enum TrustActionStatus {
        SUCCESS,
        NOT_CLAIMED,
        NO_PERMISSION,
        TARGET_IS_OWNER,
        NOT_TRUSTED
    }
}