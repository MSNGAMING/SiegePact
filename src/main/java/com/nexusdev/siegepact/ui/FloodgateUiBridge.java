package com.nexusdev.siegepact.ui;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Soft-hooked Floodgate/Cumulus bridge for Bedrock players.
 * Loaded strictly when the 'floodgate' plugin is enabled so Java-only servers never trigger NoClassDefFoundError.
 * All form button callbacks hop onto player.getScheduler() for strict Folia thread safety.
 */
public final class FloodgateUiBridge {

    private final Plugin plugin;

    public FloodgateUiBridge(Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
    }

    public boolean isBedrockPlayer(UUID uuid) {
        return uuid != null && FloodgateApi.getInstance().isFloodgatePlayer(uuid);
    }

    public void openSimpleForm(UUID playerUuid, String title, String content, List<FormAction> actions) {
        SimpleForm.Builder builder = SimpleForm.builder()
                .title(title)
                .content(content);

        for (FormAction action : actions) {
            builder.button(action.label());
        }

        builder.validResultHandler(response -> {
            int clickedIndex = response.clickedButtonId();
            if (clickedIndex < 0 || clickedIndex >= actions.size()) {
                return;
            }
            FormAction chosen = actions.get(clickedIndex);
            Player online = Bukkit.getPlayer(playerUuid);
            if (online != null) {
                online.getScheduler().run(plugin, task -> chosen.onClick().run(), null);
            }
        });

        FloodgateApi.getInstance().sendForm(playerUuid, builder.build());
    }

    public record FormAction(String label, Runnable onClick) {
    }
}