package com.nexusdev.siegepact.ui;

import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.RaidMode;
import com.nexusdev.siegepact.utils.MessageService;
import com.nexusdev.siegepact.utils.TimeFormatter;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Zero-chest-GUI Cross-Play Dashboard Service.
 * - Java Edition: Paper 26.3 native Dialog API (io.papermc.paper.dialog.Dialog)
 * - Bedrock Edition: Floodgate Cumulus SimpleForm via soft-hooked FloodgateUiBridge
 */
public final class DialogUiService {

    private final Plugin plugin;
    private final ClaimManager claimManager;
    private final RaidStateManager raidStateManager;
    private final BorderVisualizer borderVisualizer;
    private final MessageService messages;
    private final AtomicReference<PluginConfig> configRef;
    private final FloodgateUiBridge floodgateBridge;

    public DialogUiService(
            Plugin plugin,
            ClaimManager claimManager,
            RaidStateManager raidStateManager,
            BorderVisualizer borderVisualizer,
            MessageService messages,
            PluginConfig config,
            FloodgateUiBridge floodgateBridge
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.borderVisualizer = Objects.requireNonNull(borderVisualizer, "borderVisualizer cannot be null");
        this.messages = Objects.requireNonNull(messages, "messages cannot be null");
        this.configRef = new AtomicReference<>(Objects.requireNonNull(config, "config cannot be null"));
        this.floodgateBridge = floodgateBridge;
    }

    public void updateConfig(PluginConfig newConfig) {
        this.configRef.set(Objects.requireNonNull(newConfig, "newConfig cannot be null"));
    }

    public void openRaidDashboard(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        UUID uuid = player.getUniqueId();
        RaidMode mode = raidStateManager.getMode(uuid);
        int used = claimManager.getClaimCount(uuid);
        int max = claimManager.getMaxChunks(player);
        long siegeRemaining = raidStateManager.getRemainingSiegeMillis(uuid);
        long warmupRemaining = raidStateManager.getRemainingWarmupMillis(uuid);
        long optOutRemaining = raidStateManager.getRemainingOptOutCooldownMillis(uuid);

        if (isBedrock(uuid)) {
            openBedrockRaidForm(player, mode, used, max, siegeRemaining, warmupRemaining, optOutRemaining);
            return;
        }

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(messages.parseLiteral(
                mode == RaidMode.RAIDER
                        ? "<gray>Current Stance: <red><bold>RAIDER</bold></red> <dark_gray>(Mutual Raiding Enabled)</dark_gray>"
                        : "<gray>Current Stance: <aqua><bold>PEACEFUL</bold></aqua> <dark_gray>(Claims Protected)</dark_gray>"
        )));
        body.add(DialogBody.plainMessage(messages.parseLiteral(
                "<gray>Claimed Chunks: <white>" + used + "</white> / <white>" + max + "</white>"
                        + (mode == RaidMode.PEACEFUL
                        ? " <dark_gray>(+" + configRef.get().getRaiderBonusChunks() + " in Raider mode)</dark_gray>"
                        : " <gold>(Raider bonus active)</gold>")
        )));

        if (siegeRemaining > 0L) {
            body.add(DialogBody.plainMessage(messages.parseLiteral(
                    "<dark_red><bold>⚔ SIEGE LOCK ACTIVE:</bold></dark_red> <red>" + TimeFormatter.formatDuration(siegeRemaining) + " remaining</red>"
            )));
        } else if (warmupRemaining > 0L) {
            body.add(DialogBody.plainMessage(messages.parseLiteral(
                    "<gold>⚔ Raider Warmup:</gold> <white>" + TimeFormatter.formatDuration(warmupRemaining) + " remaining</white>"
            )));
        } else if (mode == RaidMode.RAIDER && optOutRemaining > 0L) {
            body.add(DialogBody.plainMessage(messages.parseLiteral(
                    "<yellow>Opt-Out Cooldown:</yellow> <white>" + TimeFormatter.formatDuration(optOutRemaining) + " remaining</white>"
            )));
        } else {
            body.add(DialogBody.plainMessage(messages.parseLiteral(
                    "<green>Siege Status: Clear (No active lock)</green>"
            )));
        }

        List<ActionButton> buttons = new ArrayList<>();
        if (mode == RaidMode.PEACEFUL && warmupRemaining <= 0L) {
            buttons.add(buildActionButton(
                    "<red><bold>Enable Raider Mode</bold></red>",
                    "<gray>Start opt-in warmup to raid Raiders and unlock bonus claims.",
                    () -> handleEnableRaider(player)
            ));
        } else if (warmupRemaining > 0L) {
            buttons.add(buildActionButton(
                    "<yellow>Cancel Warmup</yellow>",
                    "<gray>Abort pending Raider transition and stay Peaceful.",
                    () -> handleDisableRaider(player)
            ));
        } else {
            buttons.add(buildActionButton(
                    "<aqua><bold>Switch to Peaceful</bold></aqua>",
                    "<gray>Opt out of raiding once cooldown and Siege Lock are clear.",
                    () -> handleDisableRaider(player)
            ));
        }

        buttons.add(buildActionButton(
                "<green>Visualize Borders</green>",
                "<gray>Highlight nearby claim boundaries for " + configRef.get().getVisualizerDurationSeconds() + "s.",
                () -> borderVisualizer.start(player)
        ));

        buttons.add(buildActionButton(
                "<gold>Chunk Claim Info</gold>",
                "<gray>Inspect the chunk you are currently standing in.",
                () -> openClaimInfoDashboard(player)
        ));

        ActionButton closeButton = ActionButton.builder(messages.parseLiteral("<gray>Close</gray>")).build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(messages.parseLiteral("<gradient:#ff4b2b:#ff9068><bold>SiegePact — Raid Status</bold></gradient>"))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons, closeButton, 2))
        );

        player.showDialog(dialog);
    }

    public void openClaimInfoDashboard(Player player) {
        Objects.requireNonNull(player, "player cannot be null");
        UUID uuid = player.getUniqueId();
        Location loc = player.getLocation();
        World world = loc.getWorld();
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;
        Claim claim = claimManager.getClaim(loc);
        int used = claimManager.getClaimCount(uuid);
        int max = claimManager.getMaxChunks(player);

        if (isBedrock(uuid)) {
            openBedrockClaimForm(player, world.getName(), chunkX, chunkZ, claim, used, max);
            return;
        }

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(messages.parseLiteral(
                "<gray>Current Chunk: <white>(" + chunkX + ", " + chunkZ + ")</white> in <white>" + world.getName() + "</white>"
        )));
        body.add(DialogBody.plainMessage(messages.parseLiteral(
                "<gray>Your Claims: <white>" + used + "</white> / <white>" + max + "</white>"
        )));

        if (claim == null) {
            body.add(DialogBody.plainMessage(messages.parseLiteral(
                    "<green>Territory: Unclaimed Wilderness</green>"
            )));
        } else {
            String ownerName = raidStateManager.resolvePlayerName(claim.getOwnerUuid());
            RaidMode ownerMode = raidStateManager.getMode(claim.getOwnerUuid());
            long ownerSiege = raidStateManager.getRemainingSiegeMillis(claim.getOwnerUuid());
            boolean offlineProtected = raidStateManager.isOfflineProtected(claim.getOwnerUuid());

            body.add(DialogBody.plainMessage(messages.parseLiteral(
                    "<gray>Owner: <white>" + ownerName + "</white> "
                            + (ownerMode == RaidMode.RAIDER ? "<red>[RAIDER]</red>" : "<aqua>[PEACEFUL]</aqua>")
            )));
            body.add(DialogBody.plainMessage(messages.parseLiteral(
                    "<gray>Trusted Members: <white>" + claim.getTrustedMembersView().size() + "</white>"
            )));

            if (ownerSiege > 0L) {
                body.add(DialogBody.plainMessage(messages.parseLiteral(
                        "<dark_red><bold>⚔ UNDER ACTIVE SIEGE:</bold></dark_red> <red>" + TimeFormatter.formatDuration(ownerSiege) + "</red>"
                )));
            } else if (offlineProtected) {
                body.add(DialogBody.plainMessage(messages.parseLiteral(
                        "<yellow>Status: Offline-Protected (Peaceful Logout)</yellow>"
                )));
            }
        }

        List<ActionButton> buttons = new ArrayList<>();
        if (claim == null) {
            buttons.add(buildActionButton(
                    "<green><bold>Claim This Chunk</bold></green>",
                    "<gray>Claim (" + chunkX + ", " + chunkZ + ") for your territory.",
                    () -> handleQuickClaim(player)
            ));
        } else if (claim.isOwner(uuid)) {
            buttons.add(buildActionButton(
                    "<yellow>Unclaim This Chunk</yellow>",
                    "<gray>Release (" + chunkX + ", " + chunkZ + ") back to wilderness.",
                    () -> handleQuickUnclaim(player)
            ));
        }

        buttons.add(buildActionButton(
                "<aqua>Visualize Borders</aqua>",
                "<gray>Render particle claim boundaries around you.",
                () -> borderVisualizer.start(player)
        ));

        buttons.add(buildActionButton(
                "<red>Raid Status</red>",
                "<gray>Open your SiegePact Raid Mode dashboard.",
                () -> openRaidDashboard(player)
        ));

        ActionButton closeButton = ActionButton.builder(messages.parseLiteral("<gray>Close</gray>")).build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(messages.parseLiteral("<gradient:#38ef7d:#11998e><bold>SiegePact — Claim Info</bold></gradient>"))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons, closeButton, 2))
        );

        player.showDialog(dialog);
    }

    private ActionButton buildActionButton(String labelMiniMessage, String tooltipMiniMessage, Runnable onPlayerThread) {
        DialogAction action = DialogAction.customClick(
                (view, audience) -> {
                    if (audience instanceof Player player) {
                        player.getScheduler().run(plugin, task -> onPlayerThread.run(), null);
                    }
                },
                ClickCallback.Options.builder().uses(1).build()
        );
        return ActionButton.builder(messages.parseLiteral(labelMiniMessage))
                .tooltip(messages.parseLiteral(tooltipMiniMessage))
                .action(action)
                .build();
    }

    private void openBedrockRaidForm(
            Player player,
            RaidMode mode,
            int used,
            int max,
            long siegeRemaining,
            long warmupRemaining,
            long optOutRemaining
    ) {
        StringBuilder content = new StringBuilder();
        content.append("Current Stance: ").append(mode.name()).append("\n");
        content.append("Claimed Chunks: ").append(used).append(" / ").append(max).append("\n");
        if (siegeRemaining > 0L) {
            content.append("SIEGE LOCK: ").append(TimeFormatter.formatDuration(siegeRemaining)).append(" remaining\n");
        } else if (warmupRemaining > 0L) {
            content.append("Warmup: ").append(TimeFormatter.formatDuration(warmupRemaining)).append(" remaining\n");
        } else if (mode == RaidMode.RAIDER && optOutRemaining > 0L) {
            content.append("Opt-Out Cooldown: ").append(TimeFormatter.formatDuration(optOutRemaining)).append(" remaining\n");
        } else {
            content.append("Siege Status: Clear\n");
        }

        List<FloodgateUiBridge.FormAction> actions = new ArrayList<>();
        if (mode == RaidMode.PEACEFUL && warmupRemaining <= 0L) {
            actions.add(new FloodgateUiBridge.FormAction("Enable Raider Mode", () -> handleEnableRaider(player)));
        } else if (warmupRemaining > 0L) {
            actions.add(new FloodgateUiBridge.FormAction("Cancel Raider Warmup", () -> handleDisableRaider(player)));
        } else {
            actions.add(new FloodgateUiBridge.FormAction("Switch to Peaceful Mode", () -> handleDisableRaider(player)));
        }
        actions.add(new FloodgateUiBridge.FormAction("Visualize Claim Borders", () -> borderVisualizer.start(player)));
        actions.add(new FloodgateUiBridge.FormAction("Inspect Current Chunk", () -> openClaimInfoDashboard(player)));

        floodgateBridge.openSimpleForm(player.getUniqueId(), "SiegePact — Raid Status", content.toString(), actions);
    }

    private void openBedrockClaimForm(
            Player player,
            String worldName,
            int chunkX,
            int chunkZ,
            Claim claim,
            int used,
            int max
    ) {
        StringBuilder content = new StringBuilder();
        content.append("Chunk: (").append(chunkX).append(", ").append(chunkZ).append(") in ").append(worldName).append("\n");
        content.append("Your Claims: ").append(used).append(" / ").append(max).append("\n");

        if (claim == null) {
            content.append("Owner: Unclaimed Wilderness\n");
        } else {
            String ownerName = raidStateManager.resolvePlayerName(claim.getOwnerUuid());
            RaidMode ownerMode = raidStateManager.getMode(claim.getOwnerUuid());
            content.append("Owner: ").append(ownerName).append(" [").append(ownerMode.name()).append("]\n");
            content.append("Trusted Members: ").append(claim.getTrustedMembersView().size()).append("\n");
            long ownerSiege = raidStateManager.getRemainingSiegeMillis(claim.getOwnerUuid());
            if (ownerSiege > 0L) {
                content.append("UNDER SIEGE: ").append(TimeFormatter.formatDuration(ownerSiege)).append("\n");
            } else if (raidStateManager.isOfflineProtected(claim.getOwnerUuid())) {
                content.append("Offline Protection: Active\n");
            }
        }

        List<FloodgateUiBridge.FormAction> actions = new ArrayList<>();
        if (claim == null) {
            actions.add(new FloodgateUiBridge.FormAction("Claim This Chunk", () -> handleQuickClaim(player)));
        } else if (claim.isOwner(player.getUniqueId())) {
            actions.add(new FloodgateUiBridge.FormAction("Unclaim This Chunk", () -> handleQuickUnclaim(player)));
        }
        actions.add(new FloodgateUiBridge.FormAction("Visualize Claim Borders", () -> borderVisualizer.start(player)));
        actions.add(new FloodgateUiBridge.FormAction("Raid Status Dashboard", () -> openRaidDashboard(player)));

        floodgateBridge.openSimpleForm(player.getUniqueId(), "SiegePact — Claim Info", content.toString(), actions);
    }

    public void handleEnableRaider(Player player) {
        RaidStateManager.ToggleResult result = raidStateManager.requestEnableRaider(player);
        switch (result.status()) {
            case ALREADY_RAIDER -> messages.send(player, "raid-already-raider", "<prefix><red>You are already in RAIDER mode.");
            case ALREADY_WARMING_UP -> messages.send(
                    player,
                    "raid-already-warming",
                    "<prefix><yellow>Warmup already in progress: <white><remaining></white>.",
                    Placeholder.unparsed("remaining", TimeFormatter.formatDuration(result.remainingMillis()))
            );
            case WARMUP_STARTED -> messages.send(
                    player,
                    "raid-warmup-started",
                    "<prefix><gold>Raider warmup started! Active in <white><remaining></white>.",
                    Placeholder.unparsed("remaining", TimeFormatter.formatDuration(result.remainingMillis()))
            );
            case ENABLED_IMMEDIATELY -> messages.send(player, "raid-enabled-self", "<prefix><red>RAIDER mode is now active!");
            default -> {
            }
        }
    }

    public void handleDisableRaider(Player player) {
        RaidStateManager.ToggleResult result = raidStateManager.requestDisableRaider(player);
        switch (result.status()) {
            case ALREADY_PEACEFUL -> messages.send(player, "raid-already-peaceful", "<prefix><aqua>You are already in PEACEFUL mode.");
            case WARMUP_CANCELLED -> messages.send(player, "raid-warmup-cancelled", "<prefix><green>Raider warmup cancelled.");
            case BLOCKED_BY_SIEGE -> messages.send(
                    player,
                    "raid-disable-blocked-siege",
                    "<prefix><red>Blocked by active Siege Lock (<white><remaining></white>).",
                    Placeholder.unparsed("remaining", TimeFormatter.formatDuration(result.remainingMillis()))
            );
            case BLOCKED_BY_COOLDOWN -> messages.send(
                    player,
                    "raid-disable-blocked-cooldown",
                    "<prefix><red>Must wait <white><remaining></white> before opting out.",
                    Placeholder.unparsed("remaining", TimeFormatter.formatDuration(result.remainingMillis()))
            );
            case DISABLED_SUCCESS -> messages.send(player, "raid-disabled-self", "<prefix><aqua>PEACEFUL mode active.");
            default -> {
            }
        }
    }

    public void handleQuickClaim(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;

        ClaimManager.ClaimActionResult res = claimManager.claimChunk(player, world, chunkX, chunkZ);
        switch (res.status()) {
            case SUCCESS -> messages.send(
                    player,
                    "claim-success",
                    "<prefix><green>Claimed (<chunk_x>, <chunk_z>) in <world> (<used>/<max>).",
                    Placeholder.unparsed("chunk_x", String.valueOf(chunkX)),
                    Placeholder.unparsed("chunk_z", String.valueOf(chunkZ)),
                    Placeholder.unparsed("world", world.getName()),
                    Placeholder.unparsed("used", String.valueOf(res.usedChunks())),
                    Placeholder.unparsed("max", String.valueOf(res.maxChunks()))
            );
            case ALREADY_CLAIMED -> messages.send(
                    player,
                    "claim-already-owned",
                    "<prefix><red>Already claimed by <white><owner></white>.",
                    Placeholder.unparsed("owner", raidStateManager.resolvePlayerName(res.claim().getOwnerUuid()))
            );
            case WORLD_DISABLED -> messages.send(
                    player,
                    "claim-world-disabled",
                    "<prefix><red>Claiming is disabled in <white><world></white>.",
                    Placeholder.unparsed("world", world.getName())
            );
            case LIMIT_REACHED -> messages.send(
                    player,
                    "claim-limit-reached",
                    "<prefix><red>Claim limit reached (<used>/<max>).",
                    Placeholder.unparsed("used", String.valueOf(res.usedChunks())),
                    Placeholder.unparsed("max", String.valueOf(res.maxChunks())),
                    Placeholder.unparsed("bonus", String.valueOf(configRef.get().getRaiderBonusChunks()))
            );
            default -> {
            }
        }
    }

    public void handleQuickUnclaim(Player player) {
        Location loc = player.getLocation();
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;

        ClaimManager.ClaimActionResult res = claimManager.unclaimChunk(
                player.getUniqueId(),
                loc.getWorld().getUID(),
                chunkX,
                chunkZ,
                false
        );
        switch (res.status()) {
            case SUCCESS -> messages.send(
                    player,
                    "unclaim-success",
                    "<prefix><yellow>Unclaimed (<chunk_x>, <chunk_z>) (<used>/<max>).",
                    Placeholder.unparsed("chunk_x", String.valueOf(chunkX)),
                    Placeholder.unparsed("chunk_z", String.valueOf(chunkZ)),
                    Placeholder.unparsed("used", String.valueOf(res.usedChunks())),
                    Placeholder.unparsed("max", String.valueOf(res.maxChunks()))
            );
            case NOT_CLAIMED -> messages.send(player, "unclaim-not-claimed", "<prefix><red>This chunk is not claimed.");
            case NOT_OWNER -> messages.send(player, "unclaim-not-owner", "<prefix><red>Only the claim owner can unclaim this chunk.");
            default -> {
            }
        }
    }

    private boolean isBedrock(UUID uuid) {
        return floodgateBridge != null && floodgateBridge.isBedrockPlayer(uuid);
    }
}