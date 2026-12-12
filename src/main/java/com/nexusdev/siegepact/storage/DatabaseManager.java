package com.nexusdev.siegepact.storage;

import com.nexusdev.siegepact.config.PluginConfig;
import com.nexusdev.siegepact.model.Claim;
import com.nexusdev.siegepact.model.RaidMode;
import com.nexusdev.siegepact.model.RaidProfile;
import com.nexusdev.siegepact.model.SiegeEventRecord;
import com.nexusdev.siegepact.model.TrustRole;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * SQLite (WAL + FK enforced via SQLiteConfig) persistence layer backed by HikariCP.
 * Guarantees strict causal FIFO ordering across Folia regions via a single draining AsyncScheduler worker.
 */
public final class DatabaseManager {

    private final Plugin plugin;
    private final Logger logger;
    private final PluginConfig config;

    private final ConcurrentLinkedQueue<WriteOperation> writeQueue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean draining = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    private HikariDataSource dataSource;

    public DatabaseManager(Plugin plugin, PluginConfig config) {
        this.plugin = Objects.requireNonNull(plugin, "plugin cannot be null");
        this.logger = plugin.getLogger();
        this.config = Objects.requireNonNull(config, "config cannot be null");
    }

    public void initialize() throws SQLException {
        File dataFolder = plugin.getDataFolder();
        if (!dataFolder.exists() && !dataFolder.mkdirs()) {
            throw new SQLException("Failed to create plugin data directory: " + dataFolder.getAbsolutePath());
        }

        File dbFile = new File(dataFolder, config.getDatabaseFile());

        SQLiteConfig sqliteConfig = new SQLiteConfig();
        sqliteConfig.setJournalMode(SQLiteConfig.JournalMode.WAL);
        sqliteConfig.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        sqliteConfig.enforceForeignKeys(true);
        sqliteConfig.setBusyTimeout(config.getBusyTimeoutMs());

        SQLiteDataSource sqliteDataSource = new SQLiteDataSource(sqliteConfig);
        sqliteDataSource.setUrl("jdbc:sqlite:" + dbFile.getAbsolutePath());

        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("SiegePact-SQLite-Pool");
        hikari.setDataSource(sqliteDataSource);
        hikari.setMaximumPoolSize(config.getPoolSize());
        hikari.setMinimumIdle(1);
        hikari.setConnectionTimeout(10_000L);

        this.dataSource = new HikariDataSource(hikari);
        createAndMigrateSchema();
        logger.info("Initialized SQLite (WAL + foreign_keys=ON) database at " + dbFile.getName());
    }

    private void createAndMigrateSchema() throws SQLException {
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS claims (
                        world_uuid TEXT NOT NULL,
                        chunk_x INTEGER NOT NULL,
                        chunk_z INTEGER NOT NULL,
                        owner_uuid TEXT NOT NULL,
                        created_at INTEGER NOT NULL,
                        PRIMARY KEY (world_uuid, chunk_x, chunk_z)
                    )
                    """);

            stmt.execute("""
                    CREATE INDEX IF NOT EXISTS idx_claims_owner
                    ON claims (owner_uuid)
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS claim_trust (
                        world_uuid TEXT NOT NULL,
                        chunk_x INTEGER NOT NULL,
                        chunk_z INTEGER NOT NULL,
                        member_uuid TEXT NOT NULL,
                        role TEXT NOT NULL,
                        PRIMARY KEY (world_uuid, chunk_x, chunk_z, member_uuid),
                        FOREIGN KEY (world_uuid, chunk_x, chunk_z)
                            REFERENCES claims (world_uuid, chunk_x, chunk_z)
                            ON DELETE CASCADE
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS player_raid_profiles (
                        uuid TEXT PRIMARY KEY,
                        last_known_name TEXT,
                        mode TEXT NOT NULL,
                        mode_changed_at INTEGER NOT NULL,
                        warmup_until INTEGER NOT NULL,
                        siege_until INTEGER NOT NULL,
                        last_logout_at INTEGER NOT NULL
                    )
                    """);

            if (!columnExists(conn, "player_raid_profiles", "last_known_name")) {
                stmt.execute("ALTER TABLE player_raid_profiles ADD COLUMN last_known_name TEXT");
                logger.info("Migrated player_raid_profiles table: added last_known_name column.");
            }

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS siege_events (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        attacker_uuid TEXT,
                        defender_uuid TEXT NOT NULL,
                        world_uuid TEXT NOT NULL,
                        chunk_x INTEGER NOT NULL,
                        chunk_z INTEGER NOT NULL,
                        action TEXT NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                    """);

            stmt.execute("""
                    CREATE INDEX IF NOT EXISTS idx_siege_events_defender
                    ON siege_events (defender_uuid, created_at DESC)
                    """);
        }
    }

    private boolean columnExists(Connection conn, String tableName, String columnName) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("PRAGMA table_info(" + tableName + ")");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                if (columnName.equalsIgnoreCase(rs.getString("name"))) {
                    return true;
                }
            }
        }
        return false;
    }

    public List<Claim> loadAllClaims() throws SQLException {
        List<Claim> loaded = new ArrayList<>();
        ConcurrentHashMap<String, Claim> lookup = new ConcurrentHashMap<>();

        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT world_uuid, chunk_x, chunk_z, owner_uuid, created_at FROM claims");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID worldUuid = UUID.fromString(rs.getString("world_uuid"));
                    int chunkX = rs.getInt("chunk_x");
                    int chunkZ = rs.getInt("chunk_z");
                    UUID ownerUuid = UUID.fromString(rs.getString("owner_uuid"));
                    long createdAt = rs.getLong("created_at");

                    Claim claim = new Claim(worldUuid, chunkX, chunkZ, ownerUuid, createdAt);
                    loaded.add(claim);
                    lookup.put(claimCompositeKey(worldUuid, chunkX, chunkZ), claim);
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT world_uuid, chunk_x, chunk_z, member_uuid, role FROM claim_trust");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID worldUuid = UUID.fromString(rs.getString("world_uuid"));
                    int chunkX = rs.getInt("chunk_x");
                    int chunkZ = rs.getInt("chunk_z");
                    UUID memberUuid = UUID.fromString(rs.getString("member_uuid"));
                    TrustRole role = TrustRole.fromString(rs.getString("role"));

                    Claim claim = lookup.get(claimCompositeKey(worldUuid, chunkX, chunkZ));
                    if (claim != null) {
                        claim.setTrusted(memberUuid, role);
                    }
                }
            }
        }
        return loaded;
    }

    public List<RaidProfile> loadAllRaidProfiles() throws SQLException {
        List<RaidProfile> profiles = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT uuid, last_known_name, mode, mode_changed_at, warmup_until, siege_until, last_logout_at FROM player_raid_profiles");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID uuid = UUID.fromString(rs.getString("uuid"));
                String lastKnownName = rs.getString("last_known_name");
                RaidMode mode = RaidMode.fromString(rs.getString("mode"));
                long modeChangedAt = rs.getLong("mode_changed_at");
                long warmupUntil = rs.getLong("warmup_until");
                long siegeUntil = rs.getLong("siege_until");
                long lastLogoutAt = rs.getLong("last_logout_at");

                profiles.add(new RaidProfile(uuid, lastKnownName, mode, modeChangedAt, warmupUntil, siegeUntil, lastLogoutAt));
            }
        }
        return profiles;
    }

    public void saveClaimAsync(Claim claim) {
        Objects.requireNonNull(claim, "claim cannot be null");
        enqueueWrite("saveClaim", conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO claims (world_uuid, chunk_x, chunk_z, owner_uuid, created_at)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT(world_uuid, chunk_x, chunk_z) DO UPDATE SET
                        owner_uuid = excluded.owner_uuid,
                        created_at = excluded.created_at
                    """)) {
                ps.setString(1, claim.getWorldUuid().toString());
                ps.setInt(2, claim.getChunkX());
                ps.setInt(3, claim.getChunkZ());
                ps.setString(4, claim.getOwnerUuid().toString());
                ps.setLong(5, claim.getCreatedAt());
                ps.executeUpdate();
            }
        });
    }

    /**
     * Scoped by owner_uuid so a delayed unclaim can never delete a different player's subsequent re-claim.
     */
    public void deleteClaimAsync(UUID worldUuid, int chunkX, int chunkZ, UUID ownerUuid) {
        enqueueWrite("deleteClaim", conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM claims WHERE world_uuid = ? AND chunk_x = ? AND chunk_z = ? AND owner_uuid = ?")) {
                ps.setString(1, worldUuid.toString());
                ps.setInt(2, chunkX);
                ps.setInt(3, chunkZ);
                ps.setString(4, ownerUuid.toString());
                ps.executeUpdate();
            }
        });
    }

    public void deleteAllClaimsByOwnerAsync(UUID ownerUuid) {
        enqueueWrite("deleteAllClaimsByOwner", conn -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM claims WHERE owner_uuid = ?")) {
                ps.setString(1, ownerUuid.toString());
                ps.executeUpdate();
            }
        });
    }

    public void upsertTrustAsync(UUID worldUuid, int chunkX, int chunkZ, UUID memberUuid, TrustRole role) {
        enqueueWrite("upsertTrust", conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO claim_trust (world_uuid, chunk_x, chunk_z, member_uuid, role)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT(world_uuid, chunk_x, chunk_z, member_uuid) DO UPDATE SET
                        role = excluded.role
                    """)) {
                ps.setString(1, worldUuid.toString());
                ps.setInt(2, chunkX);
                ps.setInt(3, chunkZ);
                ps.setString(4, memberUuid.toString());
                ps.setString(5, role.name());
                ps.executeUpdate();
            }
        });
    }

    public void deleteTrustAsync(UUID worldUuid, int chunkX, int chunkZ, UUID memberUuid) {
        enqueueWrite("deleteTrust", conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM claim_trust WHERE world_uuid = ? AND chunk_x = ? AND chunk_z = ? AND member_uuid = ?")) {
                ps.setString(1, worldUuid.toString());
                ps.setInt(2, chunkX);
                ps.setInt(3, chunkZ);
                ps.setString(4, memberUuid.toString());
                ps.executeUpdate();
            }
        });
    }

    public void saveRaidProfileAsync(RaidProfile.Snapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot cannot be null");
        enqueueWrite("saveRaidProfile", conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO player_raid_profiles (uuid, last_known_name, mode, mode_changed_at, warmup_until, siege_until, last_logout_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        last_known_name = COALESCE(excluded.last_known_name, player_raid_profiles.last_known_name),
                        mode = excluded.mode,
                        mode_changed_at = excluded.mode_changed_at,
                        warmup_until = excluded.warmup_until,
                        siege_until = excluded.siege_until,
                        last_logout_at = excluded.last_logout_at
                    """)) {
                ps.setString(1, snapshot.uuid().toString());
                ps.setString(2, snapshot.lastKnownName());
                ps.setString(3, snapshot.mode().name());
                ps.setLong(4, snapshot.modeChangedAt());
                ps.setLong(5, snapshot.warmupUntil());
                ps.setLong(6, snapshot.siegeUntil());
                ps.setLong(7, snapshot.lastLogoutAt());
                ps.executeUpdate();
            }
        });
    }

    public void insertSiegeEventAsync(SiegeEventRecord record) {
        Objects.requireNonNull(record, "record cannot be null");
        enqueueWrite("insertSiegeEvent", conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO siege_events (attacker_uuid, defender_uuid, world_uuid, chunk_x, chunk_z, action, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """)) {
                ps.setString(1, record.attackerUuid() != null ? record.attackerUuid().toString() : null);
                ps.setString(2, record.defenderUuid().toString());
                ps.setString(3, record.worldUuid().toString());
                ps.setInt(4, record.chunkX());
                ps.setInt(5, record.chunkZ());
                ps.setString(6, record.action());
                ps.setLong(7, record.createdAt());
                ps.executeUpdate();
            }
        });
    }

    private void enqueueWrite(String operationName, SqlConsumer action) {
        if (dataSource == null || dataSource.isClosed()) {
            logger.warning("Skipped SQLite operation '" + operationName + "' because datasource is closed.");
            return;
        }
        writeQueue.add(new WriteOperation(operationName, action));
        if (!shuttingDown.get()) {
            scheduleDrainIfIdle();
        }
    }

    private void scheduleDrainIfIdle() {
        if (draining.compareAndSet(false, true)) {
            Bukkit.getAsyncScheduler().runNow(plugin, task -> drainQueueLoop());
        }
    }

    private void drainQueueLoop() {
        boolean connectionFailed = false;
        try {
            connectionFailed = !executeQueuedWrites();
        } finally {
            draining.set(false);
            if (!writeQueue.isEmpty() && !shuttingDown.get() && dataSource != null && !dataSource.isClosed()) {
                if (connectionFailed) {
                    // Back off 1 second on connection acquisition error instead of spinning CPU
                    if (draining.compareAndSet(false, true)) {
                        Bukkit.getAsyncScheduler().runDelayed(plugin, t -> drainQueueLoop(), 1L, TimeUnit.SECONDS);
                    }
                } else {
                    scheduleDrainIfIdle();
                }
            }
        }
    }

    /**
     * @return true if queue drained normally (with connection acquired), false if connection acquisition failed.
     */
    private boolean executeQueuedWrites() {
        if (dataSource == null || dataSource.isClosed()) {
            return true;
        }
        if (writeQueue.peek() == null) {
            return true;
        }
        try (Connection conn = dataSource.getConnection()) {
            WriteOperation op;
            while ((op = writeQueue.poll()) != null) {
                try {
                    op.action().accept(conn);
                } catch (Throwable ex) {
                    logger.log(Level.SEVERE, "SQLite FIFO write failed (" + op.name() + ")", ex);
                }
            }
            return true;
        } catch (SQLException ex) {
            logger.log(Level.SEVERE, "Failed to acquire SQLite connection; retaining queued writes for retry", ex);
            return false;
        }
    }

    /**
     * Waits for any active async drain worker (up to 5s), drains all remaining FIFO writes inline
     * in exact causal order, and closes HikariCP cleanly.
     */
    public void shutdown() {
        shuttingDown.set(true);

        long deadline = System.currentTimeMillis() + 5_000L;
        while (draining.get() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(10L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        if (!writeQueue.isEmpty()) {
            logger.info("Flushing " + writeQueue.size() + " remaining queued SQLite write(s) in FIFO order...");
            executeQueuedWrites();
        }

        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
            logger.info("SQLite connection pool closed cleanly.");
        }
    }

    private static String claimCompositeKey(UUID worldUuid, int chunkX, int chunkZ) {
        return worldUuid.toString() + ":" + chunkX + ":" + chunkZ;
    }

    private record WriteOperation(String name, SqlConsumer action) {
    }

    @FunctionalInterface
    private interface SqlConsumer {
        void accept(Connection connection) throws SQLException;
    }
}