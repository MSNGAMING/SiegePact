package com.nexusdev.siegepact.listeners;

import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Synchronizes online state, cached permissions/admin-bypass flags, ActionBar timers,
 * offline-raid timestamps, and transient UI/visualizer cleanup on join/quit.
 */
public final class PlayerSessionListener implements Listener {

    private final RaidStateManager raidStateManager;
    private final ClaimManager claimManager;
    private final Consumer<UUID> extraQuitCleanup;

    public PlayerSessionListener(
            RaidStateManager raidStateManager,
            ClaimManager claimManager,
            Consumer<UUID> extraQuitCleanup
    ) {
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.extraQuitCleanup = Objects.requireNonNull(extraQuitCleanup, "extraQuitCleanup cannot be null");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        raidStateManager.onPlayerJoin(player);
        claimManager.refreshPermissionCap(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        raidStateManager.onPlayerQuit(uuid);
        claimManager.clearPlayerTransientState(uuid);
        extraQuitCleanup.accept(uuid);
    }
}