package com.nexusdev.siegepact.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.TrustRole;
import com.nexusdev.siegepact.ui.BorderVisualizer;
import com.nexusdev.siegepact.ui.DialogUiService;
import com.nexusdev.siegepact.utils.MessageService;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Native Paper Brigadier command tree for /claim.
 */
public final class ClaimCommand {

    private final ClaimManager claimManager;
    private final RaidStateManager raidStateManager;
    private final BorderVisualizer borderVisualizer;
    private final DialogUiService uiService;
    private final MessageService messages;

    public ClaimCommand(
            ClaimManager claimManager,
            RaidStateManager raidStateManager,
            BorderVisualizer borderVisualizer,
            DialogUiService uiService,
            MessageService messages
    ) {
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.borderVisualizer = Objects.requireNonNull(borderVisualizer, "borderVisualizer cannot be null");
        this.uiService = Objects.requireNonNull(uiService, "uiService cannot be null");
        this.messages = Objects.requireNonNull(messages, "messages cannot be null");
    }

    public LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("claim")
                .requires(source -> source.getSender().hasPermission("siegepact.use"))
                .executes(ctx -> executeClaim(ctx.getSource().getSender()))
                .then(Commands.literal("info")
                        .executes(ctx -> executeInfo(ctx.getSource().getSender())))
                .then(Commands.literal("unclaim")
                        .executes(ctx -> executeUnclaim(ctx.getSource().getSender())))
                .then(Commands.literal("unclaimall")
                        .executes(ctx -> executeUnclaimAll(ctx.getSource().getSender())))
                .then(Commands.literal("list")
                        .executes(ctx -> executeList(ctx.getSource().getSender())))
                .then(Commands.literal("visualize")
                        .executes(ctx -> executeVisualize(ctx.getSource().getSender())))
                .then(Commands.literal("trust")
                        .then(Commands.argument("player", ArgumentTypes.player())
                                .executes(ctx -> {
                                    PlayerSelectorArgumentResolver resolver = ctx.getArgument("player", PlayerSelectorArgumentResolver.class);
                                    List<Player> resolved = resolver.resolve(ctx.getSource());
                                    if (resolved.isEmpty()) {
                                        messages.send(ctx.getSource().getSender(), "player-not-found", "<prefix><red>Target player not found.");
                                        return Command.SINGLE_SUCCESS;
                                    }
                                    Player target = resolved.getFirst();
                                    // Folia cross-region safe: read only immutable UUID and name
                                    return executeTrust(ctx.getSource().getSender(), target.getUniqueId(), target.getName(), TrustRole.MEMBER);
                                })
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            builder.suggest("member");
                                            builder.suggest("manager");
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> {
                                            PlayerSelectorArgumentResolver resolver = ctx.getArgument("player", PlayerSelectorArgumentResolver.class);
                                            List<Player> resolved = resolver.resolve(ctx.getSource());
                                            if (resolved.isEmpty()) {
                                                messages.send(ctx.getSource().getSender(), "player-not-found", "<prefix><red>Target player not found.");
                                                return Command.SINGLE_SUCCESS;
                                            }
                                            String rawRole = StringArgumentType.getString(ctx, "role").toUpperCase(Locale.ROOT);
                                            if (!rawRole.equals("MEMBER") && !rawRole.equals("MANAGER")) {
                                                ctx.getSource().getSender().sendMessage(messages.parseLiteral("<prefix><red>Invalid role. Use <white>member</white> or <white>manager</white>."));
                                                return Command.SINGLE_SUCCESS;
                                            }
                                            Player target = resolved.getFirst();
                                            return executeTrust(ctx.getSource().getSender(), target.getUniqueId(), target.getName(), TrustRole.valueOf(rawRole));
                                        }))))
                .then(Commands.literal("untrust")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    if (ctx.getSource().getSender() instanceof Player player) {
                                        Claim claim = claimManager.getClaim(player.getLocation());
                                        if (claim != null) {
                                            String prefix = builder.getRemainingLowerCase();
                                            for (UUID memberUuid : claim.getTrustedMembersView().keySet()) {
                                                String name = raidStateManager.resolvePlayerName(memberUuid);
                                                if (name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                                                    builder.suggest(name);
                                                }
                                            }
                                        }
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> executeUntrust(
                                        ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")
                                ))))
                .build();
    }

    private int executeClaim(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }
        uiService.handleQuickClaim(player);
        return Command.SINGLE_SUCCESS;
    }

    private int executeInfo(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }
        uiService.openClaimInfoDashboard(player);
        return Command.SINGLE_SUCCESS;
    }

    private int executeUnclaim(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }
        uiService.handleQuickUnclaim(player);
        return Command.SINGLE_SUCCESS;
    }

    private int executeUnclaimAll(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }
        int removed = claimManager.unclaimAll(player.getUniqueId());
        if (removed == 0) {
            messages.send(player, "unclaim-all-none", "<prefix><gray>You have no claimed chunks to release.");
        } else {
            messages.send(
                    player,
                    "unclaim-all-success",
                    "<prefix><yellow>Unclaimed all <white><count></white> of your chunks.",
                    Placeholder.unparsed("count", String.valueOf(removed))
            );
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeList(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }

        List<Claim> claims = claimManager.getClaimsOwnedBy(player.getUniqueId()).stream()
                .sorted(Comparator.comparing(Claim::getWorldUuid)
                        .thenComparingInt(Claim::getChunkX)
                        .thenComparingInt(Claim::getChunkZ))
                .toList();

        int max = claimManager.getMaxChunks(player);
        player.sendMessage(messages.parseLiteral(
                "<prefix><gold><bold>Your Claims</bold></gold> <gray>(<white>" + claims.size() + "</white>/<white>" + max + "</white>)</gray>"
        ));

        if (claims.isEmpty()) {
            player.sendMessage(messages.parseLiteral("<gray>  You do not own any chunks yet. Stand in a chunk and run <white>/claim</white>."));
            return Command.SINGLE_SUCCESS;
        }

        for (Claim claim : claims) {
            World world = Bukkit.getWorld(claim.getWorldUuid());
            String worldName = world != null ? world.getName() : claim.getWorldUuid().toString().substring(0, 8);
            int centerX = (claim.getChunkX() << 4) + 8;
            int centerZ = (claim.getChunkZ() << 4) + 8;
            player.sendMessage(messages.parseLiteral(
                    "<dark_gray>  • </dark_gray><white>" + worldName + "</white> "
                            + "<aqua>Chunk (" + claim.getChunkX() + ", " + claim.getChunkZ() + ")</aqua> "
                            + "<gray>[Block " + centerX + ", " + centerZ + "] • Trusted: " + claim.getTrustedMembersView().size() + "</gray>"
            ));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeVisualize(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }
        borderVisualizer.start(player);
        return Command.SINGLE_SUCCESS;
    }

    private int executeTrust(CommandSender sender, UUID targetUuid, String targetName, TrustRole role) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }

        Location loc = player.getLocation();
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;
        raidStateManager.ensureProfileNamePersisted(targetUuid, targetName);

        ClaimManager.TrustActionStatus status = claimManager.trustPlayer(
                player.getUniqueId(),
                loc.getWorld().getUID(),
                chunkX,
                chunkZ,
                targetUuid,
                role
        );

        switch (status) {
            case SUCCESS -> messages.send(
                    player,
                    "trust-success",
                    "<prefix><green>Trusted <white><target></white> as <aqua><role></aqua> in (<chunk_x>, <chunk_z>).",
                    Placeholder.unparsed("target", targetName),
                    Placeholder.unparsed("role", role.name()),
                    Placeholder.unparsed("chunk_x", String.valueOf(chunkX)),
                    Placeholder.unparsed("chunk_z", String.valueOf(chunkZ))
            );
            case NOT_CLAIMED -> messages.send(player, "unclaim-not-claimed", "<prefix><red>This chunk is not claimed.");
            case TARGET_IS_OWNER -> messages.send(player, "trust-self", "<prefix><red>You already own this claim.");
            case NO_PERMISSION -> messages.send(player, "trust-no-permission", "<prefix><red>You lack permission to manage trust in this chunk.");
            default -> {
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeUntrust(CommandSender sender, String targetName) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }

        UUID targetUuid = raidStateManager.resolveKnownUuidByName(targetName);
        if (targetUuid == null) {
            player.sendMessage(messages.parseLiteral("<prefix><red>Unknown player <white>" + targetName + "</white>."));
            return Command.SINGLE_SUCCESS;
        }

        Location loc = player.getLocation();
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;

        ClaimManager.TrustActionStatus status = claimManager.untrustPlayer(
                player.getUniqueId(),
                loc.getWorld().getUID(),
                chunkX,
                chunkZ,
                targetUuid
        );

        switch (status) {
            case SUCCESS -> messages.send(
                    player,
                    "untrust-success",
                    "<prefix><yellow>Removed <white><target></white> from (<chunk_x>, <chunk_z>).",
                    Placeholder.unparsed("target", raidStateManager.resolvePlayerName(targetUuid)),
                    Placeholder.unparsed("chunk_x", String.valueOf(chunkX)),
                    Placeholder.unparsed("chunk_z", String.valueOf(chunkZ))
            );
            case NOT_CLAIMED -> messages.send(player, "unclaim-not-claimed", "<prefix><red>This chunk is not claimed.");
            case NO_PERMISSION -> messages.send(player, "trust-no-permission", "<prefix><red>You lack permission to manage trust in this chunk.");
            case NOT_TRUSTED -> messages.send(
                    player,
                    "untrust-not-trusted",
                    "<prefix><gray><white><target></white> is not trusted in this chunk.",
                    Placeholder.unparsed("target", raidStateManager.resolvePlayerName(targetUuid))
            );
            default -> {
            }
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