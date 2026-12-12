package com.nexusdev.siegepact.utils;

import org.bukkit.Chunk;
import org.bukkit.Location;

import java.util.Objects;

/**
 * Packed 64-bit chunk coordinate key utility: ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL).
 * Eliminates live Chunk object references in concurrent caches.
 */
public final class ChunkKey {

    private ChunkKey() {
    }

    public static long pack(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public static long pack(Chunk chunk) {
        Objects.requireNonNull(chunk, "chunk cannot be null");
        return pack(chunk.getX(), chunk.getZ());
    }

    public static long pack(Location location) {
        Objects.requireNonNull(location, "location cannot be null");
        return pack(location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    public static int unpackX(long packedKey) {
        return (int) (packedKey >> 32);
    }

    public static int unpackZ(long packedKey) {
        return (int) packedKey;
    }
}