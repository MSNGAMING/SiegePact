package com.nexusdev.siegepact.integrations;

import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.managers.RaidNotificationHook;
import com.nexusdev.siegepact.utils.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Zero-dependency async Discord webhook dispatcher using JDK HttpClient on Folia's AsyncScheduler.
 */
public final class DiscordWebhookClient implements RaidNotificationHook {

    private final Plugin plugin;
    private final Logger logger;
    private final AtomicReference<PluginConfig> configRef;
    private final HttpClient httpClient;

    public DiscordWebhookClient(Plugin plugin, PluginConfig config) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.logger = plugin.getLogger();
        this.configRef = new AtomicReference<>(Objects.requireNonNull(config, "config cannot be null"));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public void updateConfig(PluginConfig newConfig) {
        this.configRef.set(Objects.requireNonNull(newConfig, "newConfig cannot be null"));
    }

    @Override
    public void onSiegeStarted(
            UUID attackerUuid,
            String attackerName,
            UUID defenderUuid,
            String defenderName,
            String worldName,
            int chunkX,
            int chunkZ,
            long durationMillis
    ) {
        PluginConfig cfg = configRef.get();
        if (!cfg.isDiscordEnabled() || !cfg.isDiscordNotifyOnSiegeStart()) {
            return;
        }

        String description = "**" + escapeMarkdown(attackerName) + "** breached **"
                + escapeMarkdown(defenderName) + "**'s territory at chunk `(" + chunkX + ", " + chunkZ
                + ")` in `" + escapeMarkdown(worldName) + "`.\nSiege Lock active for **"
                + TimeFormatter.formatDuration(durationMillis) + "**.";

        String payload = buildEmbedJson(
                "Siege Lock Activated",
                description,
                cfg.getDiscordEmbedColorSiege()
        );
        postAsync(cfg.getDiscordWebhookUrl(), payload);
    }

    @Override
    public void onRaiderEnabled(UUID playerUuid, String playerName) {
        PluginConfig cfg = configRef.get();
        if (!cfg.isDiscordEnabled() || !cfg.isDiscordNotifyOnRaiderEnable()) {
            return;
        }

        String description = "**" + escapeMarkdown(playerName)
                + "** has sworn the Siege Pact and entered **RAIDER** mode.";

        String payload = buildEmbedJson(
                "New Raider Opt-In",
                description,
                cfg.getDiscordEmbedColorRaider()
        );
        postAsync(cfg.getDiscordWebhookUrl(), payload);
    }

    private void postAsync(String webhookUrl, String jsonPayload) {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return;
        }
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(webhookUrl))
                        .timeout(Duration.ofSeconds(8))
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "SiegePact-PaperPlugin/1.0")
                        .POST(HttpRequest.BodyPublishers.ofString(jsonPayload))
                        .build();

                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                int code = response.statusCode();
                if (code < 200 || code >= 300) {
                    logger.warning("Discord webhook returned HTTP " + code + ": " + response.body());
                }
            } catch (Exception ex) {
                logger.log(Level.WARNING, "Failed to dispatch Discord webhook notification", ex);
            }
        });
    }

    private String buildEmbedJson(String title, String description, int color) {
        return """
                {
                  "username": "SiegePact",
                  "embeds": [
                    {
                      "title": "%s",
                      "description": "%s",
                      "color": %d,
                      "timestamp": "%s",
                      "footer": { "text": "SiegePact Mutual Raid Engine" }
                    }
                  ]
                }
                """.formatted(
                escapeJson(title),
                escapeJson(description),
                color,
                Instant.now().toString()
        );
    }

    private static String escapeJson(String input) {
        if (input == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private static String escapeMarkdown(String input) {
        if (input == null) {
            return "Unknown";
        }
        return input.replace("\\", "\\\\")
                .replace("*", "\\*")
                .replace("_", "\\_")
                .replace("`", "\\`")
                .replace("~", "\\~");
    }
}