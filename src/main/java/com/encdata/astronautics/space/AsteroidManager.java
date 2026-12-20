package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.mojang.serialization.Codec;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.saveddata.SavedData;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector2i;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;

public final class AsteroidManager {
    private static final int SCAN_INTERVAL = 10;
    private static final int RELEASE_DELAY = 200;
    private static final double RELEASE_MARGIN = 180.0;
    private static final double REHOME_RANGE = 320.0;
    private static final double BLOCK_COST = 0.006;
    private static final double SECTION_COST = 0.4;
    private static final double COLUMN_COST = 0.5;
    private static final double BATCH_COST = 3.0;
    private static final long INSTALL_BUDGET_NANOS = 3000000L;
    private static final int MAX_CACHED_CELLS = 8192;
    private static final Codec<PalettedContainer<BlockState>> STATES = PalettedContainer.codecRW(
            Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES,
            Blocks.AIR.defaultBlockState());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Astronautics-asteroids");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    private static final Map<Long, Live> LIVE = new LinkedHashMap<>();
    private static final ArrayDeque<Live> READY = new ArrayDeque<>();
    private static final Map<CellKey, List<AsteroidFields.Rock>> CELLS =
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CellKey, List<AsteroidFields.Rock>> eldest) {
                    return size() > MAX_CACHED_CELLS;
                }
            };
    private static final Map<AsteroidFields.Field, SpacePosition> CENTERS = new java.util.IdentityHashMap<>();
    private static long centersRevision = Long.MIN_VALUE;
    private static List<AsteroidFields.Field> centersFields = List.of();
    private static long epoch;
    private static long nextToken;
    private static boolean releasing;

    private AsteroidManager() {}

    private record CellKey(AsteroidFields.Field field, int x, int y, int z) {}

    private enum State { GENERATING, READY, INSTALLING, LIVE }

    private static final class Live {
        final AsteroidFields.Rock rock;
        final UUID uuid;
        final int kind;
        CelestialBodyData body;
        SpacePosition position;
        Quaterniond orientation;
        State state = State.GENERATING;
        long token;
        List<CompoundTag> batches;
        int nextBatch;
        ServerSubLevel subLevel;
        BlockPos center;
        long lastNear;
        double distance;
        UUID anchor;
        boolean canonical;
        double poseTime;
        SpacePosition base;
        Quaterniond baseOrientation = new Quaterniond();
        Vector3d lastLinear;
        Vector3d lastAngular;
        final Vector3d velocity = new Vector3d();
        Vector3d capturedVelocity;
        Vector3d pendingVelocity;
        ChunkPos ticketCenter;
        int ticketDistance;

        Live(AsteroidFields.Rock rock, SpacePosition position, Quaterniond orientation) {
            this(rock, position, orientation, AsteroidFields.ASTEROID);
        }

        Live(AsteroidFields.Rock rock, SpacePosition position, Quaterniond orientation, int kind) {
            this.rock = rock;
            this.kind = kind;
            this.uuid = AsteroidFields.uuid(kind, rock.id());
            this.position = position;
            this.orientation = orientation;
        }
    }

    public static void start(MinecraftServer server) {
        reset();
        AsteroidFields.setSeed(server.overworld().getSeed());
        ServerLevel space = server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (space != null) {
            AsteroidFields.setClaimed(Deltas.get(space).claimedIds());
            CometManager.start(space);
        }
    }

    public static void reset() {
        epoch++;
        LIVE.clear();
        READY.clear();
        CELLS.clear();
        CENTERS.clear();
        centersRevision = Long.MIN_VALUE;
    }

    public static AsteroidFields.Rock beltRock(ServerLevel level, AsteroidFields.Field field, double x, double z) {
        Deltas deltas = Deltas.get(level);
        double size = field.cellSize();
        int cx = Mth.floor(x / size);
        int cz = Mth.floor(z / size);
        List<AsteroidFields.Rock> rocks = new ArrayList<>();
        AsteroidFields.Rock best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int ring = 0; ring <= 8 && best == null; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    for (int cy = -2; cy <= 1; cy++) {
                        rocks.clear();
                        AsteroidFields.rocksInCell(field, cx + dx, cy, cz + dz, rocks);
                        for (AsteroidFields.Rock rock : rocks) {
                            Delta delta = deltas.get(rock.id());
                            if (delta != null && (delta.gone || delta.position != null)) continue;
                            double distance = Math.hypot(rock.x() - x, rock.z() - z) + Math.abs(rock.y());
                            if (distance < bestDistance) {
                                bestDistance = distance;
                                best = rock;
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    public static void tick(ServerLevel level) {
        if (!SpaceConstants.SPACE_LEVEL.equals(level.dimension())) return;
        if (AsteroidFields.fields().isEmpty()) {
            if (!LIVE.isEmpty()) releaseAll(level);
            return;
        }
        long now = level.getGameTime();
        if (now % SCAN_INTERVAL == 0) {
            scan(level, now);
            CometManager.tick(level, now);
        }
        for (Live live : LIVE.values()) {
            if (live.kind == AsteroidFields.COMET) holdChunks(level, live);
        }
        CometManager.tickVisitors(level, now);
        CometManager.tickFollows(level);
        install(level);
        if (syncDirty && (syncUrgent && now - lastSync > 20 || now - lastSync > 100)) {
            syncDirty = false;
            syncUrgent = false;
            lastSync = now;
            com.encdata.astronautics.Astronautics.syncAsteroidsToPlayers();
        }
    }

    private static void refreshCenters() {
        List<AsteroidFields.Field> fields = AsteroidFields.fields();
        if (centersRevision == SpaceCatalog.revision() && centersFields == fields) return;
        CENTERS.clear();
        for (AsteroidFields.Field field : fields) {
            AsteroidFields.center(field).ifPresent(center -> CENTERS.put(field, center));
        }
        centersRevision = SpaceCatalog.revision();
        centersFields = fields;
        CELLS.clear();
    }

    private static List<AsteroidFields.Rock> cell(AsteroidFields.Field field, int x, int y, int z) {
        CellKey key = new CellKey(field, x, y, z);
        List<AsteroidFields.Rock> rocks = CELLS.get(key);
        if (rocks != null) return rocks;
        List<AsteroidFields.Rock> created = new ArrayList<>(2);
        AsteroidFields.rocksInCell(field, x, y, z, created);
        List<AsteroidFields.Rock> result = created.isEmpty() ? List.of() : List.copyOf(created);
        CELLS.put(key, result);
        return result;
    }

    public static double materializeRange() {
        return AstronauticsServerConfig.INSTANCE.asteroidRange.get();
    }

    private static void scan(ServerLevel level, long now) {
        refreshCenters();
        track(level, now);
        Deltas deltas = Deltas.get(level);
        double range = materializeRange();
        int perPlayer = AstronauticsServerConfig.INSTANCE.asteroidsPerPlayer.get();
        int total = AstronauticsServerConfig.INSTANCE.asteroidsTotal.get();
        Map<Long, Candidate> wanted = new HashMap<>();
        Vector3d local = new Vector3d();

        for (ServerPlayer player : level.players()) {
            if (player.isSpectator()) continue;
            SpacePosition observer = SpaceProjection.observerPosition(player);
            List<Candidate> own = new ArrayList<>();
            for (AsteroidFields.Field field : AsteroidFields.fields()) {
                SpacePosition center = CENTERS.get(field);
                if (center == null) continue;
                AsteroidFields.Settings settings = field.settings();
                double outer = Math.hypot(settings.outerRadius(), settings.thickness() * 3.0) + range + field.reach();
                if (!center.deltaWithin(observer, outer + 1.0, local)) continue;
                double reach = range + RELEASE_MARGIN + field.reach();
                if (!AsteroidFields.near(field, local.x, local.y, local.z, reach)) continue;
                double size = field.cellSize();
                int minX = (int) Math.floor((local.x - reach) / size);
                int maxX = (int) Math.floor((local.x + reach) / size);
                int minY = (int) Math.floor((local.y - reach) / size);
                int maxY = (int) Math.floor((local.y + reach) / size);
                int minZ = (int) Math.floor((local.z - reach) / size);
                int maxZ = (int) Math.floor((local.z + reach) / size);
                for (int cx = minX; cx <= maxX; cx++) {
                    for (int cy = minY; cy <= maxY; cy++) {
                        for (int cz = minZ; cz <= maxZ; cz++) {
                            for (AsteroidFields.Rock rock : cell(field, cx, cy, cz)) {
                                Delta delta = deltas.get(rock.id());
                                if (delta != null && delta.gone) continue;
                                if (delta != null && delta.position != null && delta.field != null) continue;
                                double dx = rock.x() - local.x;
                                double dy = rock.y() - local.y;
                                double dz = rock.z() - local.z;
                                if (delta != null && delta.position != null) {
                                    Vector3d moved = new Vector3d();
                                    if (!observer.deltaWithin(delta.position, reach + 4096.0, moved)) continue;
                                    dx = moved.x;
                                    dy = moved.y;
                                    dz = moved.z;
                                }
                                double distance = Math.sqrt(dx * dx + dy * dy + dz * dz) - rock.extent();
                                Live live = LIVE.get(rock.id());
                                if (live != null && distance < range + RELEASE_MARGIN) live.lastNear = now;
                                if (distance < range) own.add(new Candidate(rock, center, distance, player.getUUID()));
                            }
                        }
                    }
                }
            }
            Vector3d away = new Vector3d();
            for (Long2ObjectMap.Entry<Delta> entry : deltas.deltas.long2ObjectEntrySet()) {
                Delta delta = entry.getValue();
                if (delta.gone || delta.claimed || delta.position == null || delta.field == null) continue;
                Live live = LIVE.get(entry.getLongKey());
                SpacePosition at = live != null && live.position != null ? predicted(live, now) : delta.at(now);
                if (!observer.deltaWithin(at, range + RELEASE_MARGIN + 200.0, away)) continue;
                AsteroidFields.Rock rock = movedRock(entry.getLongKey(), delta);
                if (rock == null) continue;
                double distance = away.length() - rock.extent();
                if (live != null && distance < range + RELEASE_MARGIN) live.lastNear = now;
                SpacePosition center = CENTERS.get(rock.field());
                if (distance < range && center != null) own.add(new Candidate(rock, center, distance, player.getUUID()));
            }
            own.sort(Comparator.comparingDouble(Candidate::distance));
            for (int i = 0; i < Math.min(perPlayer, own.size()); i++) {
                Candidate candidate = own.get(i);
                wanted.merge(candidate.rock().id(), candidate,
                        (first, second) -> first.distance() <= second.distance() ? first : second);
            }
        }

        Iterator<Live> iterator = LIVE.values().iterator();
        List<Live> release = new ArrayList<>();
        while (iterator.hasNext()) {
            Live live = iterator.next();
            if (live.subLevel != null && live.subLevel.isRemoved()) {
                iterator.remove();
                READY.remove(live);
                if (!releasing && live.subLevel.getMassTracker().getMass() < 1.0) {
                    Delta delta = deltas.edit(live.rock.id());
                    delta.gone = true;
                    delta.blocks.clear();
                    delta.position = null;
                    if (live.kind == AsteroidFields.COMET) CometManager.markGone(live.rock.id());
                }
                deltas.setDirty();
                markSyncDirty();
                continue;
            }
            if (now - live.lastNear > RELEASE_DELAY && !wanted.containsKey(live.rock.id())) release.add(live);
        }
        for (Live live : release) release(level, live);

        List<Candidate> ordered = new ArrayList<>(wanted.values());
        ordered.sort(Comparator.comparingDouble(Candidate::distance));
        for (Candidate candidate : ordered) {
            Live live = LIVE.get(candidate.rock().id());
            if (live != null) {
                live.distance = candidate.distance();
                live.anchor = candidate.player();
                live.lastNear = now;
                continue;
            }
            if (LIVE.size() >= total) break;
            AsteroidFields.Rock rock = candidate.rock();
            Delta delta = deltas.get(rock.id());
            if (delta != null && delta.position != null && delta.orientation != null) {
                if (delta.time < 0L) {
                    delta.time = now;
                    deltas.setDirty();
                }
                SpacePosition start = delta.at(now);
                live = new Live(rock, start, AsteroidFields.spin(rock, false, now - delta.time,
                        delta.orientation, new Quaterniond()));
                live.base = start;
                live.baseOrientation = new Quaterniond(delta.orientation);
                live.poseTime = now;
                live.capturedVelocity = delta.velocity;
                live.pendingVelocity = delta.velocity;
            } else {
                SpacePosition base = candidate.center().add(new SpaceVec3(rock.x(), rock.y(), rock.z()));
                Quaterniond rest = new Quaterniond(rock.qx(), rock.qy(), rock.qz(), rock.qw()).normalize();
                Vector3d drift = AsteroidFields.drift(rock, now, new Vector3d());
                live = new Live(rock, base.add(new SpaceVec3(drift.x, drift.y, drift.z)),
                        AsteroidFields.spin(rock, false, now, rest, new Quaterniond()));
                live.canonical = true;
                live.base = base;
                live.baseOrientation = rest;
            }
            live.distance = candidate.distance();
            live.anchor = candidate.player();
            live.lastNear = now;
            LIVE.put(rock.id(), live);
            submit(level, live, delta == null ? Map.of() : Map.copyOf(delta.blocks));
        }
        rehome(level);
        if (now % 100 == 0) cleanDebris(level, now);
    }

    private static final Map<UUID, Long> DEBRIS_SEEN = new HashMap<>();
    private static final int DEBRIS_DELAY = 1200;
    private static final int DEBRIS_MAX_VOLUME = 216;

    public static void onSplit(ServerSubLevel fragment, ServerSubLevel source) {
        if (!AsteroidFields.isRock(source) || AsteroidFields.isRockId(fragment.getUniqueId())) return;
        if (!(fragment.getLevel() instanceof ServerLevel level)) return;
        Deltas deltas = Deltas.get(level);
        deltas.debris.add(fragment.getUniqueId());
        deltas.setDirty();
        fragment.setName("Asteroid fragment");
    }

    private static void cleanDebris(ServerLevel level, long now) {
        Deltas deltas = Deltas.get(level);
        if (deltas.debris.isEmpty()) return;
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        double range = materializeRange() + RELEASE_MARGIN;
        List<UUID> drop = new ArrayList<>();
        for (UUID id : deltas.debris) {
            if (!(container.getSubLevel(id) instanceof ServerSubLevel fragment) || fragment.isRemoved()) continue;
            var bounds = fragment.getPlot().getBoundingBox();
            long volume = (long) (bounds.maxX() - bounds.minX() + 1) * (bounds.maxY() - bounds.minY() + 1)
                    * (bounds.maxZ() - bounds.minZ() + 1);
            if (volume > DEBRIS_MAX_VOLUME) {
                drop.add(id);
                continue;
            }
            boolean near = false;
            for (ServerPlayer player : level.players()) {
                if (SpaceProjection.isWithinRange(player, fragment, range)) {
                    near = true;
                    break;
                }
            }
            if (near) {
                DEBRIS_SEEN.put(id, now);
                continue;
            }
            long seen = DEBRIS_SEEN.computeIfAbsent(id, ignored -> now);
            if (now - seen < DEBRIS_DELAY) continue;
            container.removeSubLevel(fragment, SubLevelRemovalReason.REMOVED);
            drop.add(id);
        }
        if (drop.isEmpty()) return;
        drop.forEach(deltas.debris::remove);
        drop.forEach(DEBRIS_SEEN::remove);
        deltas.setDirty();
    }

    private static void claim(ServerLevel level, Live live) {
        Deltas deltas = Deltas.get(level);
        Delta delta = deltas.edit(live.rock.id());
        delta.claimed = true;
        delta.gone = true;
        deltas.setDirty();
        live.canonical = false;
        capturePose(level, live);
        stopMotion(level, live);
        dropChunks(level, live);
        AsteroidFields.addClaimed(live.rock.id());
        LIVE.remove(live.rock.id());
        READY.remove(live);
        SpaceGridDirectory directory = SpaceGridDirectory.get(level);
        directory.setDirty();
        SpaceGridAddress address = directory.shipAddress(live.uuid);
        if (address != null) {
            SpaceGridShipData.get(SpaceGridLevelFactory.getOrCreate(level.getServer(), address)).setDirty();
        }
        SpaceGridAddress owner = directory.frameOwnerAddress(live.uuid);
        if (owner != null) {
            SpaceGridFrameData.get(SpaceGridLevelFactory.getOrCreate(level.getServer(), owner)).setDirty();
        }
        if (live.subLevel != null) live.subLevel.setName("Asteroid base");
        markSyncDirty();
    }

    private record Candidate(AsteroidFields.Rock rock, SpacePosition center, double distance, UUID player) {}

    static void ensureComet(ServerLevel level, CelestialBodyData body, AsteroidFields.Rock rock,
                            SpacePosition position, UUID anchor, long now) {
        Live live = LIVE.get(rock.id());
        if (live != null) {
            live.lastNear = now;
            live.anchor = anchor;
            if (live.state != State.LIVE) live.position = position;
            return;
        }
        Deltas deltas = Deltas.get(level);
        Delta delta = deltas.get(rock.id());
        if (delta != null && delta.gone) return;
        live = new Live(rock, position, AsteroidFields.spin(rock, true, now, new Quaterniond(), new Quaterniond()),
                AsteroidFields.COMET);
        live.body = body;
        live.anchor = anchor;
        live.lastNear = now;
        LIVE.put(rock.id(), live);
        submit(level, live, delta == null ? Map.of() : Map.copyOf(delta.blocks));
    }

    static void driveComet(ServerSubLevel subLevel, dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle handle,
                           double timeDays, double ticks) {
        Live live = LIVE.get(AsteroidFields.id(subLevel.getUniqueId()));
        if (live == null || live.body == null || live.subLevel != subLevel || live.center == null
                || live.state != State.LIVE || !(subLevel.getLevel() instanceof ServerLevel level)) return;
        SpacePosition target = CometManager.position(live.body, timeDays);
        if (target == null) return;
        SpaceGridAddress grid = SpaceGrids.shipGrid(level, subLevel);
        Vector3d current = subLevel.logicalPose().transformPosition(
                new Vector3d(live.center.getX(), live.center.getY(), live.center.getZ()), new Vector3d());
        Vector3d goal = localIn(grid, target);
        Vector3d error = goal.sub(current, new Vector3d());
        Vector3d desired = CometManager.velocity(live.body, timeDays);
        error.mul(1.5);
        if (error.length() > 24.0) error.normalize(24.0);
        desired.add(error);
        Vector3d linear = handle.getLinearVelocity(new Vector3d());
        Vector3d angular = handle.getAngularVelocity(new Vector3d());
        Vector3d spin = spinControl(live.rock, true, ticks, live.baseOrientation, subLevel.logicalPose().orientation());
        handle.addLinearAndAngularVelocity(desired.sub(linear), spin.sub(angular));
    }

    static void driveRock(ServerSubLevel subLevel, dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle handle,
                          double timeStep, double ticks) {
        Live live = LIVE.get(AsteroidFields.id(subLevel.getUniqueId()));
        Vector3d linear = handle.getLinearVelocity(new Vector3d());
        Vector3d angular = handle.getAngularVelocity(new Vector3d());
        if (live == null || live.subLevel != subLevel || live.center == null || live.state != State.LIVE
                || !(subLevel.getLevel() instanceof ServerLevel level)) {
            settle(handle, linear, angular, new Vector3d(), timeStep);
            return;
        }
        if (live.canonical && live.lastLinear != null
                && (linear.distance(live.lastLinear) > 0.05 || angular.distance(live.lastAngular) > 0.02)) {
            live.canonical = false;
        }
        if (live.canonical) {
            SpaceGridAddress grid = SpaceGrids.shipGrid(level, subLevel);
            Vector3d current = subLevel.logicalPose().transformPosition(
                    new Vector3d(live.center.getX(), live.center.getY(), live.center.getZ()), new Vector3d());
            Vector3d goal = localIn(grid, live.base).add(AsteroidFields.drift(live.rock, ticks, new Vector3d()));
            Vector3d error = goal.sub(current);
            if (error.length() < 4.0) {
                Vector3d desired = AsteroidFields.driftVelocity(live.rock, ticks, new Vector3d()).add(error);
                Vector3d spin = spinControl(live.rock, false, ticks, live.baseOrientation,
                        subLevel.logicalPose().orientation());
                handle.addLinearAndAngularVelocity(new Vector3d(desired).sub(linear), new Vector3d(spin).sub(angular));
                live.lastLinear = desired;
                live.lastAngular = spin;
                return;
            }
            live.canonical = false;
        }
        live.lastLinear = null;
        live.lastAngular = null;
        live.velocity.set(linear);
        if (live.pendingVelocity != null) {
            if (linear.distance(live.pendingVelocity) < 0.01) {
                live.pendingVelocity = null;
            } else {
                handle.addLinearAndAngularVelocity(new Vector3d(live.pendingVelocity).sub(linear),
                        angular.lengthSquared() < 1.0e-12
                                ? AsteroidFields.spinVelocity(live.rock, false, new Vector3d()) : new Vector3d());
                return;
            }
        }
        double speed = linear.lengthSquared();
        if (speed < 1.0e-12 && angular.lengthSquared() < 1.0e-12) {
            handle.addLinearAndAngularVelocity(new Vector3d(),
                    AsteroidFields.spinVelocity(live.rock, false, new Vector3d()));
            return;
        }
        handle.applyLinearAndAngularImpulse(new Vector3d(), new Vector3d(), true);
        if (speed > 1.0e-12 && speed < 4.0e-4) handle.addLinearAndAngularVelocity(linear.negate(), new Vector3d());
    }

    private static final Long2ObjectMap<AsteroidFields.Rock> MOVED_ROCKS = new Long2ObjectOpenHashMap<>();

    private static AsteroidFields.Rock movedRock(long id, Delta delta) {
        AsteroidFields.Rock cached = MOVED_ROCKS.get(id);
        if (cached != null && AsteroidFields.fields().contains(cached.field())) return cached;
        AsteroidFields.Rock rock = AsteroidFields.movedRock(id, delta.field, delta.cx, delta.cy, delta.cz);
        if (rock != null) MOVED_ROCKS.put(id, rock);
        return rock;
    }

    private static void track(ServerLevel level, long now) {
        Vector3d shift = new Vector3d();
        for (Live live : List.copyOf(LIVE.values())) {
            if (live.canonical || live.kind == AsteroidFields.COMET || live.state != State.LIVE || live.subLevel == null
                    || live.subLevel.isRemoved() || live.center == null || now - live.poseTime < 20) continue;
            Vector3d world = live.subLevel.logicalPose().transformPosition(
                    new Vector3d(live.center.getX(), live.center.getY(), live.center.getZ()), new Vector3d());
            SpacePosition at = SpacePosition.normalize(SpaceGrids.shipGrid(level, live.subLevel), world.x, world.y, world.z);
            boolean steady = live.capturedVelocity == null ? live.velocity.lengthSquared() < 1.0e-4
                    : live.velocity.distance(live.capturedVelocity) < 0.2;
            if (steady && live.position != null && predicted(live, now).deltaWithin(at, 1.0, shift)) continue;
            capturePose(level, live);
            if (!steady) syncUrgent = true;
        }
    }

    private static SpacePosition predicted(Live live, long now) {
        if (live.capturedVelocity == null) return live.position;
        double seconds = (now - live.poseTime) / 20.0;
        return live.position.add(new SpaceVec3(live.capturedVelocity.x * seconds, live.capturedVelocity.y * seconds,
                live.capturedVelocity.z * seconds));
    }

    private static void settle(dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle handle, Vector3d linear,
                               Vector3d angular, Vector3d spin, double timeStep) {
        double speed = linear.lengthSquared();
        double offSpin = angular.distanceSquared(spin);
        if (speed < 1.0e-8 && offSpin < 1.0e-8) return;
        double linearChange = speed < 4.0e-4 ? -1.0 : Math.pow(0.9, timeStep) - 1.0;
        double angularChange = offSpin < 4.0e-4 ? 1.0 : 1.0 - Math.pow(0.85, timeStep);
        handle.addLinearAndAngularVelocity(linear.mul(linearChange), spin.sub(angular).mul(angularChange));
    }

    private static Vector3d spinControl(AsteroidFields.Rock rock, boolean comet, double ticks,
                                        org.joml.Quaterniondc base, org.joml.Quaterniondc current) {
        Quaterniond target = AsteroidFields.spin(rock, comet, ticks, base, new Quaterniond());
        Quaterniond difference = target.mul(new Quaterniond(current).conjugate()).normalize();
        if (difference.w < 0.0) difference.set(-difference.x, -difference.y, -difference.z, -difference.w);
        double w = Math.clamp(difference.w, -1.0, 1.0);
        double half = Math.sqrt(Math.max(0.0, 1.0 - w * w));
        Vector3d correction = new Vector3d();
        if (half > 1.0e-9) {
            correction.set(difference.x, difference.y, difference.z).mul(2.0 * Math.acos(w) * 1.5 / half);
            if (correction.length() > 0.6) correction.normalize(0.6);
        }
        Vector3d result = AsteroidFields.spinVelocity(rock, comet, new Vector3d()).add(correction);
        return result.isFinite() ? result : AsteroidFields.spinVelocity(rock, comet, new Vector3d());
    }

    private static final net.minecraft.server.level.TicketType<Long> ROCK_TICKET =
            net.minecraft.server.level.TicketType.create("astronautics_rock", Long::compare);

    private static void holdChunks(ServerLevel level, Live live) {
        ServerSubLevel subLevel = live.subLevel;
        if (subLevel == null || subLevel.isRemoved()) return;
        var bounds = subLevel.boundingBox();
        double half = Math.max(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ()) * 0.5;
        int distance = Math.min(16, (int) Math.ceil((half + 20.0) / 16.0) + 1);
        ChunkPos center = new ChunkPos(Mth.floor((bounds.minX() + bounds.maxX()) * 0.5) >> 4,
                Mth.floor((bounds.minZ() + bounds.maxZ()) * 0.5) >> 4);
        if (center.equals(live.ticketCenter) && distance == live.ticketDistance) return;
        level.getChunkSource().addRegionTicket(ROCK_TICKET, center, distance, live.rock.id());
        dropChunks(level, live);
        live.ticketCenter = center;
        live.ticketDistance = distance;
    }

    private static void dropChunks(ServerLevel level, Live live) {
        if (live.ticketCenter == null) return;
        level.getChunkSource().removeRegionTicket(ROCK_TICKET, live.ticketCenter, live.ticketDistance, live.rock.id());
        live.ticketCenter = null;
    }

    private static void stopMotion(ServerLevel level, Live live) {
        if (live.subLevel == null || live.subLevel.isRemoved()) return;
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        var handle = container.physicsSystem().getPhysicsHandle(live.subLevel);
        if (!handle.isValid()) return;
        handle.addLinearAndAngularVelocity(handle.getLinearVelocity(new Vector3d()).negate(),
                handle.getAngularVelocity(new Vector3d()).negate());
    }

    private static void submit(ServerLevel level, Live live, Map<Integer, BlockState> changes) {
        long token = ++nextToken;
        live.token = token;
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        int sections = level.getSectionsCount();
        int logPlot = SubLevelContainer.DEFAULT_LOG_PLOT_SIZE;
        long session = epoch;
        WORKER.execute(() -> {
            List<CompoundTag> batches;
            try {
                batches = buildBatches(live.rock, changes, minY, maxY, sections, logPlot);
            } catch (RuntimeException ignored) {
                batches = List.of();
            }
            List<CompoundTag> result = batches;
            level.getServer().execute(() -> {
                if (live.token != token || LIVE.get(live.rock.id()) != live || session != epoch) return;
                if (result.isEmpty()) {
                    LIVE.remove(live.rock.id());
                    Deltas.get(level).edit(live.rock.id()).gone = true;
                    Deltas.get(level).setDirty();
                    return;
                }
                live.batches = result;
                live.nextBatch = 0;
                live.state = State.READY;
                READY.add(live);
            });
        });
    }

    static List<CompoundTag> buildBatches(AsteroidFields.Rock rock, Map<Integer, BlockState> changes,
                                          int minY, int maxY, int sectionCount, int logPlot) {
        AsteroidFields.Volume volume = AsteroidFields.build(rock, 1);
        int centerChunk = 1 << (logPlot - 1);
        int centerX = centerChunk * 16 + 8;
        int centerY = (minY + maxY) / 2 + 8;
        Map<Long, PalettedContainer<BlockState>[]> chunks = new LinkedHashMap<>();
        Map<Long, Integer> solid = new HashMap<>();
        BlockState[] palette = volume.palette();
        byte[] data = volume.data();
        for (int ix = 0; ix < volume.sizeX(); ix++) {
            int bx = centerX + volume.minX() + ix;
            for (int iy = 0; iy < volume.sizeY(); iy++) {
                int by = centerY + volume.minY() + iy;
                if (by < minY || by >= maxY) continue;
                for (int iz = 0; iz < volume.sizeZ(); iz++) {
                    int material = data[volume.index(ix, iy, iz)];
                    if (material == 0) continue;
                    int bz = centerX + volume.minZ() + iz;
                    int packed = pack(bx - centerX, by - centerY, bz - centerX);
                    if (changes.containsKey(packed)) continue;
                    put(chunks, solid, bx, by, bz, palette[material], minY, sectionCount);
                }
            }
        }
        for (Map.Entry<Integer, BlockState> change : changes.entrySet()) {
            int packed = change.getKey();
            int bx = centerX + unpackX(packed);
            int by = centerY + unpackY(packed);
            int bz = centerX + unpackZ(packed);
            if (by < minY || by >= maxY || change.getValue().isAir()) continue;
            put(chunks, solid, bx, by, bz, change.getValue(), minY, sectionCount);
        }

        List<CompoundTag> batches = new ArrayList<>();
        CompoundTag chunksTag = new CompoundTag();
        int batchSolid = 0;
        double batchCost = 0.0;
        for (Map.Entry<Long, PalettedContainer<BlockState>[]> entry : chunks.entrySet()) {
            CompoundTag chunkTag = new CompoundTag();
            CompoundTag sectionsTag = new CompoundTag();
            PalettedContainer<BlockState>[] sections = entry.getValue();
            for (int index = 0; index < sections.length; index++) {
                if (sections[index] == null) continue;
                batchCost += SECTION_COST;
                CompoundTag sectionTag = new CompoundTag();
                sectionTag.put("block_states", STATES.encodeStart(NbtOps.INSTANCE, sections[index]).getOrThrow());
                sectionsTag.put(String.valueOf(index), sectionTag);
            }
            chunkTag.put("sections", sectionsTag);
            chunkTag.put("block_entities", new ListTag());
            chunkTag.put("block_ticks", new ListTag());
            chunkTag.put("fluid_ticks", new ListTag());
            chunkTag.put("heightmaps", new CompoundTag());
            chunksTag.put(String.valueOf(entry.getKey()), chunkTag);
            int columnSolid = solid.getOrDefault(entry.getKey(), 0);
            batchSolid += columnSolid;
            batchCost += columnSolid * BLOCK_COST + COLUMN_COST;
            if (batchCost >= BATCH_COST) {
                batches.add(plotTag(chunksTag, logPlot, batchSolid));
                chunksTag = new CompoundTag();
                batchSolid = 0;
                batchCost = 0.0;
            }
        }
        if (!chunksTag.isEmpty()) batches.add(plotTag(chunksTag, logPlot, batchSolid));
        return batches;
    }

    private static CompoundTag plotTag(CompoundTag chunks, int logPlot, int solid) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("solid", solid);
        tag.putInt("log_size", logPlot);
        tag.putInt("data_version", 1);
        tag.put("chunks", chunks);
        return tag;
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<Long, PalettedContainer<BlockState>[]> chunks, Map<Long, Integer> solid,
                            int bx, int by, int bz, BlockState state, int minY, int sectionCount) {
        long key = ChunkPos.asLong(bx >> 4, bz >> 4);
        PalettedContainer<BlockState>[] sections = chunks.computeIfAbsent(key,
                ignored -> (PalettedContainer<BlockState>[]) new PalettedContainer[sectionCount]);
        int index = (by - minY) >> 4;
        PalettedContainer<BlockState> section = sections[index];
        if (section == null) {
            section = new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(),
                    PalettedContainer.Strategy.SECTION_STATES);
            sections[index] = section;
        }
        section.getAndSetUnchecked(bx & 15, (by - minY) & 15, bz & 15, state);
        solid.merge(key, 1, Integer::sum);
    }

    public static int pack(int x, int y, int z) {
        return ((x + 512) & 1023) << 20 | ((y + 512) & 1023) << 10 | ((z + 512) & 1023);
    }

    private static int unpackX(int packed) {
        return ((packed >>> 20) & 1023) - 512;
    }

    private static int unpackY(int packed) {
        return ((packed >>> 10) & 1023) - 512;
    }

    private static int unpackZ(int packed) {
        return (packed & 1023) - 512;
    }

    private static void install(ServerLevel level) {
        if (READY.isEmpty()) return;
        long start = System.nanoTime();
        while (!READY.isEmpty() && System.nanoTime() - start < INSTALL_BUDGET_NANOS) {
            Live live = READY.peek();
            if (LIVE.get(live.rock.id()) != live) {
                READY.poll();
                continue;
            }
            boolean done;
            try {
                done = installBatch(level, live);
            } catch (RuntimeException ignored) {
                READY.poll();
                release(level, live);
                continue;
            }
            if (done) {
                READY.poll();
                live.state = State.LIVE;
                live.batches = null;
                restoreBlockEntities(level, live);
            }
        }
    }

    private static java.lang.invoke.MethodHandle firstEmptyPlot;

    private static Vector2i firstEmptyPlot(SubLevelContainer container) {
        try {
            if (firstEmptyPlot == null) {
                firstEmptyPlot = java.lang.invoke.MethodHandles
                        .privateLookupIn(SubLevelContainer.class, java.lang.invoke.MethodHandles.lookup())
                        .findVirtual(SubLevelContainer.class, "getFirstEmptyPlot",
                                java.lang.invoke.MethodType.methodType(Vector2i.class));
            }
            return (Vector2i) firstEmptyPlot.invoke(container);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean installBatch(ServerLevel level, Live live) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) throw new IllegalStateException();
        if (live.subLevel == null) {
            if (container.getSubLevel(live.uuid) instanceof ServerSubLevel existing && !existing.isRemoved()) {
                container.removeSubLevel(existing, SubLevelRemovalReason.REMOVED);
            }
            forget(level, live.uuid);
            Vector2i plot = firstEmptyPlot(container);
            if (plot == null) throw new IllegalStateException();
            ServerSubLevel frameShip = nearestShip(level, live.position, REHOME_RANGE * 4.0);
            SpaceGridAddress grid = frameShip != null ? SpaceGrids.shipGrid(level, frameShip) : anchorGrid(level, live);
            Vector3d local = localIn(grid, live.position);
            Pose3d pose = new Pose3d();
            pose.position().set(local);
            pose.orientation().set(live.orientation);
            live.state = State.INSTALLING;
            UUID frameShipId = frameShip == null ? null : frameShip.getUniqueId();
            ServerSubLevel subLevel = SpaceGridPhysicsPipeline.withPlacement(grid, frameShipId,
                    () -> (ServerSubLevel) container.allocateSubLevel(live.uuid, plot.x, plot.y, pose));
            subLevel.setName("Asteroid");
            live.subLevel = subLevel;
            if (live.kind == AsteroidFields.COMET) holdChunks(level, live);
            BlockPos center = subLevel.getPlot().getCenterBlock().above(8);
            live.center = center;
            subLevel.logicalPose().rotationPoint().set(center.getX(), center.getY(), center.getZ());
        }
        ServerSubLevel subLevel = live.subLevel;
        if (subLevel.isRemoved()) throw new IllegalStateException();
        CompoundTag batch = live.batches.get(live.nextBatch);
        subLevel.getPlot().load(batch);
        if (live.nextBatch == 0) alignToCenter(level, live);
        live.nextBatch++;
        return live.nextBatch >= live.batches.size();
    }

    private static void alignToCenter(ServerLevel level, Live live) {
        ServerSubLevel subLevel = live.subLevel;
        Pose3d pose = subLevel.logicalPose();
        Vector3d rotationPoint = new Vector3d(pose.rotationPoint());
        Vector3d offset = rotationPoint.sub(live.center.getX(), live.center.getY(), live.center.getZ(), new Vector3d());
        SpaceGridAddress grid = SpaceGrids.shipGrid(level, subLevel);
        Vector3d target = localIn(grid, live.position).add(live.orientation.transform(offset, new Vector3d()));
        if (target.distanceSquared(pose.position()) < 1.0e-8
                && pose.orientation().equals(live.orientation, 1.0e-9)) return;
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        container.physicsSystem().getPipeline().teleport(subLevel, target, live.orientation);
        pose.position().set(target);
        pose.orientation().set(live.orientation);
        subLevel.updateLastPose();
    }

    private static Vector3d localIn(SpaceGridAddress grid, SpacePosition position) {
        Vector3d local = new Vector3d();
        if (!new SpacePosition(grid, 0.0, 0.0, 0.0).deltaWithin(position, SpacePosition.GRID_SIZE * 2.0, local)) {
            throw new IllegalStateException();
        }
        return local;
    }

    private static SpaceGridAddress anchorGrid(ServerLevel level, Live live) {
        ServerPlayer anchor = live.anchor == null ? null : level.getServer().getPlayerList().getPlayer(live.anchor);
        if (anchor != null && anchor.level() == level) return SpaceProjection.frameGrid(anchor);
        ServerPlayer nearest = null;
        double best = Double.POSITIVE_INFINITY;
        Vector3d delta = new Vector3d();
        for (ServerPlayer player : level.players()) {
            if (!SpaceProjection.observerPosition(player).deltaWithin(live.position, 1.0e6, delta)) continue;
            double distance = delta.lengthSquared();
            if (distance < best) {
                best = distance;
                nearest = player;
            }
        }
        return nearest != null ? SpaceProjection.frameGrid(nearest) : live.position.grid();
    }

    private static ServerSubLevel nearestShip(ServerLevel level, SpacePosition position, double range) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) return null;
        SpaceGridDirectory directory = SpaceGridDirectory.get(level);
        ServerSubLevel nearest = null;
        double best = range * range;
        Vector3d delta = new Vector3d();
        for (ServerSubLevel ship : container.getAllSubLevels()) {
            if (ship.isRemoved() || AsteroidFields.isRock(ship)) continue;
            if (directory.frameOwnerAddress(ship.getUniqueId()) == null) continue;
            if (!SpaceProjection.shipPosition(ship).deltaWithin(position, range, delta)) continue;
            double distance = delta.lengthSquared();
            if (distance < best) {
                best = distance;
                nearest = ship;
            }
        }
        return nearest;
    }

    private static void rehome(ServerLevel level) {
        List<Live> moved = new ArrayList<>();
        for (Live live : LIVE.values()) {
            if (live.state != State.LIVE || live.subLevel == null || live.subLevel.isRemoved()) continue;
            ServerSubLevel ship = nearestShip(level, SpaceProjection.shipPosition(live.subLevel),
                    REHOME_RANGE + live.rock.extent());
            if (ship == null) continue;
            UUID shipFrame = frameId(level, ship.getUniqueId());
            UUID rockFrame = frameId(level, live.uuid);
            if (shipFrame == null || shipFrame.equals(rockFrame)) continue;
            moved.add(live);
        }
        for (Live live : moved) {
            release(level, live);
        }
    }

    private static UUID frameId(ServerLevel level, UUID shipId) {
        SpaceGridAddress owner = SpaceGridDirectory.get(level).frameOwnerAddress(shipId);
        if (owner == null) return null;
        ServerLevel frameLevel = SpaceGridLevelFactory.getOrCreate(level.getServer(), owner);
        return SpaceGridFrameData.get(frameLevel).frameForShip(shipId).map(SpaceGridFrameData.Frame::id).orElse(null);
    }

    private static void forget(ServerLevel level, UUID uuid) {
        SpaceGridDirectory directory = SpaceGridDirectory.get(level);
        SpaceGridAddress address = directory.shipAddress(uuid);
        if (address != null) {
            SpaceGridShipData.get(SpaceGridLevelFactory.getOrCreate(level.getServer(), address)).remove(uuid);
        }
        SpaceGridAddress owner = directory.frameOwnerAddress(uuid);
        if (owner != null) {
            SpaceGridFrameData.get(SpaceGridLevelFactory.getOrCreate(level.getServer(), owner)).removeShip(uuid);
        }
        directory.removeShip(uuid);
    }

    private static void capturePose(ServerLevel level, Live live) {
        if (live.kind == AsteroidFields.COMET) return;
        ServerSubLevel subLevel = live.subLevel;
        if (subLevel == null || subLevel.isRemoved() || live.state != State.LIVE || live.center == null) return;
        Vector3d world = subLevel.logicalPose().transformPosition(
                new Vector3d(live.center.getX(), live.center.getY(), live.center.getZ()), new Vector3d());
        SpacePosition now = SpacePosition.normalize(SpaceGrids.shipGrid(level, subLevel), world.x, world.y, world.z);
        if (live.canonical) return;
        Quaterniond orientation = new Quaterniond(subLevel.logicalPose().orientation());
        Deltas deltas = Deltas.get(level);
        Delta delta = deltas.edit(live.rock.id());
        if (delta.field == null) {
            int[] cell = AsteroidFields.homeCell(live.rock);
            if (cell != null) {
                delta.field = live.rock.field().id();
                delta.cx = cell[0];
                delta.cy = cell[1];
                delta.cz = cell[2];
            }
        }
        delta.position = now;
        delta.orientation = orientation;
        delta.time = level.getGameTime();
        delta.velocity = live.velocity.lengthSquared() > 1.0e-4 ? new Vector3d(live.velocity) : null;
        live.capturedVelocity = delta.velocity;
        live.position = now;
        live.orientation = orientation;
        live.base = now;
        live.baseOrientation = new Quaterniond(orientation);
        live.poseTime = delta.time;
        deltas.setDirty();
        markSyncDirty();
    }

    private static void release(ServerLevel level, Live live) {
        if (LIVE.get(live.rock.id()) == live) LIVE.remove(live.rock.id());
        READY.remove(live);
        live.token = -1;
        ServerSubLevel subLevel = live.subLevel;
        dropChunks(level, live);
        if (subLevel == null || subLevel.isRemoved()) return;
        capturePose(level, live);
        captureBlockEntities(level, live);
        if (!live.canonical && live.kind != AsteroidFields.COMET) syncUrgent = true;
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        boolean previous = releasing;
        releasing = true;
        try {
            container.removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
        } finally {
            releasing = previous;
        }
        forget(level, live.uuid);
    }

    public static void releaseAll(ServerLevel level) {
        for (Live live : List.copyOf(LIVE.values())) {
            try {
                release(level, live);
            } catch (RuntimeException ignored) {
            }
        }
        LIVE.clear();
        READY.clear();
    }

    public static void onServerStopping(MinecraftServer server) {
        ServerLevel level = server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (level != null) releaseAll(level);
        reset();
    }

    public static void beforeSave(ServerLevel level) {
        if (!SpaceConstants.SPACE_LEVEL.equals(level.dimension())) return;
        for (Live live : LIVE.values()) {
            capturePose(level, live);
            captureBlockEntities(level, live);
        }
    }

    private static void captureBlockEntities(ServerLevel level, Live live) {
        if (live.state != State.LIVE || live.center == null || live.subLevel == null || live.subLevel.isRemoved()) return;
        Deltas deltas = Deltas.get(level);
        Delta delta = deltas.get(live.rock.id());
        if (delta == null || delta.blocks.isEmpty()) return;
        boolean changed = false;
        for (Int2ObjectMap.Entry<BlockState> entry : delta.blocks.int2ObjectEntrySet()) {
            if (!entry.getValue().hasBlockEntity()) continue;
            int packed = entry.getIntKey();
            BlockPos pos = live.center.offset(unpackX(packed), unpackY(packed), unpackZ(packed));
            net.minecraft.world.level.block.entity.BlockEntity blockEntity = level.getBlockEntity(pos);
            if (blockEntity == null) continue;
            delta.blockEntities.put(packed, blockEntity.saveWithFullMetadata(level.registryAccess()));
            changed = true;
        }
        if (changed) deltas.setDirty();
    }

    private static void restoreBlockEntities(ServerLevel level, Live live) {
        Delta delta = Deltas.get(level).get(live.rock.id());
        if (delta == null || delta.blockEntities.isEmpty() || live.center == null) return;
        for (Int2ObjectMap.Entry<CompoundTag> entry : delta.blockEntities.int2ObjectEntrySet()) {
            int packed = entry.getIntKey();
            BlockState state = delta.blocks.get(packed);
            if (state == null || !state.hasBlockEntity()) continue;
            BlockPos pos = live.center.offset(unpackX(packed), unpackY(packed), unpackZ(packed));
            net.minecraft.world.level.block.entity.BlockEntity blockEntity = level.getBlockEntity(pos);
            if (blockEntity == null) continue;
            blockEntity.loadWithComponents(entry.getValue(), level.registryAccess());
            blockEntity.setChanged();
        }
    }

    public static void releaseInChunk(ServerLevel level, ChunkPos chunk) {
        if (LIVE.isEmpty() || !SpaceConstants.SPACE_LEVEL.equals(level.dimension())) return;
        double minX = chunk.getMinBlockX();
        double minZ = chunk.getMinBlockZ();
        List<Live> inside = new ArrayList<>();
        for (Live live : LIVE.values()) {
            ServerSubLevel subLevel = live.subLevel;
            if (subLevel == null || subLevel.isRemoved()) continue;
            var bounds = subLevel.boundingBox();
            if (bounds.maxX() < minX || bounds.minX() > minX + 16.0
                    || bounds.maxZ() < minZ || bounds.minZ() > minZ + 16.0) continue;
            inside.add(live);
        }
        for (Live live : inside) release(level, live);
    }

    public static boolean releaseIfRock(ServerSubLevel subLevel) {
        if (!AsteroidFields.isRock(subLevel)) return false;
        Live live = LIVE.get(AsteroidFields.id(subLevel.getUniqueId()));
        ServerLevel level = subLevel.getLevel();
        if (live != null && live.subLevel == subLevel) {
            release(level, live);
        } else if (!subLevel.isRemoved()) {
            ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container != null) container.removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
        }
        return true;
    }

    public static <T extends SubLevel> Collection<T> withoutRocks(Collection<T> subLevels) {
        boolean any = false;
        for (T subLevel : subLevels) {
            if (AsteroidFields.isRock(subLevel)) {
                any = true;
                break;
            }
        }
        if (!any) return subLevels;
        List<T> filtered = new ArrayList<>(subLevels.size());
        for (T subLevel : subLevels) {
            if (!AsteroidFields.isRock(subLevel)) filtered.add(subLevel);
        }
        return filtered;
    }

    public static void onBlockChange(Level level, BlockPos pos, BlockState state) {
        if (LIVE.isEmpty() || level.isClientSide || !(level instanceof ServerLevel server)
                || !SpaceConstants.SPACE_LEVEL.equals(server.dimension())) return;
        SubLevelContainer container = SubLevelContainer.getContainer(server);
        if (container == null || !container.inBounds(pos.getX() >> 4, pos.getZ() >> 4)) return;
        LevelPlot plot = container.getPlot(pos.getX() >> 4, pos.getZ() >> 4);
        if (plot == null || !(plot.getSubLevel() instanceof ServerSubLevel subLevel) || !AsteroidFields.isRock(subLevel)) return;
        Live live = LIVE.get(AsteroidFields.id(subLevel.getUniqueId()));
        if (live == null || live.subLevel != subLevel || live.state != State.LIVE || live.center == null) return;
        int dx = pos.getX() - live.center.getX();
        int dy = pos.getY() - live.center.getY();
        int dz = pos.getZ() - live.center.getZ();
        if (Math.abs(dx) >= 512 || Math.abs(dy) >= 512 || Math.abs(dz) >= 512) return;
        Deltas deltas = Deltas.get(server);
        Delta delta = deltas.edit(live.rock.id());
        if (delta.blocks.isEmpty()) markSyncDirty();
        delta.blocks.put(pack(dx, dy, dz), state);
        delta.blockEntities.remove(pack(dx, dy, dz));
        deltas.setDirty();
        if (live.kind == AsteroidFields.COMET) return;
        if (state.hasBlockEntity()) {
            claim(server, live);
        } else if (delta.blocks.size() > CLAIM_CHANGES) {
            claim(server, live);
        }
    }

    private static final int CLAIM_CHANGES = 8192;

    public static boolean isReleasing() {
        return releasing;
    }

    public static Optional<AsteroidFields.Rock> liveRock(UUID uuid) {
        Live live = LIVE.get(AsteroidFields.id(uuid));
        return live == null ? Optional.empty() : Optional.of(live.rock);
    }

    static void dropComet(ServerLevel level, long id) {
        Live live = LIVE.get(id);
        if (live != null) release(level, live);
        Deltas deltas = Deltas.get(level);
        if (deltas.deltas.remove(id) != null) deltas.setDirty();
    }

    public static long[] goneIds(ServerLevel level) {
        return Deltas.get(level).goneIds();
    }

    public static long[] modifiedIds(ServerLevel level) {
        return Deltas.get(level).deltas.long2ObjectEntrySet().stream()
                .filter(entry -> !entry.getValue().gone && !entry.getValue().blocks.isEmpty())
                .mapToLong(Long2ObjectMap.Entry::getLongKey).toArray();
    }

    public static List<AsteroidFields.Moved> movedRocks(ServerLevel level) {
        List<AsteroidFields.Moved> moved = new ArrayList<>();
        for (Long2ObjectMap.Entry<Delta> entry : Deltas.get(level).deltas.long2ObjectEntrySet()) {
            Delta delta = entry.getValue();
            if (delta.gone || delta.position == null || delta.orientation == null) continue;
            if (delta.time < 0L) {
                delta.time = level.getGameTime();
                Deltas.get(level).setDirty();
            }
            moved.add(new AsteroidFields.Moved(entry.getLongKey(), delta.position, delta.orientation.x,
                    delta.orientation.y, delta.orientation.z, delta.orientation.w, delta.time,
                    delta.field, delta.cx, delta.cy, delta.cz,
                    delta.velocity == null ? 0.0 : delta.velocity.x, delta.velocity == null ? 0.0 : delta.velocity.y,
                    delta.velocity == null ? 0.0 : delta.velocity.z));
        }
        return moved;
    }

    private static boolean syncDirty;
    private static boolean syncUrgent;
    private static long lastSync;

    static void markSyncDirty() {
        syncDirty = true;
    }

    static final class Delta {
        final Int2ObjectMap<BlockState> blocks = new Int2ObjectOpenHashMap<>();
        final Int2ObjectMap<CompoundTag> blockEntities = new Int2ObjectOpenHashMap<>();
        SpacePosition position;
        Quaterniond orientation;
        long time = -1L;
        net.minecraft.resources.ResourceLocation field;
        int cx;
        int cy;
        int cz;
        boolean gone;
        boolean claimed;
        Vector3d velocity;

        SpacePosition at(long now) {
            if (velocity == null || position == null) return position;
            double seconds = (now - time) / 20.0;
            return position.add(new SpaceVec3(velocity.x * seconds, velocity.y * seconds, velocity.z * seconds));
        }

        boolean empty() {
            return blocks.isEmpty() && position == null && !gone && !claimed;
        }
    }

    static final class Deltas extends SavedData {
        private static final String NAME = "astronautics_asteroids";
        private static final Factory<Deltas> FACTORY = new Factory<>(Deltas::new, Deltas::load);
        private final Long2ObjectMap<Delta> deltas = new Long2ObjectOpenHashMap<>();
        private final java.util.Set<UUID> debris = new java.util.HashSet<>();

        long[] claimedIds() {
            return deltas.long2ObjectEntrySet().stream().filter(entry -> entry.getValue().claimed)
                    .mapToLong(Long2ObjectMap.Entry::getLongKey).toArray();
        }

        static Deltas get(ServerLevel level) {
            ServerLevel space = level.getServer().getLevel(SpaceConstants.SPACE_LEVEL);
            return (space == null ? level : space).getDataStorage().computeIfAbsent(FACTORY, NAME);
        }

        Delta get(long id) {
            return deltas.get(id);
        }

        Delta edit(long id) {
            return deltas.computeIfAbsent(id, ignored -> new Delta());
        }

        long[] goneIds() {
            return deltas.long2ObjectEntrySet().stream().filter(entry -> entry.getValue().gone)
                    .mapToLong(Long2ObjectMap.Entry::getLongKey).toArray();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag list = new ListTag();
            for (Long2ObjectMap.Entry<Delta> entry : deltas.long2ObjectEntrySet()) {
                Delta delta = entry.getValue();
                if (delta.empty()) continue;
                CompoundTag item = new CompoundTag();
                item.putLong("id", entry.getLongKey());
                if (delta.gone) item.putBoolean("gone", true);
                if (delta.claimed) item.putBoolean("claimed", true);
                if (delta.claimed) {
                    list.add(item);
                    continue;
                }
                if (delta.position != null && delta.orientation != null) {
                    item.put("position", SpacePosition.CODEC.encodeStart(NbtOps.INSTANCE, delta.position).getOrThrow());
                    item.putDouble("qx", delta.orientation.x);
                    item.putDouble("qy", delta.orientation.y);
                    item.putDouble("qz", delta.orientation.z);
                    item.putDouble("qw", delta.orientation.w);
                    item.putLong("t", delta.time);
                    if (delta.velocity != null) {
                        item.putDouble("vx", delta.velocity.x);
                        item.putDouble("vy", delta.velocity.y);
                        item.putDouble("vz", delta.velocity.z);
                    }
                    if (delta.field != null) {
                        item.putString("field", delta.field.toString());
                        item.putInt("cx", delta.cx);
                        item.putInt("cy", delta.cy);
                        item.putInt("cz", delta.cz);
                    }
                }
                if (!delta.blocks.isEmpty()) {
                    List<BlockState> palette = new ArrayList<>();
                    Map<BlockState, Integer> indices = new HashMap<>();
                    int[] keys = new int[delta.blocks.size()];
                    int[] values = new int[delta.blocks.size()];
                    int index = 0;
                    for (Int2ObjectMap.Entry<BlockState> block : delta.blocks.int2ObjectEntrySet()) {
                        keys[index] = block.getIntKey();
                        values[index] = indices.computeIfAbsent(block.getValue(), state -> {
                            palette.add(state);
                            return palette.size() - 1;
                        });
                        index++;
                    }
                    ListTag paletteTag = new ListTag();
                    for (BlockState state : palette) paletteTag.add(NbtUtils.writeBlockState(state));
                    item.put("palette", paletteTag);
                    item.putIntArray("keys", keys);
                    item.putIntArray("values", values);
                }
                if (!delta.blockEntities.isEmpty()) {
                    ListTag blockEntitiesTag = new ListTag();
                    for (Int2ObjectMap.Entry<CompoundTag> saved : delta.blockEntities.int2ObjectEntrySet()) {
                        CompoundTag blockEntityTag = new CompoundTag();
                        blockEntityTag.putInt("p", saved.getIntKey());
                        blockEntityTag.put("t", saved.getValue());
                        blockEntitiesTag.add(blockEntityTag);
                    }
                    item.put("block_entities", blockEntitiesTag);
                }
                list.add(item);
            }
            tag.put("asteroids", list);
            ListTag debrisTag = new ListTag();
            for (UUID id : debris) debrisTag.add(NbtUtils.createUUID(id));
            tag.put("debris", debrisTag);
            return tag;
        }

        private static Deltas load(CompoundTag tag, HolderLookup.Provider registries) {
            Deltas data = new Deltas();
            ListTag list = tag.getList("asteroids", Tag.TAG_COMPOUND);
            var blocks = registries.lookupOrThrow(Registries.BLOCK);
            for (int i = 0; i < list.size(); i++) {
                try {
                    CompoundTag item = list.getCompound(i);
                    Delta delta = new Delta();
                    delta.gone = item.getBoolean("gone");
                    delta.claimed = item.getBoolean("claimed");
                    if (item.contains("position")) {
                        delta.position = SpacePosition.CODEC.parse(NbtOps.INSTANCE, item.get("position")).getOrThrow();
                        delta.orientation = new Quaterniond(item.getDouble("qx"), item.getDouble("qy"),
                                item.getDouble("qz"), item.getDouble("qw"));
                        delta.time = item.contains("t") ? item.getLong("t") : -1L;
                        if (item.contains("vx")) {
                            delta.velocity = new Vector3d(item.getDouble("vx"), item.getDouble("vy"),
                                    item.getDouble("vz"));
                        }
                        if (item.contains("field")) {
                            delta.field = net.minecraft.resources.ResourceLocation.parse(item.getString("field"));
                            delta.cx = item.getInt("cx");
                            delta.cy = item.getInt("cy");
                            delta.cz = item.getInt("cz");
                        }
                    }
                    if (item.contains("palette")) {
                        ListTag paletteTag = item.getList("palette", Tag.TAG_COMPOUND);
                        BlockState[] palette = new BlockState[paletteTag.size()];
                        for (int j = 0; j < palette.length; j++) {
                            palette[j] = NbtUtils.readBlockState(blocks, paletteTag.getCompound(j));
                        }
                        int[] keys = item.getIntArray("keys");
                        int[] values = item.getIntArray("values");
                        for (int j = 0; j < Math.min(keys.length, values.length); j++) {
                            if (values[j] >= 0 && values[j] < palette.length) delta.blocks.put(keys[j], palette[values[j]]);
                        }
                    }
                    ListTag blockEntitiesTag = item.getList("block_entities", Tag.TAG_COMPOUND);
                    for (int j = 0; j < blockEntitiesTag.size(); j++) {
                        CompoundTag blockEntityTag = blockEntitiesTag.getCompound(j);
                        delta.blockEntities.put(blockEntityTag.getInt("p"), blockEntityTag.getCompound("t"));
                    }
                    data.deltas.put(item.getLong("id"), delta);
                } catch (RuntimeException ignored) {
                }
            }
            ListTag debrisTag = tag.getList("debris", Tag.TAG_INT_ARRAY);
            for (int i = 0; i < debrisTag.size(); i++) data.debris.add(NbtUtils.loadUUID(debrisTag.get(i)));
            return data;
        }
    }

    public static void physicsTick(ServerSubLevel subLevel, SubLevelPhysicsSystem physics, double timeStep,
                                   double celestialTimeDays) {
        var handle = physics.getPhysicsHandle(subLevel);
        if (!handle.isValid()) return;
        double ticks = subLevel.getLevel().getGameTime() + physics.getPartialPhysicsTick();
        if (AsteroidFields.kind(subLevel.getUniqueId()) == AsteroidFields.COMET) {
            CometManager.drive(subLevel, handle, timeStep, celestialTimeDays, ticks);
            return;
        }
        driveRock(subLevel, handle, timeStep, ticks);
    }
}
