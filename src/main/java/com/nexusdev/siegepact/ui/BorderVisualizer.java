package com.nexusdev.siegepact.ui;

import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.RaidMode;
import com.nexusdev.siegepact.utils.MessageService;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Folia-safe client-only chunk border visualizer using Particle.DUST on player.getScheduler().
 * Anchors particle heights strictly to player.getLocation().getY() so out-of-region world chunk
 * block data (e.g., getHighestBlockYAt) is NEVER touched across Folia region splits.
 */
public final class BorderVisualizer {

    private static final Particle.DustOptions COLOR_OWN_OR_TRUSTED = new Particle.DustOptions(Color.fromRGB(46, 204, 113), 1.15f);
    private static final Particle.DustOptions COLOR_PEACEFUL = new Particle.DustOptions(Color.fromRGB(52, 152, 219), 1.15f);
    private static final Particle.DustOptions COLOR_RAIDER = new Particle.DustOptions(Color.fromRGB(231, 76, 60), 1.15f);
    private static final Particle.DustOptions COLOR_SIEGE_FLASH_A = new Particle.DustOptions(Color.fromRGB(192, 0, 32), 1.35f);
    private static final Particle.DustOptions COLOR_SIEGE_FLASH_B = new Particle.DustOptions(Color.fromRGB(255, 110, 40), 1.35f);

    private final Plugin plugin;
    private final ClaimManager claimManager;
    private final RaidStateManager raidStateManager;
    private final MessageService messages;
    private final AtomicReference<PluginConfig> configRef;

    private final ConcurrentHashMap<UUID, ScheduledTask> activeTasks = new ConcurrentHashMap<>();

    public BorderVisualizer(
            Plugin plugin,
            ClaimManager claimManager,
            RaidStateManager raidStateManager,
            MessageService messages,
            PluginConfig config
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.messages = Objects.requireNonNull(messages, "messages cannot be null");
        this.configRef = new AtomicReference<>(Objects.requireNonNull(config, "config cannot be null"));
    }

    public void updateConfig(PluginConfig newConfig) {
        this.configRef.set(Objects.requireNonNull(newConfig, "newConfig cannot be null"));
    }

    public void start(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        UUID uuid = player.getUniqueId();
        stop(uuid);

        PluginConfig cfg = configRef.get();
        int durationSeconds = cfg.getVisualizerDurationSeconds();
        long intervalTicks = cfg.getVisualizerIntervalTicks();
        double spacing = cfg.getVisualizerParticleSpacing();
        long endTimeMs = System.currentTimeMillis() + (durationSeconds * 1000L);

        AtomicInteger pulse = new AtomicInteger(0);
        AtomicReference<ScheduledTask> taskHolder = new AtomicReference<>();

        ScheduledTask task = player.getScheduler().runAtFixedRate(
                plugin,
                scheduled -> {
                    if (System.currentTimeMillis() >= endTimeMs) {
                        scheduled.cancel();
                        activeTasks.remove(uuid, scheduled);
                        return;
                    }
                    boolean flashToggle = (pulse.getAndIncrement() & 1) == 0;
                    renderSurroundingChunks(player, spacing, flashToggle);
                },
                () -> {
                    ScheduledTask ref = taskHolder.get();
                    if (ref != null) {
                        activeTasks.remove(uuid, ref);
                    }
                },
                1L,
                intervalTicks
        );

        if (task == null) {
            return;
        }
        taskHolder.set(task);
        activeTasks.put(uuid, task);

        messages.send(
                player,
                "visualize-started",
                "<prefix><aqua>Showing claim borders for <white><seconds>s</white>. <green>■ Yours</green> <blue>■ Peaceful</blue> <red>■ Raider</red> <dark_red>■ Siege</dark_red>",
                Placeholder.unparsed("seconds", String.valueOf(durationSeconds))
        );
    }

    private void renderSurroundingChunks(Player player, double spacing, boolean flashToggle) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return;
        }

        UUID worldUuid = world.getUID();
        UUID viewerUuid = player.getUniqueId();
        int centerChunkX = loc.getBlockX() >> 4;
        int centerChunkZ = loc.getBlockZ() >> 4;
        double baseY = loc.getY() + 0.35;

        // Render claimed chunks in a 3x3 chunk radius around the player
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int cx = centerChunkX + dx;
                int cz = centerChunkZ + dz;
                Claim claim = claimManager.getClaim(worldUuid, cx, cz);
                if (claim == null) {
                    continue;
                }
                Particle.DustOptions dust = resolveDustColor(viewerUuid, claim, flashToggle);
                drawChunkPerimeter(player, cx, cz, baseY, spacing, dust);
            }
        }
    }

    private Particle.DustOptions resolveDustColor(UUID viewerUuid, Claim claim, boolean flashToggle) {
        if (raidStateManager.isUnderSiege(claim.getOwnerUuid())) {
            return flashToggle ? COLOR_SIEGE_FLASH_A : COLOR_SIEGE_FLASH_B;
        }
        if (claim.isTrusted(viewerUuid)) {
            return COLOR_OWN_OR_TRUSTED;
        }
        return raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.RAIDER
                ? COLOR_RAIDER
                : COLOR_PEACEFUL;
    }

    private void drawChunkPerimeter(
            Player player,
            int chunkX,
            int chunkZ,
            double baseY,
            double spacing,
            Particle.DustOptions dust
    ) {
        double minX = (chunkX << 4) + 0.05;
        double maxX = ((chunkX << 4) + 16) - 0.05;
        double minZ = (chunkZ << 4) + 0.05;
        double maxZ = ((chunkZ << 4) + 16) - 0.05;

        // Two subtle horizontal rings at feet and eye level
        for (double yOffset = 0.0; yOffset <= 1.6; yOffset += 1.6) {
            double y = baseY + yOffset;
            for (double x = minX; x <= maxX; x += spacing) {
                spawnDust(player, x, y, minZ, dust);
                spawnDust(player, x, y, maxZ, dust);
            }
            for (double z = minZ + spacing; z < maxZ; z += spacing) {
                spawnDust(player, minX, y, z, dust);
                spawnDust(player, maxX, y, z, dust);
            }
        }

        // Four corner pillars (3 blocks tall) for instant visual orientation
        for (double yOffset = 0.8; yOffset <= 2.4; yOffset += 0.8) {
            double y = baseY + yOffset;
            spawnDust(player, minX, y, minZ, dust);
            spawnDust(player, maxX, y, minZ, dust);
            spawnDust(player, minX, y, maxZ, dust);
            spawnDust(player, maxX, y, maxZ, dust);
        }
    }

    private void spawnDust(Player player, double x, double y, double z, Particle.DustOptions dust) {
        player.spawnParticle(Particle.DUST, x, y, z, 1, 0.0, 0.0, 0.0, 0.0, dust);
    }

    public void stop(UUID uuid) {
        if (uuid == null) {
            return;
        }
        ScheduledTask existing = activeTasks.remove(uuid);
        if (existing != null && !existing.isCancelled()) {
            existing.cancel();
        }
    }

    public void shutdown() {
        for (ScheduledTask task : activeTasks.values()) {
            if (task != null && !task.isCancelled()) {
                task.cancel();
            }
        }
        activeTasks.clear();
    }
}