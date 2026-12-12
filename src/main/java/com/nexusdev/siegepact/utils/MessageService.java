package com.nexusdev.siegepact.utils;

import com.nexusdev.siegepact.config.PluginConfig;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Adventure MiniMessage formatter and delivery service with per-UUID denial cooldowns.
 * Uses strictly Component-based Adventure APIs (zero legacy ChatColor or String messaging).
 */
public final class MessageService {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final AtomicReference<PluginConfig> configRef;
    private final ConcurrentHashMap<UUID, Long> denialCooldowns = new ConcurrentHashMap<>();

    public MessageService(PluginConfig initialConfig) {
        this.configRef = new AtomicReference<>(Objects.requireNonNull(initialConfig, "initialConfig cannot be null"));
    }

    public void updateConfig(PluginConfig newConfig) {
        this.configRef.set(Objects.requireNonNull(newConfig, "newConfig cannot be null"));
    }

    public Component parse(String key, String fallback, TagResolver... resolvers) {
        PluginConfig cfg = configRef.get();
        String raw = cfg.getRawMessage(key, fallback);
        TagResolver.Builder builder = TagResolver.builder()
                .resolver(Placeholder.parsed("prefix", cfg.getPrefix()));
        if (resolvers != null) {
            for (TagResolver resolver : resolvers) {
                if (resolver != null) {
                    builder.resolver(resolver);
                }
            }
        }
        return MM.deserialize(raw, builder.build());
    }

    public Component parseLiteral(String miniMessage, TagResolver... resolvers) {
        PluginConfig cfg = configRef.get();
        TagResolver.Builder builder = TagResolver.builder()
                .resolver(Placeholder.parsed("prefix", cfg.getPrefix()));
        if (resolvers != null) {
            for (TagResolver resolver : resolvers) {
                if (resolver != null) {
                    builder.resolver(resolver);
                }
            }
        }
        return MM.deserialize(miniMessage, builder.build());
    }

    public void send(Audience audience, String key, String fallback, TagResolver... resolvers) {
        Objects.requireNonNull(audience, "audience cannot be null");
        audience.sendMessage(parse(key, fallback, resolvers));
    }

    /**
     * Sends a protection denial message throttled by the configured per-UUID cooldown.
     */
    public void sendDenialThrottled(Player player, String key, String fallback, TagResolver... resolvers) {
        Objects.requireNonNull(player, "player cannot be null");
        long cooldownMs = configRef.get().getDenialMessageCooldownMillis();
        if (cooldownMs > 0L) {
            long now = System.currentTimeMillis();
            Long last = denialCooldowns.get(player.getUniqueId());
            if (last != null && (now - last) < cooldownMs) {
                return;
            }
            denialCooldowns.put(player.getUniqueId(), now);
        }
        player.sendMessage(parse(key, fallback, resolvers));
    }

    public void sendActionBar(Player player, String key, String fallback, TagResolver... resolvers) {
        Objects.requireNonNull(player, "player cannot be null");
        player.sendActionBar(parse(key, fallback, resolvers));
    }

    public void sendTitle(
            Player player,
            String titleKey,
            String titleFallback,
            String subtitleKey,
            String subtitleFallback,
            TagResolver... resolvers
    ) {
        Objects.requireNonNull(player, "player cannot be null");
        Component titleComp = parse(titleKey, titleFallback, resolvers);
        Component subtitleComp = parse(subtitleKey, subtitleFallback, resolvers);
        Title.Times times = Title.Times.times(
                Duration.ofMillis(300),
                Duration.ofMillis(3500),
                Duration.ofMillis(700)
        );
        player.showTitle(Title.title(titleComp, subtitleComp, times));
    }

    public void broadcast(String key, String fallback, TagResolver... resolvers) {
        Bukkit.getServer().broadcast(parse(key, fallback, resolvers));
    }

    public void clearPlayerState(UUID uuid) {
        if (uuid != null) {
            denialCooldowns.remove(uuid);
        }
    }

    public void clearAllTransientState() {
        denialCooldowns.clear();
    }
}