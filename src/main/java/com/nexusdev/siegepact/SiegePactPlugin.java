package com.nexusdev.siegepact;

import com.nexusdev.siegepact.commands.ClaimCommand;
import com.nexusdev.siegepact.commands.RaidCommand;
import com.nexusdev.siegepact.commands.SiegeAdminCommand;
import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.integrations.DiscordWebhookClient;
import com.nexusdev.siegepact.integrations.SiegePactPlaceholderExpansion;
import com.nexusdev.siegepact.listeners.PlayerSessionListener;
import com.nexusdev.siegepact.listeners.ProtectionListener;
import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.storage.DatabaseManager;
import com.nexusdev.siegepact.ui.BorderVisualizer;
import com.nexusdev.siegepact.ui.DialogUiService;
import com.nexusdev.siegepact.ui.FloodgateUiBridge;
import com.nexusdev.siegepact.utils.MessageService;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.List;
import java.util.logging.Level;

/**
 * SiegePact entrypoint — strictly lifecycle orchestration, dependency injection,
 * soft-hook detection, and native Brigadier command registration.
 */
public final class SiegePactPlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private MessageService messageService;
    private DatabaseManager databaseManager;
    private RaidStateManager raidStateManager;
    private ClaimManager claimManager;
    private ProtectionListener protectionListener;
    private BorderVisualizer borderVisualizer;
    private DialogUiService dialogUiService;
    private DiscordWebhookClient discordWebhookClient;
    private SiegePactPlaceholderExpansion placeholderExpansion;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.pluginConfig = PluginConfig.load(getConfig(), getLogger());
        this.messageService = new MessageService(pluginConfig);

        // 1. Initialize SQLite (WAL + foreign_keys=ON) & hydrate in-memory caches
        this.databaseManager = new DatabaseManager(this, pluginConfig);
        try {
            databaseManager.initialize();
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Fatal SQLite initialization failure — disabling SiegePact.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.raidStateManager = new RaidStateManager(this, databaseManager, messageService, pluginConfig);
        this.claimManager = new ClaimManager(this, databaseManager, raidStateManager, pluginConfig);

        try {
            raidStateManager.loadFromStorage();
            claimManager.loadFromStorage();
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Failed to hydrate SiegePact caches from SQLite — disabling plugin.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // 2. Wire async Discord webhook client
        this.discordWebhookClient = new DiscordWebhookClient(this, pluginConfig);
        raidStateManager.setNotificationHook(discordWebhookClient);

        // 3. Initialize Border Visualizer & Cross-Play UI (Java Dialog + optional Floodgate Cumulus)
        this.borderVisualizer = new BorderVisualizer(this, claimManager, raidStateManager, messageService, pluginConfig);
        FloodgateUiBridge floodgateBridge = initializeFloodgateBridge();
        this.dialogUiService = new DialogUiService(
                this,
                claimManager,
                raidStateManager,
                borderVisualizer,
                messageService,
                pluginConfig,
                floodgateBridge
        );

        // 4. Register Folia-safe listeners
        PluginManager pm = getServer().getPluginManager();
        this.protectionListener = new ProtectionListener(this, claimManager, raidStateManager, messageService, pluginConfig);
        pm.registerEvents(protectionListener, this);
        pm.registerEvents(new PlayerSessionListener(raidStateManager, claimManager, borderVisualizer::stop), this);

        // 5. Register native Brigadier commands via Paper LifecycleEvents.COMMANDS
        ClaimCommand claimCommand = new ClaimCommand(claimManager, raidStateManager, borderVisualizer, dialogUiService, messageService);
        RaidCommand raidCommand = new RaidCommand(claimManager, raidStateManager, dialogUiService, messageService);
        SiegeAdminCommand adminCommand = new SiegeAdminCommand(claimManager, raidStateManager, messageService, this::reloadPluginConfig);

        this.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            var registrar = event.registrar();
            registrar.register(claimCommand.build(), "Manage chunk claims, trust, and border visualization", List.of("claims"));
            registrar.register(raidCommand.build(), "Manage your mutual opt-in Raider mode and Siege status", List.of("siegepact"));
            registrar.register(adminCommand.build(), "Administrative SiegePact claim and raid controls");
        });

        // 6. Start GlobalRegion expiration ticks & soft-hook PlaceholderAPI
        raidStateManager.startGlobalTick();
        initializePlaceholderApi();

        getLogger().info("SiegePact v" + getPluginMeta().getVersion() + " enabled cleanly (Paper/Purpur/Folia ready).");
    }

    @Override
    public void onDisable() {
        if (placeholderExpansion != null) {
            try {
                placeholderExpansion.unregister();
            } catch (Throwable ignored) {
            }
            placeholderExpansion = null;
        }
        if (borderVisualizer != null) {
            borderVisualizer.shutdown();
        }
        if (raidStateManager != null) {
            // Enqueues final logout timestamps into the FIFO queue before DatabaseManager drains
            raidStateManager.shutdown();
        }
        if (protectionListener != null) {
            protectionListener.clearTransientCaches();
        }
        if (messageService != null) {
            messageService.clearAllTransientState();
        }
        if (databaseManager != null) {
            databaseManager.shutdown();
        }
        getLogger().info("SiegePact disabled and all SQLite writes flushed cleanly.");
    }

    public void reloadPluginConfig() {
        reloadConfig();
        PluginConfig updated = PluginConfig.load(getConfig(), getLogger());
        this.pluginConfig = updated;

        messageService.updateConfig(updated);
        raidStateManager.updateConfig(updated);
        claimManager.updateConfig(updated);
        protectionListener.updateConfig(updated);
        borderVisualizer.updateConfig(updated);
        dialogUiService.updateConfig(updated);
        discordWebhookClient.updateConfig(updated);
    }

    private FloodgateUiBridge initializeFloodgateBridge() {
        if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
            return null;
        }
        try {
            FloodgateUiBridge bridge = new FloodgateUiBridge(this);
            getLogger().info("Floodgate detected — Bedrock Cumulus SimpleForm UI enabled.");
            return bridge;
        } catch (Throwable ex) {
            getLogger().log(Level.WARNING, "Floodgate detected but Cumulus bridge failed to initialize; falling back to Java Dialogs.", ex);
            return null;
        }
    }

    private void initializePlaceholderApi() {
        if (!Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return;
        }
        try {
            this.placeholderExpansion = new SiegePactPlaceholderExpansion(this, claimManager, raidStateManager);
            if (placeholderExpansion.register()) {
                getLogger().info("PlaceholderAPI detected — registered %siegepact_*% placeholders.");
            }
        } catch (Throwable ex) {
            getLogger().log(Level.WARNING, "PlaceholderAPI detected but expansion failed to register.", ex);
        }
    }
}