package com.nexusdev.siegepact.listeners;

import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.managers.ClaimManager;
import com.nexusdev.siegepact.managers.RaidStateManager;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.RaidAccessResult;
import com.nexusdev.siegepact.model.RaidMode;
import com.nexusdev.siegepact.utils.MessageService;
import io.papermc.paper.event.entity.EntityBreakByEntityEvent;
import io.papermc.paper.event.entity.EntityBreakEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Beehive;
import org.bukkit.block.data.type.Bell;
import org.bukkit.block.data.type.Cake;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.block.data.type.ChiseledBookshelf;
import org.bukkit.block.data.type.Comparator;
import org.bukkit.block.data.type.DaylightDetector;
import org.bukkit.block.data.type.Lectern;
import org.bukkit.block.data.type.Repeater;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Boat;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EvokerFangs;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Vehicle;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.entity.minecart.HopperMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityBreakDoorEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Zero-NMS, Folia-safe protection engine enforcing the Mutual Consent Matrix across all direct
 * actions, vehicles, projectiles, cross-border mechanics, PDC-attributed explosives, and Paper 26.3 events.
 */
public final class ProtectionListener implements Listener {

    private static final long PENDING_TNT_PRIME_TTL_MS = 3_000L;
    private static final long BLOCK_ATTRIBUTION_TTL_MS = 30_000L;
    private static final int PRUNE_EVERY_N_WRITES = 64;

    private final Plugin plugin;
    private final ClaimManager claimManager;
    private final RaidStateManager raidStateManager;
    private final MessageService messages;
    private final AtomicReference<PluginConfig> configRef;
    private final NamespacedKey instigatorKey;

    private final ConcurrentHashMap<BlockPosKey, AttributedSource> pendingTntPrimes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<BlockPosKey, AttributedSource> recentExplosiveBlocks = new ConcurrentHashMap<>();
    private final AtomicInteger writeCounter = new AtomicInteger(0);

    public ProtectionListener(
            Plugin plugin,
            ClaimManager claimManager,
            RaidStateManager raidStateManager,
            MessageService messages,
            PluginConfig config
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.claimManager = Objects.requireNonNull(claimManager, "claimManager cannot be null");
        this.raidStateManager = Objects.requireNonNull(raidStateManager, "raidStateManager cannot be null");
        this.messages = Objects.requireNonNull(messages, "messages cannot be null");
        this.configRef = new AtomicReference<>(Objects.requireNonNull(config, "config cannot be null"));
        this.instigatorKey = new NamespacedKey(plugin, "explosive_instigator");
    }

    public void updateConfig(PluginConfig newConfig) {
        this.configRef.set(Objects.requireNonNull(newConfig, "newConfig cannot be null"));
    }

    public void clearTransientCaches() {
        pendingTntPrimes.clear();
        recentExplosiveBlocks.clear();
    }

    // =========================================================================
    // 1. DIRECT PLAYER ACTIONS & MULTI-BLOCK PLACEMENTS
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        if (!checkPlayerClaimAction(player, block.getLocation(), "BLOCK_BREAK", true)) {
            event.setCancelled(true);
            return;
        }
        recentExplosiveBlocks.remove(BlockPosKey.of(block));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();

        // Validate every affected block for multi-block placements (e.g., beds straddling chunk borders)
        if (event instanceof BlockMultiPlaceEvent multiEvent) {
            for (BlockState state : multiEvent.getReplacedBlockStates()) {
                if (!checkPlayerClaimAction(player, state.getLocation(), "BLOCK_PLACE", true)) {
                    event.setCancelled(true);
                    return;
                }
            }
        } else {
            if (!checkPlayerClaimAction(player, event.getBlockPlaced().getLocation(), "BLOCK_PLACE", true)) {
                event.setCancelled(true);
                return;
            }
        }

        Block block = event.getBlockPlaced();
        if (block.getType() == Material.TNT || isDimensionExplosiveBlock(block)) {
            recordBlockAttribution(recentExplosiveBlocks, block, player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }

        Player player = event.getPlayer();
        Action action = event.getAction();

        if (action == Action.PHYSICAL) {
            Material type = clicked.getType();
            if (type == Material.FARMLAND
                    || type == Material.TURTLE_EGG
                    || type == Material.SNIFFER_EGG
                    || type == Material.BIG_DRIPLEAF
                    || Tag.PRESSURE_PLATES.isTagged(type)
                    || type == Material.TRIPWIRE) {
                if (!checkPlayerClaimAction(player, clicked.getLocation(), "INTERACT_PHYSICAL", false)) {
                    event.setCancelled(true);
                }
            }
            return;
        }

        if (action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        if (isDimensionExplosiveBlock(clicked)) {
            recordBlockAttribution(recentExplosiveBlocks, clicked, player.getUniqueId());
        }

        ItemStack item = event.getItem();
        boolean isBlockModificationItem = isModifyingItem(item);
        boolean isProtectedBlock = isProtectedInteractiveBlock(clicked);

        if (!isProtectedBlock && !isBlockModificationItem) {
            return;
        }

        boolean hostileIfRaiding = isContainerOrStorage(clicked)
                || clicked.getType() == Material.TNT
                || isDimensionExplosiveBlock(clicked)
                || isBlockModificationItem;

        if (!checkPlayerClaimAction(player, clicked.getLocation(), "INTERACT_BLOCK", hostileIfRaiding)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        handleEntityInteraction(event.getPlayer(), event.getRightClicked(), event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteractAtEntity(PlayerInteractAtEntityEvent event) {
        handleEntityInteraction(event.getPlayer(), event.getRightClicked(), event);
    }

    private void handleEntityInteraction(Player player, Entity target, org.bukkit.event.Cancellable event) {
        if (target instanceof Player) {
            return;
        }
        boolean protectedEntity = target instanceof ArmorStand
                || target instanceof ItemFrame
                || target instanceof Hanging
                || target instanceof InventoryHolder
                || target instanceof Tameable
                || target instanceof Vehicle
                || (target instanceof LivingEntity && !(target instanceof Enemy));

        if (!protectedEntity) {
            return;
        }

        boolean hostileIfRaiding = target instanceof ArmorStand
                || target instanceof ItemFrame
                || target instanceof InventoryHolder;

        if (!checkPlayerClaimAction(player, target.getLocation(), "INTERACT_ENTITY", hostileIfRaiding)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Block targetBlock = event.getBlockClicked().getRelative(event.getBlockFace());
        if (!checkPlayerClaimAction(event.getPlayer(), targetBlock.getLocation(), "BUCKET_EMPTY", true)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!checkPlayerClaimAction(event.getPlayer(), event.getBlockClicked().getLocation(), "BUCKET_FILL", true)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        Player player = event.getPlayer();
        if (player == null) {
            return;
        }

        Entity placed = event.getEntity();
        if (!checkPlayerClaimAction(player, placed.getLocation(), "ENTITY_PLACE", true)) {
            event.setCancelled(true);
            return;
        }

        // Tag End Crystals, TNT Minecarts, and Hopper Minecarts for cross-region / siphon attribution
        if (placed instanceof EnderCrystal || placed instanceof ExplosiveMinecart || placed instanceof HopperMinecart) {
            tagEntityInstigator(placed, player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreakByEntity(HangingBreakByEntityEvent event) {
        Claim claim = claimManager.getClaim(event.getEntity().getLocation());
        if (claim == null) {
            return;
        }

        UUID actorUuid = resolveInstigatorUuid(event.getRemover());
        if (raidStateManager.hasAdminBypassCached(actorUuid)) {
            return;
        }

        RaidAccessResult result = raidStateManager.evaluateRaidAccess(actorUuid, claim);
        if (!result.isAllowed()) {
            event.setCancelled(true);
            notifyIfPlayerOnline(actorUuid, claim, result);
            return;
        }
        if (result.triggersSiegeLock()) {
            raidStateManager.triggerSiegeLock(actorUuid, claim, "HANGING_BREAK");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent event) {
        if (event instanceof HangingBreakByEntityEvent) {
            return;
        }
        if (event.getCause() != HangingBreakEvent.RemoveCause.EXPLOSION) {
            return;
        }
        Claim claim = claimManager.getClaim(event.getEntity().getLocation());
        if (claim == null) {
            return;
        }
        if (!raidStateManager.evaluateRaidAccess(null, claim).isAllowed()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent event) {
        handleVehicleAttack(event.getVehicle(), event.getAttacker(), "VEHICLE_DAMAGE", event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        handleVehicleAttack(event.getVehicle(), event.getAttacker(), "VEHICLE_DESTROY", event);
    }

    private void handleVehicleAttack(Vehicle vehicle, Entity attacker, String actionName, org.bukkit.event.Cancellable event) {
        Claim claim = claimManager.getClaim(vehicle.getLocation());
        if (claim == null) {
            return;
        }
        UUID actorUuid = resolveInstigatorUuid(attacker);
        if (raidStateManager.hasAdminBypassCached(actorUuid)) {
            return;
        }

        RaidAccessResult result = raidStateManager.evaluateRaidAccess(actorUuid, claim);
        if (!result.isAllowed()) {
            event.setCancelled(true);
            notifyIfPlayerOnline(actorUuid, claim, result);
            return;
        }
        if (result.triggersSiegeLock()) {
            raidStateManager.triggerSiegeLock(actorUuid, claim, actionName + ":" + vehicle.getType().name());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        Claim claim = claimManager.getClaim(victim.getLocation());
        if (claim == null) {
            return;
        }

        UUID attackerUuid = resolveInstigatorUuid(event.getDamager());

        if (victim instanceof Player victimPlayer) {
            if (attackerUuid == null || attackerUuid.equals(victimPlayer.getUniqueId())) {
                return;
            }
            if (raidStateManager.hasAdminBypassCached(attackerUuid)) {
                return;
            }
            if (raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL
                    && !configRef.get().isAllowPvpInPeacefulClaims()) {
                event.setCancelled(true);
                notifyIfPlayerOnline(attackerUuid, claim, RaidAccessResult.DENIED_PEACEFUL_CLAIM);
            }
            return;
        }

        if (victim instanceof Enemy) {
            return;
        }

        if (victim instanceof EnderCrystal && attackerUuid != null) {
            tagEntityInstigator(victim, attackerUuid);
        }

        if (raidStateManager.hasAdminBypassCached(attackerUuid)) {
            return;
        }

        RaidAccessResult result = raidStateManager.evaluateRaidAccess(attackerUuid, claim);
        if (!result.isAllowed()) {
            event.setCancelled(true);
            notifyIfPlayerOnline(attackerUuid, claim, result);
            return;
        }

        if (result.triggersSiegeLock()) {
            raidStateManager.triggerSiegeLock(attackerUuid, claim, "ENTITY_DAMAGE:" + victim.getType().name());
        }
    }

    /**
     * Shields villagers, pets, armor stands, and Peaceful players from Bed/Respawn-Anchor block explosions.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByBlock(EntityDamageByBlockEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) {
            return;
        }
        Entity victim = event.getEntity();
        if (victim instanceof Enemy) {
            return;
        }
        Claim claim = claimManager.getClaim(victim.getLocation());
        if (claim == null) {
            return;
        }

        if (victim instanceof Player) {
            if (raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL
                    && !configRef.get().isAllowPvpInPeacefulClaims()) {
                event.setCancelled(true);
            }
            return;
        }

        Block damagerBlock = event.getDamager();
        UUID instigatorUuid = damagerBlock != null ? lookupRecentBlockAttribution(damagerBlock) : null;
        if (raidStateManager.hasAdminBypassCached(instigatorUuid)) {
            return;
        }

        RaidAccessResult result = raidStateManager.evaluateRaidAccess(instigatorUuid, claim);
        if (!result.isAllowed()) {
            event.setCancelled(true);
            return;
        }
        if (result.triggersSiegeLock()) {
            raidStateManager.triggerSiegeLock(instigatorUuid, claim, "BLOCK_EXPLOSION_DAMAGE:" + victim.getType().name());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerFish(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_ENTITY) {
            return;
        }
        Entity caught = event.getCaught();
        if (caught == null || caught instanceof Enemy || caught instanceof Player) {
            return;
        }
        if (!checkPlayerClaimAction(event.getPlayer(), caught.getLocation(), "FISH_ENTITY", false)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        UUID throwerUuid = resolveInstigatorUuid(event.getPotion());
        if (raidStateManager.hasAdminBypassCached(throwerUuid)) {
            return;
        }

        for (LivingEntity affected : event.getAffectedEntities()) {
            if (affected instanceof Enemy) {
                continue;
            }
            Claim claim = claimManager.getClaim(affected.getLocation());
            if (claim == null) {
                continue;
            }
            if (affected instanceof Player victimPlayer) {
                if (throwerUuid != null && !throwerUuid.equals(victimPlayer.getUniqueId())
                        && raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL
                        && !configRef.get().isAllowPvpInPeacefulClaims()) {
                    event.setIntensity(affected, 0.0);
                }
                continue;
            }
            RaidAccessResult result = raidStateManager.evaluateRaidAccess(throwerUuid, claim);
            if (!result.isAllowed()) {
                event.setIntensity(affected, 0.0);
            } else if (result.triggersSiegeLock()) {
                raidStateManager.triggerSiegeLock(throwerUuid, claim, "POTION_SPLASH:" + affected.getType().name());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        Block hitBlock = event.getHitBlock();
        if (hitBlock == null) {
            return;
        }
        Claim claim = claimManager.getClaim(hitBlock.getLocation());
        if (claim == null) {
            return;
        }

        Material type = hitBlock.getType();
        boolean projectileSensitive = Tag.BUTTONS.isTagged(type)
                || type == Material.TARGET
                || type == Material.BELL
                || type == Material.TNT
                || type == Material.DECORATED_POT
                || type == Material.CHORUS_FLOWER
                || type == Material.POINTED_DRIPSTONE
                || Tag.CANDLES.isTagged(type)
                || Tag.CAMPFIRES.isTagged(type);

        if (!projectileSensitive) {
            return;
        }

        UUID shooterUuid = resolveInstigatorUuid(event.getEntity());
        if (raidStateManager.hasAdminBypassCached(shooterUuid)) {
            return;
        }

        RaidAccessResult result = raidStateManager.evaluateRaidAccess(shooterUuid, claim);
        if (!result.isAllowed()) {
            event.setCancelled(true);
            notifyIfPlayerOnline(shooterUuid, claim, result);
        } else if (result.triggersSiegeLock() && (type == Material.TNT || type == Material.DECORATED_POT)) {
            raidStateManager.triggerSiegeLock(shooterUuid, claim, "PROJECTILE_HIT:" + type.name());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityInteract(EntityInteractEvent event) {
        Entity entity = event.getEntity();
        if (entity instanceof Player) {
            return;
        }
        Block block = event.getBlock();
        Claim claim = claimManager.getClaim(block.getLocation());
        if (claim == null) {
            return;
        }

        UUID instigatorUuid = resolveInstigatorUuid(entity);
        if (instigatorUuid != null) {
            if (raidStateManager.hasAdminBypassCached(instigatorUuid)) {
                return;
            }
            if (!raidStateManager.evaluateRaidAccess(instigatorUuid, claim).isAllowed()) {
                event.setCancelled(true);
            }
            return;
        }

        if (configRef.get().isPreventMobGriefInPeaceful()
                && raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            Material type = block.getType();
            if (type == Material.FARMLAND || type == Material.TURTLE_EGG || Tag.PRESSURE_PLATES.isTagged(type)) {
                event.setCancelled(true);
            }
        }
    }

    // =========================================================================
    // 2. PAPER 26.3 ENTITY BREAK EVENTS
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBreakByEntity(EntityBreakByEntityEvent event) {
        Claim claim = claimManager.getClaim(event.getEntity().getLocation());
        if (claim == null) {
            return;
        }

        UUID actorUuid = resolveInstigatorUuid(event.getRemover());
        if (actorUuid == null) {
            DamageSource damageSource = event.getDamageSource();
            if (damageSource != null) {
                actorUuid = resolveInstigatorUuid(damageSource.getCausingEntity());
                if (actorUuid == null) {
                    actorUuid = resolveInstigatorUuid(damageSource.getDirectEntity());
                }
            }
        }

        if (raidStateManager.hasAdminBypassCached(actorUuid)) {
            return;
        }

        RaidAccessResult result = raidStateManager.evaluateRaidAccess(actorUuid, claim);
        if (!result.isAllowed()) {
            event.setCancelled(true);
            notifyIfPlayerOnline(actorUuid, claim, result);
            return;
        }

        if (result.triggersSiegeLock()) {
            raidStateManager.triggerSiegeLock(actorUuid, claim, "ENTITY_BREAK:" + event.getEntity().getType().name());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBreak(EntityBreakEvent event) {
        if (event instanceof EntityBreakByEntityEvent) {
            return;
        }
        if (event.getCause() != EntityBreakEvent.RemoveCause.EXPLOSION) {
            return;
        }

        Claim claim = claimManager.getClaim(event.getEntity().getLocation());
        if (claim == null) {
            return;
        }

        if (!raidStateManager.evaluateRaidAccess(null, claim).isAllowed()) {
            event.setCancelled(true);
        }
    }

    // =========================================================================
    // 3. CROSS-BORDER GRIEF BYPASS GUARDS (Pistons, Fluids, Dispensers, Hoppers, Trees, Portals)
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (isCrossBorderPistonBlocked(event.getBlock(), event.getBlocks(), event.getDirection(), false)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (isCrossBorderPistonBlocked(event.getBlock(), event.getBlocks(), event.getDirection(), true)) {
            event.setCancelled(true);
        }
    }

    private boolean isCrossBorderPistonBlocked(
            Block pistonBlock,
            List<Block> movedBlocks,
            BlockFace moveDirection,
            boolean retracting
    ) {
        Claim sourceClaim = claimManager.getClaim(pistonBlock.getLocation());

        // On retract, moveDirection is the pull direction; piston head sits on the opposite face
        BlockFace headFace = retracting ? moveDirection.getOppositeFace() : moveDirection;
        Block headPos = pistonBlock.getRelative(headFace);
        if (!isCrossBorderMechanicalAllowed(sourceClaim, claimManager.getClaim(headPos.getLocation()))) {
            return true;
        }

        for (Block moved : movedBlocks) {
            Claim fromClaim = claimManager.getClaim(moved.getLocation());
            Claim toClaim = claimManager.getClaim(moved.getRelative(moveDirection).getLocation());
            if (!isCrossBorderMechanicalAllowed(sourceClaim, fromClaim)
                    || !isCrossBorderMechanicalAllowed(sourceClaim, toClaim)) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        Block from = event.getBlock();
        Block to = event.getToBlock();
        if ((from.getX() >> 4) == (to.getX() >> 4) && (from.getZ() >> 4) == (to.getZ() >> 4)) {
            return;
        }

        Claim toClaim = claimManager.getClaim(to.getLocation());
        if (toClaim == null) {
            return;
        }
        Claim fromClaim = claimManager.getClaim(from.getLocation());
        if (!isCrossBorderMechanicalAllowed(fromClaim, toClaim)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockDispense(BlockDispenseEvent event) {
        Block dispenser = event.getBlock();
        if (!(dispenser.getBlockData() instanceof Directional directional)) {
            return;
        }

        Material itemType = event.getItem().getType();
        if (!isHazardousDispenseItem(itemType)) {
            return;
        }

        Block target = dispenser.getRelative(directional.getFacing());
        Claim sourceClaim = claimManager.getClaim(dispenser.getLocation());
        Claim targetClaim = claimManager.getClaim(target.getLocation());

        if (!isCrossBorderMechanicalAllowed(sourceClaim, targetClaim)) {
            event.setCancelled(true);
            return;
        }

        if (itemType == Material.TNT && sourceClaim == null) {
            Block twoAhead = target.getRelative(directional.getFacing());
            Claim aheadClaim = claimManager.getClaim(twoAhead.getLocation());
            if (aheadClaim != null && raidStateManager.getMode(aheadClaim.getOwnerUuid()) == RaidMode.PEACEFUL) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryMoveItem(InventoryMoveItemEvent event) {
        Inventory source = event.getSource();
        Inventory initiator = event.getInitiator();
        Inventory destination = event.getDestination();

        // Check if initiator or destination is a HopperMinecart (blocks drive-by border siphoning)
        HopperMinecart cart = null;
        if (initiator.getHolder(false) instanceof HopperMinecart c) {
            cart = c;
        } else if (destination.getHolder(false) instanceof HopperMinecart c) {
            cart = c;
        }

        Location actorLoc = initiator.getLocation() != null ? initiator.getLocation() : destination.getLocation();
        if (actorLoc == null) {
            return;
        }
        Claim actorClaim = claimManager.getClaim(actorLoc);

        InventoryHolder sourceHolder = source.getHolder(false);
        if (sourceHolder instanceof DoubleChest doubleChest) {
            if (isHopperDrainBlocked(actorClaim, cart, extractHolderLocation(doubleChest.getLeftSide()))
                    || isHopperDrainBlocked(actorClaim, cart, extractHolderLocation(doubleChest.getRightSide()))) {
                event.setCancelled(true);
            }
            return;
        }

        if (isHopperDrainBlocked(actorClaim, cart, source.getLocation())) {
            event.setCancelled(true);
        }
    }

    private boolean isHopperDrainBlocked(Claim actorClaim, HopperMinecart cart, Location sourceContainerLoc) {
        if (sourceContainerLoc == null) {
            return false;
        }
        Claim sourceClaim = claimManager.getClaim(sourceContainerLoc);
        if (sourceClaim == null) {
            return false;
        }

        // If a HopperMinecart is pulling from a claimed container, verify the cart's placer is trusted or validly raiding
        if (cart != null) {
            UUID cartPlacer = resolveInstigatorUuid(cart);
            if (cartPlacer != null) {
                if (raidStateManager.hasAdminBypassCached(cartPlacer)) {
                    return false;
                }
                RaidAccessResult result = raidStateManager.evaluateRaidAccess(cartPlacer, sourceClaim);
                if (!result.isAllowed()) {
                    return true;
                }
                if (result.triggersSiegeLock()) {
                    raidStateManager.triggerSiegeLock(cartPlacer, sourceClaim, "HOPPER_MINECART_SIPHON");
                }
                return false;
            }
            // Unattributed hopper minecart: block on Peaceful claims and on Raider claims not actively under siege
            if (raidStateManager.getMode(sourceClaim.getOwnerUuid()) == RaidMode.PEACEFUL) {
                return true;
            }
            return raidStateManager.isOfflineProtected(sourceClaim.getOwnerUuid())
                    || !raidStateManager.isUnderSiege(sourceClaim.getOwnerUuid());
        }

        if (isCrossBorderMechanicalAllowed(actorClaim, sourceClaim)) {
            return false;
        }
        if (raidStateManager.getMode(sourceClaim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            return true;
        }
        return raidStateManager.isOfflineProtected(sourceClaim.getOwnerUuid())
                || !raidStateManager.isUnderSiege(sourceClaim.getOwnerUuid());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        Claim originClaim = claimManager.getClaim(event.getLocation());
        Player grower = event.getPlayer();
        UUID growerUuid = grower != null ? grower.getUniqueId() : null;
        if (grower != null && grower.hasPermission("siegepact.admin")) {
            return;
        }

        Iterator<BlockState> it = event.getBlocks().iterator();
        while (it.hasNext()) {
            Claim targetClaim = claimManager.getClaim(it.next().getLocation());
            if (targetClaim == null) {
                continue;
            }
            if (growerUuid != null) {
                if (!raidStateManager.evaluateRaidAccess(growerUuid, targetClaim).isAllowed()) {
                    it.remove();
                }
            } else if (!isCrossBorderMechanicalAllowed(originClaim, targetClaim)) {
                it.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortalCreate(PortalCreateEvent event) {
        UUID creatorUuid = resolveInstigatorUuid(event.getEntity());
        if (raidStateManager.hasAdminBypassCached(creatorUuid)) {
            return;
        }

        for (BlockState state : event.getBlocks()) {
            Claim claim = claimManager.getClaim(state.getLocation());
            if (claim == null) {
                continue;
            }
            if (creatorUuid != null) {
                if (!raidStateManager.evaluateRaidAccess(creatorUuid, claim).isAllowed()) {
                    event.setCancelled(true);
                    notifyIfPlayerOnline(creatorUuid, claim, raidStateManager.evaluateRaidAccess(creatorUuid, claim));
                    return;
                }
            } else if (raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBlockForm(EntityBlockFormEvent event) {
        Claim claim = claimManager.getClaim(event.getBlock().getLocation());
        if (claim == null) {
            return;
        }
        UUID actorUuid = resolveInstigatorUuid(event.getEntity());
        if (actorUuid != null) {
            if (raidStateManager.hasAdminBypassCached(actorUuid)) {
                return;
            }
            if (!raidStateManager.evaluateRaidAccess(actorUuid, claim).isAllowed()) {
                event.setCancelled(true);
            }
            return;
        }
        if (configRef.get().isPreventMobGriefInPeaceful()
                && raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            event.setCancelled(true);
        }
    }

    private Location extractHolderLocation(InventoryHolder holder) {
        if (holder instanceof BlockState state) {
            return state.getLocation();
        }
        if (holder != null && holder.getInventory() != null) {
            return holder.getInventory().getLocation();
        }
        return null;
    }

    private boolean isCrossBorderMechanicalAllowed(Claim sourceClaim, Claim targetClaim) {
        if (targetClaim == null) {
            return true;
        }
        if (sourceClaim == null) {
            return false;
        }
        UUID sourceOwner = sourceClaim.getOwnerUuid();
        return targetClaim.isOwner(sourceOwner) || targetClaim.isTrusted(sourceOwner);
    }

    // =========================================================================
    // 4. PDC-ATTRIBUTED TNT, CANNONS & EXPLOSION FILTERING
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTntPrime(TNTPrimeEvent event) {
        Block tntBlock = event.getBlock();
        UUID instigatorUuid = resolveTntPrimeInstigator(event);

        Claim tntClaim = claimManager.getClaim(tntBlock.getLocation());
        if (tntClaim != null && !raidStateManager.hasAdminBypassCached(instigatorUuid)) {
            RaidAccessResult result = raidStateManager.evaluateRaidAccess(instigatorUuid, tntClaim);
            if (!result.isAllowed()) {
                event.setCancelled(true);
                notifyIfPlayerOnline(instigatorUuid, tntClaim, result);
                return;
            }
            if (result.triggersSiegeLock()) {
                raidStateManager.triggerSiegeLock(instigatorUuid, tntClaim, "TNT_PRIME");
            }
        }

        if (instigatorUuid != null) {
            recordBlockAttribution(pendingTntPrimes, tntBlock, instigatorUuid);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof TNTPrimed primed)) {
            return;
        }

        Location loc = primed.getLocation();
        BlockPosKey key = new BlockPosKey(
                loc.getWorld().getUID(),
                loc.getBlockX(),
                loc.getBlockY(),
                loc.getBlockZ()
        );
        AttributedSource staged = pendingTntPrimes.remove(key);
        long now = System.currentTimeMillis();

        UUID instigatorUuid = null;
        if (staged != null && (now - staged.timestampMs()) <= PENDING_TNT_PRIME_TTL_MS) {
            instigatorUuid = staged.actorUuid();
        } else if (primed.getSource() != null) {
            instigatorUuid = resolveInstigatorUuid(primed.getSource());
        }

        if (instigatorUuid != null) {
            tagEntityInstigator(primed, instigatorUuid);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        Entity sourceEntity = event.getEntity();
        UUID instigatorUuid = resolveInstigatorUuid(sourceEntity);
        filterExplosionBlocks(event.blockList(), instigatorUuid, "EXPLOSION:" + sourceEntity.getType().name());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        Block block = event.getBlock();
        UUID instigatorUuid = consumeRecentBlockAttribution(block);
        filterExplosionBlocks(event.blockList(), instigatorUuid, "BLOCK_EXPLOSION:" + block.getType().name());
    }

    private void filterExplosionBlocks(List<Block> blocks, UUID instigatorUuid, String actionName) {
        if (blocks.isEmpty()) {
            return;
        }

        boolean adminBypass = raidStateManager.hasAdminBypassCached(instigatorUuid);
        ConcurrentHashMap<UUID, Claim> triggeredDefenders = new ConcurrentHashMap<>();

        Iterator<Block> iterator = blocks.iterator();
        while (iterator.hasNext()) {
            Block block = iterator.next();
            Claim claim = claimManager.getClaim(block.getLocation());
            if (claim == null || adminBypass) {
                continue;
            }

            RaidAccessResult result = raidStateManager.evaluateRaidAccess(instigatorUuid, claim);
            if (!result.isAllowed()) {
                iterator.remove();
                continue;
            }

            if (result.triggersSiegeLock()) {
                triggeredDefenders.putIfAbsent(claim.getOwnerUuid(), claim);
            }
        }

        for (Claim damagedClaim : triggeredDefenders.values()) {
            raidStateManager.triggerSiegeLock(instigatorUuid, damagedClaim, actionName);
        }
    }

    /**
     * Strictly attributes TNT to priming entity or recent placer. Never falls back to claim owner
     * (prevents attackers from spoofing claim-owner trust via redstone/buttons inside a target claim).
     */
    private UUID resolveTntPrimeInstigator(TNTPrimeEvent event) {
        Entity primingEntity = event.getPrimingEntity();
        if (primingEntity != null) {
            UUID resolved = resolveInstigatorUuid(primingEntity);
            if (resolved != null) {
                return resolved;
            }
        }
        return lookupRecentBlockAttribution(event.getBlock());
    }

    // =========================================================================
    // 5. FIRE & MOB GRIEF PROTECTION (PEACEFUL CLAIMS)
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockSpread(BlockSpreadEvent event) {
        if (!configRef.get().isPreventFireSpreadInPeaceful()) {
            return;
        }
        if (event.getSource().getType() != Material.FIRE && event.getNewState().getType() != Material.FIRE) {
            return;
        }
        Claim targetClaim = claimManager.getClaim(event.getBlock().getLocation());
        if (targetClaim != null && raidStateManager.getMode(targetClaim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        if (!configRef.get().isPreventFireSpreadInPeaceful()) {
            return;
        }
        Claim targetClaim = claimManager.getClaim(event.getBlock().getLocation());
        if (targetClaim != null && raidStateManager.getMode(targetClaim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockIgnite(BlockIgniteEvent event) {
        Claim targetClaim = claimManager.getClaim(event.getBlock().getLocation());
        if (targetClaim == null) {
            return;
        }

        Player player = event.getPlayer();
        if (player != null) {
            if (!checkPlayerClaimAction(player, event.getBlock().getLocation(), "BLOCK_IGNITE", true)) {
                event.setCancelled(true);
            }
            return;
        }

        UUID igniterUuid = resolveInstigatorUuid(event.getIgnitingEntity());
        if (igniterUuid != null) {
            if (raidStateManager.hasAdminBypassCached(igniterUuid)) {
                return;
            }
            RaidAccessResult result = raidStateManager.evaluateRaidAccess(igniterUuid, targetClaim);
            if (!result.isAllowed()) {
                event.setCancelled(true);
                return;
            }
            if (result.triggersSiegeLock()) {
                raidStateManager.triggerSiegeLock(igniterUuid, targetClaim, "BLOCK_IGNITE");
            }
            return;
        }

        if (configRef.get().isPreventFireSpreadInPeaceful()
                && raidStateManager.getMode(targetClaim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        Entity entity = event.getEntity();
        Claim claim = claimManager.getClaim(event.getBlock().getLocation());
        if (claim == null) {
            return;
        }

        UUID actorUuid = resolveInstigatorUuid(entity);
        if (actorUuid != null) {
            if (raidStateManager.hasAdminBypassCached(actorUuid)) {
                return;
            }
            RaidAccessResult result = raidStateManager.evaluateRaidAccess(actorUuid, claim);
            if (!result.isAllowed()) {
                event.setCancelled(true);
                notifyIfPlayerOnline(actorUuid, claim, result);
                return;
            }
            if (result.triggersSiegeLock()) {
                raidStateManager.triggerSiegeLock(actorUuid, claim, "ENTITY_CHANGE_BLOCK");
            }
            return;
        }

        if (configRef.get().isPreventMobGriefInPeaceful()
                && raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBreakDoor(EntityBreakDoorEvent event) {
        if (!configRef.get().isPreventMobGriefInPeaceful()) {
            return;
        }
        Claim claim = claimManager.getClaim(event.getBlock().getLocation());
        if (claim != null && raidStateManager.getMode(claim.getOwnerUuid()) == RaidMode.PEACEFUL) {
            event.setCancelled(true);
        }
    }

    // =========================================================================
    // 6. CORE EVALUATION, ATTRIBUTION & CLASSIFICATION HELPERS
    // =========================================================================

    private boolean checkPlayerClaimAction(Player player, Location location, String actionName, boolean triggerSiegeOnMutualRaid) {
        Claim claim = claimManager.getClaim(location);
        if (claim == null) {
            return true;
        }
        if (player.hasPermission("siegepact.admin")) {
            return true;
        }

        RaidAccessResult result = raidStateManager.evaluateRaidAccess(player.getUniqueId(), claim);
        if (!result.isAllowed()) {
            sendDenialMessage(player, claim, result);
            return false;
        }

        if (triggerSiegeOnMutualRaid && result.triggersSiegeLock()) {
            raidStateManager.triggerSiegeLock(player.getUniqueId(), claim, actionName);
        }
        return true;
    }

    /**
     * Folia-safe denial feedback: always dispatches onto the target player's own EntityScheduler
     * so cross-region events (arrows, cannons, potions) never touch a player off-region.
     */
    private void notifyIfPlayerOnline(UUID actorUuid, Claim claim, RaidAccessResult result) {
        if (actorUuid == null) {
            return;
        }
        Player online = Bukkit.getPlayer(actorUuid);
        if (online != null) {
            online.getScheduler().run(plugin, task -> sendDenialMessage(online, claim, result), null);
        }
    }

    private void sendDenialMessage(Player player, Claim claim, RaidAccessResult result) {
        String ownerName = raidStateManager.resolvePlayerName(claim.getOwnerUuid());
        switch (result) {
            case DENIED_PEACEFUL_CLAIM -> messages.sendDenialThrottled(
                    player,
                    "deny-peaceful-claim",
                    "<prefix><aqua>Protected Territory:</aqua> This claim belongs to Peaceful player <white><owner></white>.",
                    Placeholder.unparsed("owner", ownerName)
            );
            case DENIED_PEACEFUL_ACTOR -> messages.sendDenialThrottled(
                    player,
                    "deny-peaceful-actor",
                    "<prefix><red>Mutual Consent Required:</red> Peaceful players cannot raid Raider territory. Use <white>/raid enable</white>.",
                    Placeholder.unparsed("owner", ownerName)
            );
            case DENIED_OFFLINE_PROTECTED -> messages.sendDenialThrottled(
                    player,
                    "deny-offline-protected",
                    "<prefix><yellow>Offline Protection Active:</yellow> <white><owner></white>'s territory is currently shielded.",
                    Placeholder.unparsed("owner", ownerName)
            );
            default -> {
            }
        }
    }

    private void tagEntityInstigator(Entity entity, UUID instigatorUuid) {
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        pdc.set(instigatorKey, PersistentDataType.STRING, instigatorUuid.toString());
    }

    private UUID resolveInstigatorUuid(Entity entity) {
        if (entity == null) {
            return null;
        }
        if (entity instanceof Player player) {
            return player.getUniqueId();
        }

        String tagged = entity.getPersistentDataContainer().get(instigatorKey, PersistentDataType.STRING);
        if (tagged != null) {
            try {
                return UUID.fromString(tagged);
            } catch (IllegalArgumentException ignored) {
            }
        }

        if (entity instanceof TNTPrimed primed) {
            return resolveInstigatorUuid(primed.getSource());
        }
        if (entity instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Entity shooterEntity) {
                return resolveInstigatorUuid(shooterEntity);
            }
            return null;
        }
        if (entity instanceof AreaEffectCloud cloud) {
            ProjectileSource source = cloud.getSource();
            if (source instanceof Entity sourceEntity) {
                return resolveInstigatorUuid(sourceEntity);
            }
            return null;
        }
        if (entity instanceof EvokerFangs fangs) {
            return resolveInstigatorUuid(fangs.getOwner());
        }
        if (entity instanceof Tameable tameable) {
            return tameable.getOwnerUniqueId();
        }
        if (entity instanceof Boat boat && !boat.getPassengers().isEmpty()) {
            return resolveInstigatorUuid(boat.getPassengers().getFirst());
        }
        return null;
    }

    private void recordBlockAttribution(ConcurrentHashMap<BlockPosKey, AttributedSource> map, Block block, UUID actorUuid) {
        long now = System.currentTimeMillis();
        map.put(BlockPosKey.of(block), new AttributedSource(actorUuid, now));

        if (writeCounter.incrementAndGet() % PRUNE_EVERY_N_WRITES == 0) {
            long pendingCutoff = now - PENDING_TNT_PRIME_TTL_MS;
            pendingTntPrimes.entrySet().removeIf(e -> e.getValue().timestampMs() < pendingCutoff);
            long blockCutoff = now - BLOCK_ATTRIBUTION_TTL_MS;
            recentExplosiveBlocks.entrySet().removeIf(e -> e.getValue().timestampMs() < blockCutoff);
        }
    }

    private UUID lookupRecentBlockAttribution(Block block) {
        AttributedSource source = recentExplosiveBlocks.get(BlockPosKey.of(block));
        if (source == null) {
            return null;
        }
        if ((System.currentTimeMillis() - source.timestampMs()) > BLOCK_ATTRIBUTION_TTL_MS) {
            recentExplosiveBlocks.remove(BlockPosKey.of(block), source);
            return null;
        }
        return source.actorUuid();
    }

    private UUID consumeRecentBlockAttribution(Block block) {
        AttributedSource source = recentExplosiveBlocks.remove(BlockPosKey.of(block));
        if (source == null) {
            return null;
        }
        if ((System.currentTimeMillis() - source.timestampMs()) > BLOCK_ATTRIBUTION_TTL_MS) {
            return null;
        }
        return source.actorUuid();
    }

    private boolean isContainerOrStorage(Block block) {
        BlockState state = block.getState(false);
        if (state instanceof Container) {
            return true;
        }
        Material mat = block.getType();
        return mat == Material.DECORATED_POT
                || mat == Material.CHISELED_BOOKSHELF
                || mat == Material.LECTERN
                || mat == Material.JUKEBOX
                || mat == Material.BEACON
                || mat == Material.VAULT;
    }

    private boolean isProtectedInteractiveBlock(Block block) {
        if (isContainerOrStorage(block)) {
            return true;
        }
        BlockData data = block.getBlockData();
        if (data instanceof Openable
                || data instanceof Powerable
                || data instanceof AnaloguePowerable
                || data instanceof Repeater
                || data instanceof Comparator
                || data instanceof DaylightDetector
                || data instanceof Lectern
                || data instanceof ChiseledBookshelf
                || data instanceof RespawnAnchor
                || data instanceof Bed
                || data instanceof Bell
                || data instanceof Cake
                || data instanceof Campfire
                || data instanceof Beehive
                || data instanceof Lightable) {
            return true;
        }

        Material mat = block.getType();
        if (Tag.ALL_SIGNS.isTagged(mat)
                || Tag.ANVIL.isTagged(mat)
                || Tag.CAULDRONS.isTagged(mat)
                || Tag.FLOWER_POTS.isTagged(mat)
                || Tag.CANDLES.isTagged(mat)) {
            return true;
        }

        String name = mat.name();
        return mat == Material.NOTE_BLOCK
                || mat == Material.DRAGON_EGG
                || mat == Material.COMPOSTER
                || mat == Material.LODESTONE
                || mat == Material.TNT
                || mat == Material.SWEET_BERRY_BUSH
                || mat == Material.CAVE_VINES
                || mat == Material.CAVE_VINES_PLANT
                || name.contains("COPPER_BULB");
    }

    private boolean isModifyingItem(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        Material mat = item.getType();
        if (mat == Material.FLINT_AND_STEEL
                || mat == Material.FIRE_CHARGE
                || mat == Material.BONE_MEAL
                || mat == Material.HONEYCOMB
                || mat == Material.GLOW_INK_SAC
                || mat == Material.INK_SAC
                || mat == Material.SHEARS
                || mat == Material.WATER_BUCKET
                || mat == Material.LAVA_BUCKET
                || mat == Material.POWDER_SNOW_BUCKET
                || mat == Material.END_CRYSTAL
                || mat == Material.ARMOR_STAND
                || mat == Material.ITEM_FRAME
                || mat == Material.GLOW_ITEM_FRAME
                || mat == Material.PAINTING) {
            return true;
        }
        String name = mat.name();
        return name.endsWith("_AXE")
                || name.endsWith("_SHOVEL")
                || name.endsWith("_HOE")
                || name.endsWith("_DYE")
                || name.endsWith("_SPAWN_EGG");
    }

    private boolean isHazardousDispenseItem(Material mat) {
        if (mat == Material.TNT
                || mat == Material.LAVA_BUCKET
                || mat == Material.WATER_BUCKET
                || mat == Material.POWDER_SNOW_BUCKET
                || mat == Material.FIRE_CHARGE
                || mat == Material.FLINT_AND_STEEL
                || mat == Material.WIND_CHARGE
                || mat == Material.SPLASH_POTION
                || mat == Material.LINGERING_POTION) {
            return true;
        }
        String name = mat.name().toUpperCase(Locale.ROOT);
        return name.endsWith("_BUCKET") || name.endsWith("_SPAWN_EGG") || name.endsWith("_BOAT") || name.endsWith("_MINECART");
    }

    private boolean isDimensionExplosiveBlock(Block block) {
        World.Environment env = block.getWorld().getEnvironment();
        BlockData data = block.getBlockData();
        if (data instanceof Bed) {
            return env != World.Environment.NORMAL;
        }
        if (data instanceof RespawnAnchor) {
            return env != World.Environment.NETHER;
        }
        return false;
    }

    private record BlockPosKey(UUID worldUuid, int x, int y, int z) {
        static BlockPosKey of(Block block) {
            return new BlockPosKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    private record AttributedSource(UUID actorUuid, long timestampMs) {
    }
}