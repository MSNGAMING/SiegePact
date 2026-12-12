package com.nexusdev.siegepact.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.RaidMode;
import com.nexusdev.siegepact.model.TrustRole;
import com.nexusdev.siegepact.utils.MessageService;
import com.nexusdev.siegepact.utils.TimeFormatter;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Native Paper Brigadier command tree for /siege admin <subcommand> (requires siegepact.admin).
 */
public final class SiegeAdminCommand {

    private final ClaimManager claimManager;
    private final RaidStateManager raidStateManager;
    private final MessageService messages;
    private final Runnable reloadCallback;

    public SiegeAdminCommand(
            ClaimManager claimManager,
            RaidStateManager raidStateManager,
            MessageService messages,
            Runnable reloadCallback
    ) {
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.messages = Objects.requireNonNull(messages, "messages cannot be null");
        this.reloadCallback = Objects.requireNonNull(reloadCallback, "reloadCallback cannot be null");
    }

    public LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("siege")
                .requires(source -> source.getSender().hasPermission("siegepact.admin"))
                .then(Commands.literal("admin")
                        .then(Commands.literal("inspect")
                                .executes(ctx -> executeInspect(ctx.getSource().getSender())))
                        .then(Commands.literal("forcepeaceful")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests((ctx, builder) -> suggestOnlinePlayers(builder))
                                        .executes(ctx -> executeForcePeaceful(
                                                ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player")
                                        ))))
                        .then(Commands.literal("clearcooldown")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests((ctx, builder) -> suggestOnlinePlayers(builder))
                                        .executes(ctx -> executeClearCooldown(
                                                ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player")
                                        ))))
                        .then(Commands.literal("unclaim")
                                .executes(ctx -> executeAdminUnclaim(ctx.getSource().getSender())))
                        .then(Commands.literal("reload")
                                .executes(ctx -> {
                                    reloadCallback.run();
                                    messages.send(ctx.getSource().getSender(), "admin-reloaded", "<prefix><green>SiegePact configuration reloaded.");
                                    return Command.SINGLE_SUCCESS;
                                })))
                .build();
    }

    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestOnlinePlayers(
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
        String prefix = builder.getRemainingLowerCase();
        for (Player online : Bukkit.getOnlinePlayers()) {
            String name = online.getName();
            if (name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                builder.suggest(name);
            }
        }
        return builder.buildFuture();
    }

    private int executeInspect(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.parseLiteral("<prefix><red>Only a player can inspect their current chunk."));
            return Command.SINGLE_SUCCESS;
        }

        Location loc = player.getLocation();
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;
        Claim claim = claimManager.getClaim(loc);

        player.sendMessage(messages.parseLiteral(
                "<prefix><gold><bold>Admin Chunk Inspection</bold></gold> <gray>(" + cx + ", " + cz + " in " + loc.getWorld().getName() + ")</gray>"
        ));

        if (claim == null) {
            player.sendMessage(messages.parseLiteral("<gray>  • Status: <green>Unclaimed Wilderness</green>"));
            return Command.SINGLE_SUCCESS;
        }

        UUID ownerUuid = claim.getOwnerUuid();
        String ownerName = raidStateManager.resolvePlayerName(ownerUuid);
        RaidMode ownerMode = raidStateManager.getMode(ownerUuid);
        long siegeRemaining = raidStateManager.getRemainingSiegeMillis(ownerUuid);
        boolean offlineProtected = raidStateManager.isOfflineProtected(ownerUuid);
        int ownerClaims = claimManager.getClaimCount(ownerUuid);
        int ownerMax = claimManager.getMaxChunksCached(ownerUuid);

        player.sendMessage(messages.parseLiteral("<gray>  • Owner: <white>" + ownerName + "</white> <dark_gray>(" + ownerUuid + ")</dark_gray>"));
        player.sendMessage(messages.parseLiteral(
                "<gray>  • Mode: " + (ownerMode == RaidMode.RAIDER ? "<red>RAIDER</red>" : "<aqua>PEACEFUL</aqua>")
                        + " <gray>| Claims: <white>" + ownerClaims + "/" + ownerMax + "</white>"
        ));
        player.sendMessage(messages.parseLiteral(
                "<gray>  • Siege Lock: " + (siegeRemaining > 0L
                        ? "<dark_red>ACTIVE (" + TimeFormatter.formatDuration(siegeRemaining) + ")</dark_red>"
                        : "<green>None</green>")
                        + " <gray>| Offline Protected: <white>" + offlineProtected + "</white>"
        ));

        Map<UUID, TrustRole> trusted = claim.getTrustedMembersView();
        if (trusted.isEmpty()) {
            player.sendMessage(messages.parseLiteral("<gray>  • Trusted: <dark_gray>None</dark_gray>"));
        } else {
            StringBuilder list = new StringBuilder();
            for (var entry : trusted.entrySet()) {
                if (!list.isEmpty()) {
                    list.append(", ");
                }
                list.append(raidStateManager.resolvePlayerName(entry.getKey()))
                        .append(" [")
                        .append(entry.getValue().name())
                        .append("]");
            }
            player.sendMessage(messages.parseLiteral("<gray>  • Trusted (" + trusted.size() + "): <white>" + list + "</white>"));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeForcePeaceful(CommandSender sender, String targetName) {
        UUID targetUuid = raidStateManager.resolveKnownUuidByName(targetName);
        if (targetUuid == null) {
            sender.sendMessage(messages.parseLiteral("<prefix><red>Unknown player <white>" + targetName + "</white>."));
            return Command.SINGLE_SUCCESS;
        }
        raidStateManager.forcePeaceful(targetUuid);
        messages.send(
                sender,
                "admin-force-peaceful",
                "<prefix><green>Forced <white><target></white> into PEACEFUL mode and cleared Siege Lock.",
                Placeholder.unparsed("target", raidStateManager.resolvePlayerName(targetUuid))
        );
        return Command.SINGLE_SUCCESS;
    }

    private int executeClearCooldown(CommandSender sender, String targetName) {
        UUID targetUuid = raidStateManager.resolveKnownUuidByName(targetName);
        if (targetUuid == null) {
            sender.sendMessage(messages.parseLiteral("<prefix><red>Unknown player <white>" + targetName + "</white>."));
            return Command.SINGLE_SUCCESS;
        }
        raidStateManager.clearCooldown(targetUuid);
        messages.send(
                sender,
                "admin-clear-cooldown",
                "<prefix><green>Cleared Raider cooldown and Siege Lock for <white><target></white>.",
                Placeholder.unparsed("target", raidStateManager.resolvePlayerName(targetUuid))
        );
        return Command.SINGLE_SUCCESS;
    }

    private int executeAdminUnclaim(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.parseLiteral("<prefix><red>Only a player can unclaim their current chunk."));
            return Command.SINGLE_SUCCESS;
        }
        Location loc = player.getLocation();
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;

        ClaimManager.ClaimActionResult res = claimManager.unclaimChunk(
                player.getUniqueId(),
                loc.getWorld().getUID(),
                cx,
                cz,
                true
        );

        if (res.status() == ClaimManager.ClaimActionStatus.NOT_CLAIMED) {
            messages.send(player, "unclaim-not-claimed", "<prefix><red>This chunk is not claimed.");
        } else {
            messages.send(
                    player,
                    "admin-unclaimed",
                    "<prefix><yellow>Forcefully unclaimed (<chunk_x>, <chunk_z>).",
                    Placeholder.unparsed("chunk_x", String.valueOf(cx)),
                    Placeholder.unparsed("chunk_z", String.valueOf(cz))
            );
        }
        return Command.SINGLE_SUCCESS;
    }
}