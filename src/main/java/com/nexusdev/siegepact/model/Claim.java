package com.nexusdev.siegepact.model;

import com.nexusdev.siegepact.utils.ChunkKey;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, lightweight chunk claim entity.
 * Stores strictly primitive coordinates and UUIDs — never live Bukkit Chunk or Player objects.
 */
public final class Claim {

    private final UUID worldUuid;
    private final int chunkX;
    private final int chunkZ;
    private final long chunkKey;
    private final UUID ownerUuid;
    private final long createdAt;
    private final ConcurrentHashMap<UUID, TrustRole> trustedMembers;

    public Claim(UUID worldUuid, int chunkX, int chunkZ, UUID ownerUuid, long createdAt) {
        this.worldUuid = Objects.requireNonNull(worldUuid, "worldUuid cannot be null");
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.chunkKey = ChunkKey.pack(chunkX, chunkZ);
        this.ownerUuid = Objects.requireNonNull(ownerUuid, "ownerUuid cannot be null");
        this.createdAt = createdAt;
        this.trustedMembers = new ConcurrentHashMap<>();
    }

    public UUID getWorldUuid() {
        return worldUuid;
    }

    public int getChunkX() {
        return chunkX;
    }

    public int getChunkZ() {
        return chunkZ;
    }

    public long getChunkKey() {
        return chunkKey;
    }

    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public boolean isOwner(UUID playerUuid) {
        return playerUuid != null && ownerUuid.equals(playerUuid);
    }

    public boolean isTrusted(UUID playerUuid) {
        return playerUuid != null && (ownerUuid.equals(playerUuid) || trustedMembers.containsKey(playerUuid));
    }

    public boolean isManagerOrOwner(UUID playerUuid) {
        if (playerUuid == null) {
            return false;
        }
        if (ownerUuid.equals(playerUuid)) {
            return true;
        }
        return trustedMembers.get(playerUuid) == TrustRole.MANAGER;
    }

    public TrustRole getTrustRole(UUID playerUuid) {
        if (playerUuid == null) {
            return null;
        }
        return trustedMembers.get(playerUuid);
    }

    public void setTrusted(UUID memberUuid, TrustRole role) {
        Objects.requireNonNull(memberUuid, "memberUuid cannot be null");
        Objects.requireNonNull(role, "role cannot be null");
        trustedMembers.put(memberUuid, role);
    }

    public TrustRole removeTrusted(UUID memberUuid) {
        Objects.requireNonNull(memberUuid, "memberUuid cannot be null");
        return trustedMembers.remove(memberUuid);
    }

    public Map<UUID, TrustRole> getTrustedMembersView() {
        return Collections.unmodifiableMap(trustedMembers);
    }
}