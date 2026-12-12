package com.nexusdev.siegepact.integrations;

import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.utils.TimeFormatter;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Folia-safe PlaceholderAPI expansion.
 * Every placeholder reads strictly from lock-free in-memory caches (zero region or disk access).
 */
public final class SiegePactPlaceholderExpansion extends PlaceholderExpansion {

    private final Plugin plugin;
    private final ClaimManager claimManager;
    private final RaidStateManager raidStateManager;

    public SiegePactPlaceholderExpansion(
            Plugin plugin,
            ClaimManager claimManager,
            RaidStateManager raidStateManager
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
    }

    @Override
    public @NotNull String getIdentifier() {
        return "siegepact";
    }

    @Override
    public @NotNull String getAuthor() {
        return "NexusDev";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null) {
            return "";
        }
        UUID uuid = player.getUniqueId();

        return switch (params.toLowerCase(Locale.ROOT)) {
            case "mode" -> raidStateManager.getMode(uuid).name();
            case "under_siege" -> String.valueOf(raidStateManager.isUnderSiege(uuid));
            case "siege_remaining" -> {
                long remaining = raidStateManager.getRemainingSiegeMillis(uuid);
                yield remaining > 0L ? TimeFormatter.formatDuration(remaining) : "None";
            }
            case "claims_used" -> String.valueOf(claimManager.getClaimCount(uuid));
            case "claims_max" -> String.valueOf(claimManager.getMaxChunksCached(uuid));
            default -> null;
        };
    }
}