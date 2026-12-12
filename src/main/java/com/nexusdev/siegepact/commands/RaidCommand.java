package com.nexusdev.siegepact.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.model.RaidMode;
import com.nexusdev.siegepact.ui.DialogUiService;
import com.nexusdev.siegepact.utils.MessageService;
import com.nexusdev.siegepact.utils.TimeFormatter;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Objects;
import java.util.UUID;

/**
 * Native Paper Brigadier command tree for /raid.
 */
public final class RaidCommand {

    private final ClaimManager claimManager;
    private final RaidStateManager raidStateManager;
    private final DialogUiService uiService;
    private final MessageService messages;

    public RaidCommand(
            ClaimManager claimManager,
            RaidStateManager raidStateManager,
            DialogUiService uiService,
            MessageService messages
    ) {
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.uiService = Objects.requireNonNull(uiService, "uiService cannot be null");
        this.messages = Objects.requireNonNull(messages, "messages cannot be null");
    }

    public LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("raid")
                .requires(source -> source.getSender().hasPermission("siegepact.use"))
                .executes(ctx -> {
                    Player player = requirePlayer(ctx.getSource().getSender());
                    if (player != null) {
                        uiService.openRaidDashboard(player);
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.literal("enable")
                        .executes(ctx -> {
                            Player player = requirePlayer(ctx.getSource().getSender());
                            if (player != null) {
                                uiService.handleEnableRaider(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("disable")
                        .executes(ctx -> {
                            Player player = requirePlayer(ctx.getSource().getSender());
                            if (player != null) {
                                uiService.handleDisableRaider(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("status")
                        .executes(ctx -> executeStatus(ctx.getSource().getSender())))
                .build();
    }

    private int executeStatus(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }

        UUID uuid = player.getUniqueId();
        RaidMode mode = raidStateManager.getMode(uuid);
        int used = claimManager.getClaimCount(uuid);
        int max = claimManager.getMaxChunks(player);
        long siege = raidStateManager.getRemainingSiegeMillis(uuid);
        long warmup = raidStateManager.getRemainingWarmupMillis(uuid);
        long cooldown = raidStateManager.getRemainingOptOutCooldownMillis(uuid);

        player.sendMessage(messages.parseLiteral("<prefix><gold><bold>Raid Status Overview</bold></gold>"));
        player.sendMessage(messages.parseLiteral(
                "<gray>  • Stance: " + (mode == RaidMode.RAIDER ? "<red><bold>RAIDER</bold></red>" : "<aqua><bold>PEACEFUL</bold></aqua>")
        ));
        player.sendMessage(messages.parseLiteral(
                "<gray>  • Claims: <white>" + used + "</white> / <white>" + max + "</white>"
        ));
        if (siege > 0L) {
            player.sendMessage(messages.parseLiteral(
                    "<gray>  • Siege Lock: <dark_red><bold>ACTIVE</bold></dark_red> <red>(" + TimeFormatter.formatDuration(siege) + ")</red>"
            ));
        } else {
            player.sendMessage(messages.parseLiteral("<gray>  • Siege Lock: <green>None</green>"));
        }
        if (warmup > 0L) {
            player.sendMessage(messages.parseLiteral(
                    "<gray>  • Raider Warmup: <gold>" + TimeFormatter.formatDuration(warmup) + " remaining</gold>"
            ));
        }
        if (mode == RaidMode.RAIDER && cooldown > 0L) {
            player.sendMessage(messages.parseLiteral(
                    "<gray>  • Opt-Out Cooldown: <yellow>" + TimeFormatter.formatDuration(cooldown) + " remaining</yellow>"
            ));
        }
        return Command.SINGLE_SUCCESS;
    }

    private Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        sender.sendMessage(messages.parseLiteral("<prefix><red>This command can only be executed by a player."));
        return null;
    }
}