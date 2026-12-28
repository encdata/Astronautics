package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.space.AsteroidFields;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpacePosition;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import com.encdata.astronautics.api.client.CelestialBodyRenderContext;
import com.encdata.astronautics.api.client.CelestialBodyRenderer;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CometManager;
import com.mojang.blaze3d.vertex.VertexConsumer;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.post.PostPipeline;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4fc;
import java.util.Comparator;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT)
public final class AsteroidClient {
    private static final double NEAR_RANGE = 2200.0;
    private static final double FAR_RANGE = 9000.0;
    private static final double FAR_MIN_RADIUS = 5.0;
    private static final double REPLAN_DISTANCE = 64.0;
    private static final int UPLOADS_PER_FRAME = 6;
    private static final int REAL_DELAY_TICKS = 10;
    private static final float[] SHADE = {0.5f, 1.0f, 0.8f, 0.8f, 0.6f, 0.6f};
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Astronautics-asteroid-meshes");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    private static volatile LongOpenHashSet gone = new LongOpenHashSet();
    private static volatile LongOpenHashSet modified = new LongOpenHashSet();
    private static final java.util.concurrent.ConcurrentHashMap<Long, AsteroidFields.Volume> SNAPSHOTS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final Long2LongOpenHashMap SNAPSHOT_TICK = new Long2LongOpenHashMap();
    private static final int SNAPSHOT_INTERVAL = 100;
    private static volatile Map<Long, AsteroidFields.Moved> moved = Map.of();
    private static volatile long revision;

    private static final Long2ObjectOpenHashMap<Mesh> MESHES = new Long2ObjectOpenHashMap<>();
    private static final Set<Long> REQUESTED = new HashSet<>();
    private static final ConcurrentLinkedQueue<Built> BUILT = new ConcurrentLinkedQueue<>();
    private static final AtomicBoolean PLANNING = new AtomicBoolean();
    private static final Long2LongOpenHashMap REAL_SINCE = new Long2LongOpenHashMap();
    private static volatile Plan plan;
    private static SpacePosition lastPlanOrigin;
    private static long lastPlanTick = Long.MIN_VALUE;
    private static long clientTicks;
    private static VertexBuffer farBuffer;
    private static SpacePosition farOrigin;
    private static long farRevision = -1;
    private static int farPlanId = -1;
    private static long sessionToken;

    private AsteroidClient() {}

    private record Visible(AsteroidFields.Rock rock, Vector3d offset, Quaternionf orientation, double distance,
                           int step, double poseTime, boolean canonical, Vector3d velocity) {}

    private record Plan(int id, long token, long revision, SpacePosition origin, List<Visible> near, MeshData far,
                        ByteBufferBuilder farBytes, AtomicBoolean farTaken) {
        void release() {
            if (!farTaken.compareAndSet(false, true)) return;
            if (far != null) far.close();
            farBytes.close();
        }
    }

    private record Built(long id, int step, long token, MeshData mesh, ByteBufferBuilder bytes) {}

    private record CometView(com.encdata.astronautics.space.CelestialBodyData body, AsteroidFields.Rock rock,
                             int step) {}

    private static List<CometView> comets = List.of();

    private static final class Mesh {
        final int step;
        final VertexBuffer buffer;

        Mesh(int step, VertexBuffer buffer) {
            this.step = step;
            this.buffer = buffer;
        }
    }

    public static void accept(AsteroidFields.SyncPayload payload) {
        AsteroidFields.replace(payload.definitions());
        AsteroidFields.setSyncedSeed(payload.seed());
        gone = new LongOpenHashSet(payload.gone());
        com.encdata.astronautics.space.CometManager.setGone(payload.gone());
        com.encdata.astronautics.space.CometManager.acceptVisitors(payload.visitors());
        modified = new LongOpenHashSet(payload.modified());
        Map<Long, AsteroidFields.Moved> movedMap = new HashMap<>();
        for (AsteroidFields.Moved entry : payload.moved()) movedMap.put(entry.id(), entry);
        moved = Map.copyOf(movedMap);
        revision++;
        lastPlanTick = Long.MIN_VALUE;
    }

    public static boolean isGone(long id) {
        return gone.contains(id);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
        gone = new LongOpenHashSet();
        moved = Map.of();
        modified = new LongOpenHashSet();
        SNAPSHOTS.clear();
        SNAPSHOT_TICK.clear();
    }

    private static void clear() {
        sessionToken++;
        RenderSystem.assertOnRenderThread();
        for (Mesh mesh : MESHES.values()) mesh.buffer.close();
        MESHES.clear();
        REQUESTED.clear();
        REAL_SINCE.clear();
        LAST_REAL.clear();
        Built built;
        while ((built = BUILT.poll()) != null) {
            if (built.mesh() != null) built.mesh().close();
            built.bytes().close();
        }
        if (farBuffer != null) farBuffer.close();
        farBuffer = null;
        farOrigin = null;
        Plan current = plan;
        if (current != null) current.release();
        plan = null;
        lastPlanOrigin = null;
        lastPlanTick = Long.MIN_VALUE;
    }

    private static SpacePosition cameraPosition(Camera camera) {
        Vec3 position = camera.getPosition();
        SpaceGridAddress grid = SpaceGridClientState.received() ? SpaceGridClientState.address() : SpaceGridAddress.ORIGIN;
        return SpacePosition.normalize(grid, position.x, position.y, position.z);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        clientTicks++;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || !SpaceConstants.isSpace(level) || AsteroidFields.fields().isEmpty()) {
            if (!MESHES.isEmpty() || farBuffer != null) clear();
            return;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        if (!camera.isInitialized()) return;
        SpacePosition origin = cameraPosition(camera);
        Vector3d moved = new Vector3d();
        boolean far = lastPlanOrigin == null
                || !AsteroidFields.relative(lastPlanOrigin, origin, REPLAN_DISTANCE, moved);
        if ((far || lastPlanTick == Long.MIN_VALUE) && PLANNING.compareAndSet(false, true)) {
            lastPlanOrigin = origin;
            lastPlanTick = clientTicks;
            long token = sessionToken;
            long planRevision = revision;
            long planTime = level.getGameTime();
            WORKER.execute(() -> {
                try {
                    Plan next = buildPlan(origin, token, planRevision, planTime);
                    Plan previous = plan;
                    plan = next;
                    if (previous != null) Minecraft.getInstance().execute(previous::release);
                } catch (RuntimeException ignored) {
                } finally {
                    PLANNING.set(false);
                }
            });
        }
        updateRealSet(level, origin, camera.getPosition());
        updateComets(level, origin);
    }

    private static void updateComets(ClientLevel level, SpacePosition origin) {
        List<CometView> visible = new ArrayList<>();
        double timeDays = level.getDayTime() / 24000.0;
        Vector3d offset = new Vector3d();
        for (var body : com.encdata.astronautics.space.CometManager.comets()) {
            SpacePosition position = com.encdata.astronautics.space.CometManager.position(body, timeDays);
            if (position == null) continue;
            AsteroidFields.Rock rock = com.encdata.astronautics.space.CometManager.nucleus(body);
            if (!AsteroidFields.relative(origin, position, NEAR_RANGE + rock.extent(), offset)) continue;
            double distance = offset.length() - rock.extent();
            int step = distance < 700.0 ? 1 : distance < 1400.0 ? 2 : 4;
            visible.add(new CometView(body, rock, step));
        }
        comets = visible;
    }

    private static int planCounter;

    private static Plan buildPlan(SpacePosition origin, long token, long planRevision, long planTime) {
        List<Visible> near = new ArrayList<>();
        ByteBufferBuilder farBytes = new ByteBufferBuilder(1 << 16);
        BufferBuilder farBuilder = new BufferBuilder(farBytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        Vector3d local = new Vector3d();
        LongOpenHashSet removed = gone;
        Map<Long, AsteroidFields.Moved> displaced = moved;
        for (AsteroidFields.Field field : AsteroidFields.fields()) {
            SpacePosition center = AsteroidFields.center(field).orElse(null);
            if (center == null) continue;
            AsteroidFields.Settings settings = field.settings();
            double outer = Math.hypot(settings.outerRadius(), settings.thickness() * 3.0) + FAR_RANGE;
            if (!AsteroidFields.relative(center, origin, outer, local)) continue;
            if (!AsteroidFields.near(field, local.x, local.y, local.z, FAR_RANGE)) continue;
            double size = field.cellSize();
            double reach = FAR_RANGE + field.reach();
            int minX = (int) Math.floor((local.x - reach) / size);
            int maxX = (int) Math.floor((local.x + reach) / size);
            int minY = (int) Math.floor((local.y - reach) / size);
            int maxY = (int) Math.floor((local.y + reach) / size);
            int minZ = (int) Math.floor((local.z - reach) / size);
            int maxZ = (int) Math.floor((local.z + reach) / size);
            List<AsteroidFields.Rock> rocks = new ArrayList<>();
            for (int cx = minX; cx <= maxX; cx++) {
                double nx = Math.max(0.0, Math.max(cx * size - local.x, local.x - (cx + 1) * size));
                for (int cz = minZ; cz <= maxZ; cz++) {
                    double nz = Math.max(0.0, Math.max(cz * size - local.z, local.z - (cz + 1) * size));
                    if (nx * nx + nz * nz > reach * reach) continue;
                    for (int cy = minY; cy <= maxY; cy++) {
                        double cellY = (cy + 0.5) * size;
                        if (Math.abs(cellY) > settings.thickness() * 2.5 + size) continue;
                        rocks.clear();
                        AsteroidFields.rocksInCell(field, cx, cy, cz, rocks);
                        for (AsteroidFields.Rock rock : rocks) {
                            if (removed.contains(rock.id())) continue;
                            Vector3d offset;
                            Quaternionf orientation;
                            AsteroidFields.Moved shift = displaced.get(rock.id());
                            if (shift != null && shift.field() != null) continue;
                            double poseTime = shift != null ? shift.time() : 0.0;
                            if (shift != null) {
                                offset = new Vector3d();
                                if (!AsteroidFields.relative(origin, shift.position(), FAR_RANGE * 2.0, offset)) continue;
                                orientation = new Quaternionf((float) shift.qx(), (float) shift.qy(),
                                        (float) shift.qz(), (float) shift.qw());
                            } else {
                                offset = new Vector3d(rock.x() - local.x, rock.y() - local.y, rock.z() - local.z);
                                orientation = new Quaternionf(rock.qx(), rock.qy(), rock.qz(), rock.qw()).normalize();
                            }
                            place(near, farBuilder, rock, offset, orientation, poseTime, shift == null, null, planTime);
                        }
                    }
                }
            }
        }
        for (AsteroidFields.Moved shift : displaced.values()) {
            if (shift.field() == null || removed.contains(shift.id())) continue;
            AsteroidFields.Rock rock = MOVED_ROCKS.get(shift.id());
            if (rock == null || !AsteroidFields.fields().contains(rock.field())) {
                rock = AsteroidFields.movedRock(shift.id(), shift.field(), shift.cx(), shift.cy(), shift.cz());
                if (rock == null) continue;
                MOVED_ROCKS.put(shift.id(), rock);
            }
            Vector3d offset = new Vector3d();
            if (!AsteroidFields.relative(origin, shift.position(), FAR_RANGE * 2.0, offset)) continue;
            Quaternionf orientation = new Quaternionf((float) shift.qx(), (float) shift.qy(),
                    (float) shift.qz(), (float) shift.qw());
            Vector3d velocity = shift.vx() == 0.0 && shift.vy() == 0.0 && shift.vz() == 0.0 ? null
                    : new Vector3d(shift.vx(), shift.vy(), shift.vz());
            place(near, farBuilder, rock, offset, orientation, shift.time(), false, velocity, planTime);
        }
        MeshData far = farBuilder.build();
        return new Plan(++planCounter, token, planRevision, origin, near, far, farBytes, new AtomicBoolean());
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, AsteroidFields.Rock> MOVED_ROCKS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void place(List<Visible> near, BufferBuilder farBuilder, AsteroidFields.Rock rock, Vector3d offset,
                              Quaternionf orientation, double poseTime, boolean canonical, Vector3d velocity,
                              long planTime) {
        Vector3d now = new Vector3d(offset);
        if (velocity != null) now.fma((planTime - poseTime) / 20.0, velocity);
        double distance = now.length() - rock.extent();
        if (distance > FAR_RANGE) return;
        if (distance < NEAR_RANGE || velocity != null) {
            int step = distance < 700.0 ? 1 : distance < 1400.0 ? 2 : 4;
            if (rock.radius() < 4.0 && step > 2) step = 2;
            near.add(new Visible(rock, offset, orientation, distance, step, poseTime, canonical, velocity));
        } else if (rock.radius() >= FAR_MIN_RADIUS) {
            int detail = rock.radius() >= 8.0 ? distance < 5000.0 ? 3 : 2 : 1;
            addLump(farBuilder, rock, offset, orientation, detail);
        }
    }

    private record Lump(float[] directions, int[] quads) {}

    private static final Lump[] LUMPS = {null, lump(1), lump(2), lump(3)};
    private static final Map<Long, float[]> LUMP_RADII = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(4096, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, float[]> eldest) {
                    return size() > 40000;
                }
            });

    private static Lump lump(int resolution) {
        int side = resolution + 1;
        float[] directions = new float[6 * side * side * 3];
        int[] quads = new int[6 * resolution * resolution * 4];
        int quad = 0;
        for (int face = 0; face < 6; face++) {
            int axis = face / 2;
            float sign = face % 2 == 0 ? -1.0f : 1.0f;
            for (int i = 0; i < side; i++) {
                for (int j = 0; j < side; j++) {
                    float u = -1.0f + 2.0f * i / resolution;
                    float v = -1.0f + 2.0f * j / resolution;
                    Vector3f point = axis == 0 ? new Vector3f(sign, u, v)
                            : axis == 1 ? new Vector3f(u, sign, v) : new Vector3f(u, v, sign);
                    point.normalize();
                    int index = (face * side * side + i * side + j) * 3;
                    directions[index] = point.x;
                    directions[index + 1] = point.y;
                    directions[index + 2] = point.z;
                }
            }
            Vector3f outward = new Vector3f(axis == 0 ? sign : 0.0f, axis == 1 ? sign : 0.0f, axis == 2 ? sign : 0.0f);
            for (int i = 0; i < resolution; i++) {
                for (int j = 0; j < resolution; j++) {
                    int base = face * side * side;
                    int a = base + i * side + j;
                    int b = base + (i + 1) * side + j;
                    int c = base + (i + 1) * side + j + 1;
                    int d = base + i * side + j + 1;
                    Vector3f p0 = new Vector3f(directions[a * 3], directions[a * 3 + 1], directions[a * 3 + 2]);
                    Vector3f p1 = new Vector3f(directions[b * 3], directions[b * 3 + 1], directions[b * 3 + 2]);
                    Vector3f p3 = new Vector3f(directions[d * 3], directions[d * 3 + 1], directions[d * 3 + 2]);
                    boolean outside = new Vector3f(p1).sub(p0).cross(new Vector3f(p3).sub(p0)).dot(outward) > 0.0f;
                    quads[quad++] = a;
                    quads[quad++] = outside ? b : d;
                    quads[quad++] = c;
                    quads[quad++] = outside ? d : b;
                }
            }
        }
        return new Lump(directions, quads);
    }

    private static void addLump(BufferBuilder builder, AsteroidFields.Rock rock, Vector3d offset,
                                Quaternionf orientation, int detail) {
        Lump lump = LUMPS[detail];
        float[] radii = LUMP_RADII.computeIfAbsent(rock.id() * 4L + detail,
                ignored -> AsteroidFields.surface(rock, lump.directions()));
        TextureAtlasSprite sprite = sprite(rock.compositionData().body().getFirst().block().defaultBlockState());
        float[] us = {sprite.getU0(), sprite.getU1(), sprite.getU1(), sprite.getU0()};
        float[] vs = {sprite.getV0(), sprite.getV0(), sprite.getV1(), sprite.getV1()};
        Vector3f[] corners = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
        Vector3f normal = new Vector3f();
        float[] directions = lump.directions();
        int[] quads = lump.quads();
        for (int q = 0; q < quads.length; q += 4) {
            for (int k = 0; k < 4; k++) {
                int index = quads[q + k];
                corners[k].set(directions[index * 3], directions[index * 3 + 1], directions[index * 3 + 2])
                        .mul(radii[index]);
            }
            new Vector3f(corners[2]).sub(corners[0]).cross(new Vector3f(corners[3]).sub(corners[1]), normal);
            if (normal.lengthSquared() < 1.0e-12f) continue;
            normal.normalize();
            float shade = normal.x * normal.x * 0.6f + normal.z * normal.z * 0.8f
                    + normal.y * normal.y * (normal.y > 0.0f ? 1.0f : 0.5f);
            int color = (int) (Math.clamp(shade, 0.0f, 1.0f) * 255.0f);
            orientation.transform(normal);
            for (int k = 0; k < 4; k++) {
                Vector3f corner = orientation.transform(corners[k]);
                builder.addVertex((float) (offset.x + corner.x), (float) (offset.y + corner.y),
                                (float) (offset.z + corner.z))
                        .setColor(color, color, color, 255)
                        .setUv(us[k], vs[k])
                        .setLight(LightTexture.pack(0, 0))
                        .setNormal(normal.x, normal.y, normal.z);
            }
        }
    }

    private static final float[][] FACES = {
            {0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 1},
            {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0},
            {1, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0},
            {0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1, 1},
            {0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1},
            {1, 1, 1, 1, 0, 1, 1, 0, 0, 1, 1, 0}
    };
    private static TextureAtlasSprite sprite(BlockState state) {
        return Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(state);
    }

    private static Built buildMesh(AsteroidFields.Rock rock, int step, long token) {
        AsteroidFields.Volume snapshot = SNAPSHOTS.get(rock.id());
        AsteroidFields.Volume volume = snapshot != null ? downsample(snapshot, step) : AsteroidFields.build(rock, step);
        BlockState[] palette = volume.palette();
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[palette.length];
        for (int i = 1; i < palette.length; i++) sprites[i] = sprite(palette[i]);
        ByteBufferBuilder bytes = new ByteBufferBuilder(Math.max(4096, volume.solid() * 64));
        BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        int unit = volume.step();
        int light = LightTexture.pack(0, 0);
        int[][] neighbor = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        for (int ix = 0; ix < volume.sizeX(); ix++) {
            for (int iy = 0; iy < volume.sizeY(); iy++) {
                for (int iz = 0; iz < volume.sizeZ(); iz++) {
                    int material = volume.data()[volume.index(ix, iy, iz)];
                    if (material == 0) continue;
                    TextureAtlasSprite sprite = sprites[material];
                    float x0 = volume.minX() + ix * unit;
                    float y0 = volume.minY() + iy * unit;
                    float z0 = volume.minZ() + iz * unit;
                    for (int face = 0; face < 6; face++) {
                        int[] n = neighbor[face];
                        if (volume.at(ix + n[0], iy + n[1], iz + n[2]) != 0) continue;
                        float[] vertices = FACES[face];
                        int shade = (int) (SHADE[face] * 255.0f);
                        for (int v = 0; v < 4; v++) {
                            builder.addVertex(x0 + vertices[v * 3] * unit, y0 + vertices[v * 3 + 1] * unit,
                                            z0 + vertices[v * 3 + 2] * unit)
                                    .setColor(shade, shade, shade, 255)
                                    .setUv(v < 2 ? sprite.getU0() : sprite.getU1(),
                                            v == 0 || v == 3 ? sprite.getV0() : sprite.getV1())
                                    .setLight(light)
                                    .setNormal(n[0], n[1], n[2]);
                        }
                    }
                }
            }
        }
        return new Built(rock.id(), step, token, builder.build(), bytes);
    }

    private record LastReal(SpacePosition position, Quaternionf orientation, double gameTime, long revision,
                            Vector3d velocity) {}

    private static final Long2ObjectOpenHashMap<LastReal> LAST_REAL = new Long2ObjectOpenHashMap<>();

    private static void updateRealSet(ClientLevel level, SpacePosition origin, Vec3 cameraWorld) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        Plan current = plan;
        if (container == null || current == null) {
            REAL_SINCE.clear();
            LAST_REAL.clear();
            return;
        }
        LongOpenHashSet present = new LongOpenHashSet();
        for (CometView comet : comets) {
            long id = comet.rock().id();
            if (container.getSubLevel(AsteroidFields.uuid(AsteroidFields.COMET, id)) != null) {
                present.add(id);
                if (!REAL_SINCE.containsKey(id)) REAL_SINCE.put(id, clientTicks);
            }
        }
        LongOpenHashSet changed = modified;
        for (Visible visible : current.near()) {
            if (visible.distance() > 1200.0) continue;
            long id = visible.rock().id();
            var subLevel = container.getSubLevel(AsteroidFields.uuid(AsteroidFields.ASTEROID, id));
            if (subLevel != null) {
                present.add(id);
                if (!REAL_SINCE.containsKey(id)) REAL_SINCE.put(id, clientTicks);
                rememberReal(level, subLevel, visible, current, origin, cameraWorld);
                if (changed.contains(id) && realShown(id)
                        && clientTicks - SNAPSHOT_TICK.getOrDefault(id, Long.MIN_VALUE / 2) >= SNAPSHOT_INTERVAL) {
                    SNAPSHOT_TICK.put(id, clientTicks);
                    SNAPSHOTS.put(id, capture(container, subLevel, visible.rock()));
                    Mesh stale = MESHES.remove(id);
                    if (stale != null) stale.buffer.close();
                }
            }
        }
        REAL_SINCE.keySet().removeIf(id -> !present.contains(id));
        LAST_REAL.long2ObjectEntrySet().removeIf(entry -> !present.contains(entry.getLongKey())
                && entry.getValue().revision() < current.revision());
    }

    private static void rememberReal(ClientLevel level, dev.ryanhcode.sable.sublevel.SubLevel subLevel, Visible visible,
                                     Plan current, SpacePosition origin, Vec3 cameraWorld) {
        net.minecraft.core.BlockPos center = subLevel.getPlot().getCenterBlock().above(8);
        Vector3d world = subLevel.logicalPose().transformPosition(
                new Vector3d(center.getX(), center.getY(), center.getZ()), new Vector3d());
        Vector3d real = new Vector3d(world.x - cameraWorld.x, world.y - cameraWorld.y, world.z - cameraWorld.z);
        Vector3d expected = new Vector3d(visible.offset());
        Vector3d shift = new Vector3d();
        if (AsteroidFields.relative(origin, current.origin(), 1.0e6, shift)) expected.add(shift);
        if (visible.canonical()) expected.add(AsteroidFields.drift(visible.rock(), level.getGameTime(), new Vector3d()));
        if (visible.velocity() != null) expected.fma((level.getGameTime() - visible.poseTime()) / 20.0, visible.velocity());
        long id = visible.rock().id();
        if (real.distanceSquared(expected) < 16.0) {
            LAST_REAL.remove(id);
            return;
        }
        var orientation = subLevel.logicalPose().orientation();
        SpacePosition position = origin.add(new SpaceVec3(real.x, real.y, real.z));
        LastReal previous = LAST_REAL.get(id);
        Vector3d velocity = new Vector3d();
        if (previous != null && level.getGameTime() > previous.gameTime()) {
            Vector3d moved = new Vector3d();
            if (AsteroidFields.relative(previous.position(), position, 1.0e5, moved)) {
                moved.mul(20.0 / (level.getGameTime() - previous.gameTime()));
                velocity.set(previous.velocity()).mul(0.6).fma(0.4, moved);
            }
        } else if (previous != null) {
            velocity.set(previous.velocity());
        }
        LAST_REAL.put(id, new LastReal(position,
                new Quaternionf((float) orientation.x(), (float) orientation.y(), (float) orientation.z(),
                        (float) orientation.w()), level.getGameTime(), revision, velocity));
    }

    private static AsteroidFields.Volume capture(SubLevelContainer container, dev.ryanhcode.sable.sublevel.SubLevel subLevel,
                                                 AsteroidFields.Rock rock) {
        net.minecraft.core.BlockPos center = subLevel.getPlot().getCenterBlock().above(8);
        int half = (int) Math.ceil(rock.extent()) + 2;
        int size = half * 2;
        byte[] data = new byte[size * size * size];
        List<BlockState> palette = new ArrayList<>();
        palette.add(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        Map<BlockState, Integer> indices = new HashMap<>();
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        int solid = 0;
        for (int ix = 0; ix < size; ix++) {
            for (int iz = 0; iz < size; iz++) {
                int x = center.getX() - half + ix;
                int z = center.getZ() - half + iz;
                var chunk = container.getChunk(new net.minecraft.world.level.ChunkPos(x >> 4, z >> 4));
                if (chunk == null) continue;
                for (int iy = 0; iy < size; iy++) {
                    pos.set(x, center.getY() - half + iy, z);
                    BlockState state = chunk.getBlockState(pos);
                    if (state.isAir()) continue;
                    Integer index = indices.get(state);
                    if (index == null) {
                        if (palette.size() >= 127) continue;
                        palette.add(state);
                        index = palette.size() - 1;
                        indices.put(state, index);
                    }
                    data[(ix * size + iy) * size + iz] = (byte) (int) index;
                    solid++;
                }
            }
        }
        return new AsteroidFields.Volume(-half, -half, -half, size, size, size, 1, data,
                palette.toArray(BlockState[]::new), solid);
    }

    private static AsteroidFields.Volume downsample(AsteroidFields.Volume source, int step) {
        if (step <= 1) return source;
        int sizeX = (source.sizeX() + step - 1) / step;
        int sizeY = (source.sizeY() + step - 1) / step;
        int sizeZ = (source.sizeZ() + step - 1) / step;
        byte[] data = new byte[sizeX * sizeY * sizeZ];
        int solid = 0;
        int offset = step / 2;
        for (int ix = 0; ix < sizeX; ix++) {
            for (int iy = 0; iy < sizeY; iy++) {
                for (int iz = 0; iz < sizeZ; iz++) {
                    int value = source.at(ix * step + offset, iy * step + offset, iz * step + offset);
                    if (value == 0) continue;
                    data[(ix * sizeY + iy) * sizeZ + iz] = (byte) value;
                    solid++;
                }
            }
        }
        return new AsteroidFields.Volume(source.minX(), source.minY(), source.minZ(), sizeX, sizeY, sizeZ, step, data,
                source.palette(), solid);
    }

    private static boolean realShown(long id) {
        return REAL_SINCE.containsKey(id) && clientTicks - REAL_SINCE.get(id) >= REAL_DELAY_TICKS;
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SpaceConstants.isSpace(minecraft.level)) return;
        Plan current = plan;
        if (current == null || current.token() != sessionToken) return;
        acceptBuilt(current);
        requestMeshes(current);

        Camera camera = event.getCamera();
        SpacePosition cameraPosition = cameraPosition(camera);
        Vector3d shift = new Vector3d();
        if (!AsteroidFields.relative(cameraPosition, current.origin(), 1.0e6, shift)) return;

        RenderType renderType = RenderType.solid();
        renderType.setupRenderState();
        ShaderInstance shader = GameRenderer.getRendertypeSolidShader();
        if (shader == null) {
            renderType.clearRenderState();
            return;
        }
        if (shader.CHUNK_OFFSET != null) shader.CHUNK_OFFSET.set(0.0f, 0.0f, 0.0f);
        Matrix4f projection = event.getProjectionMatrix();
        Matrix4f view = event.getModelViewMatrix();
        Vec3 cameraWorld = camera.getPosition();
        Matrix4f model = new Matrix4f();

        if (current.id() != farPlanId) uploadFar(current);
        if (farBuffer != null && farOrigin != null) {
            Vector3d farShift = new Vector3d();
            if (AsteroidFields.relative(cameraPosition, farOrigin, 1.0e6, farShift)) {
                model.set(view).translate((float) farShift.x, (float) farShift.y, (float) farShift.z);
                farBuffer.bind();
                farBuffer.drawWithShader(model, projection, shader);
            }
        }

        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double ticks = minecraft.level.getGameTime() + partial;
        Vector3d drift = new Vector3d();
        Quaterniond spun = new Quaterniond();
        Quaternionf turned = new Quaternionf();
        for (Visible visible : current.near()) {
            long id = visible.rock().id();
            if (realShown(id)) continue;
            Mesh mesh = MESHES.get(id);
            if (mesh == null) continue;
            if (visible.canonical()) AsteroidFields.drift(visible.rock(), ticks, drift);
            else drift.zero();
            if (visible.velocity() != null) drift.fma((ticks - visible.poseTime()) / 20.0, visible.velocity());
            double x = visible.offset().x + shift.x + drift.x;
            double y = visible.offset().y + shift.y + drift.y;
            double z = visible.offset().z + shift.z + drift.z;
            Quaternionf base = visible.orientation();
            double poseTime = visible.poseTime();
            LastReal last = REAL_SINCE.containsKey(id) ? null : LAST_REAL.get(id);
            if (last != null && last.revision() >= current.revision()) {
                Vector3d seen = new Vector3d();
                if (!AsteroidFields.relative(cameraPosition, last.position(), 1.0e6, seen)) continue;
                seen.fma((ticks - last.gameTime()) / 20.0, last.velocity());
                x = seen.x;
                y = seen.y;
                z = seen.z;
                base = last.orientation();
                poseTime = last.gameTime();
            }
            double extent = visible.rock().extent();
            AABB box = new AABB(cameraWorld.x + x - extent, cameraWorld.y + y - extent, cameraWorld.z + z - extent,
                    cameraWorld.x + x + extent, cameraWorld.y + y + extent, cameraWorld.z + z + extent);
            if (!event.getFrustum().isVisible(box)) continue;
            AsteroidFields.spin(visible.rock(), false, ticks - poseTime,
                    new Quaterniond(base.x, base.y, base.z, base.w), spun);
            turned.set((float) spun.x, (float) spun.y, (float) spun.z, (float) spun.w);
            model.set(view).translate((float) x, (float) y, (float) z).rotate(turned);
            mesh.buffer.bind();
            mesh.buffer.drawWithShader(model, projection, shader);
        }
        double timeDays = (minecraft.level.getDayTime() + partial) / 24000.0;
        Vector3d cometOffset = new Vector3d();
        for (CometView comet : comets) {
            long id = comet.rock().id();
            if (REAL_SINCE.containsKey(id) && clientTicks - REAL_SINCE.get(id) >= REAL_DELAY_TICKS) continue;
            Mesh mesh = MESHES.get(id);
            if (mesh == null) continue;
            SpacePosition position = com.encdata.astronautics.space.CometManager.position(comet.body(), timeDays);
            if (position == null || !AsteroidFields.relative(cameraPosition, position, NEAR_RANGE * 2.0, cometOffset)) {
                continue;
            }
            AsteroidFields.spin(comet.rock(), true, ticks, new Quaterniond(), spun);
            turned.set((float) spun.x, (float) spun.y, (float) spun.z, (float) spun.w);
            model.set(view).translate((float) cometOffset.x, (float) cometOffset.y, (float) cometOffset.z)
                    .rotate(turned);
            mesh.buffer.bind();
            mesh.buffer.drawWithShader(model, projection, shader);
        }
        VertexBuffer.unbind();
        renderType.clearRenderState();
    }

    private static void uploadFar(Plan current) {
        if (farBuffer != null) {
            farBuffer.close();
            farBuffer = null;
        }
        farPlanId = current.id();
        farOrigin = current.origin();
        if (!current.farTaken().compareAndSet(false, true)) return;
        if (current.far() == null) {
            current.farBytes().close();
            return;
        }
        farBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        farBuffer.bind();
        farBuffer.upload(current.far());
        VertexBuffer.unbind();
        current.farBytes().close();
    }

    private static void acceptBuilt(Plan current) {
        int uploads = 0;
        Built built;
        while (uploads < UPLOADS_PER_FRAME && (built = BUILT.poll()) != null) {
            REQUESTED.remove(built.id() * 8 + built.step());
            if (built.token() != sessionToken || built.mesh() == null) {
                if (built.mesh() != null) built.mesh().close();
                built.bytes().close();
                continue;
            }
            VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            buffer.bind();
            buffer.upload(built.mesh());
            VertexBuffer.unbind();
            built.bytes().close();
            Mesh previous = MESHES.put(built.id(), new Mesh(built.step(), buffer));
            if (previous != null) previous.buffer.close();
            uploads++;
        }
        LongOpenHashSet wanted = new LongOpenHashSet();
        for (Visible visible : current.near()) wanted.add(visible.rock().id());
        for (CometView comet : comets) wanted.add(comet.rock().id());
        var iterator = MESHES.long2ObjectEntrySet().fastIterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!wanted.contains(entry.getLongKey())) {
                entry.getValue().buffer.close();
                iterator.remove();
            }
        }
    }

    private static void requestMeshes(Plan current) {
        long token = sessionToken;
        for (CometView comet : comets) request(comet.rock(), comet.step(), token);
        for (Visible visible : current.near()) request(visible.rock(), visible.step(), token);
    }

    private static void request(AsteroidFields.Rock rock, int step, long token) {
        long id = rock.id();
        Mesh mesh = MESHES.get(id);
        if (mesh != null && mesh.step == step) return;
        long key = id * 8 + step;
        if (!REQUESTED.add(key)) return;
        WORKER.execute(() -> {
            try {
                BUILT.add(buildMesh(rock, step, token));
            } catch (RuntimeException ignored) {
            }
        });
    }

    public static final class CometRenderer implements CelestialBodyRenderer {
        private static final ResourceLocation COMET_TYPE = ResourceLocation.fromNamespaceAndPath("astronautics", "comet");
        private static final ResourceLocation VOLUME_PIPELINE = ResourceLocation.fromNamespaceAndPath("astronautics", "comet");
        private static final int COMA_SEGMENTS = 20;
        private static final int MAX_VOLUMES = 4;
        private static final List<Volume> VOLUMES = new ArrayList<>();
        private static final Matrix4f PREVIOUS_VIEW_PROJECTION = new Matrix4f();
        private static final org.joml.Vector3d PREVIOUS_CAMERA = new org.joml.Vector3d();
        private static long frame;
        private static long renderedFrame = -2L;

        private record Volume(Vector3f center, float nucleus, Vector3f sun, float coma, Vector3f dust, float tail,
                              Vector3f bend, Vector3f spinAxis, float spinAngle, float spinRate, float activity,
                              float seed, float scale, float visibility, double priority) {}

        @Override
        public void render(CelestialBodyRenderContext context) {
            CelestialBodyData body = context.body();
            if (CometManager.isGone(body)) return;
            CometManager.CometData data = CometManager.data(body);
            SpaceVec3 position = context.position();
            SpaceVec3 observer = context.observerPosition();
            Vector3d head = new Vector3d(position.x() - observer.x(), position.y() - observer.y(), position.z() - observer.z());
            double distance = head.length();
            if (distance < 1.0e-3) return;
            double scale = context.renderScale();
            double activity = CometManager.activity(body, context.timeDays());
            Vector3d antiSun = new Vector3d(0.0, 1.0, 0.0);
            if (!context.suns().isEmpty()) {
                SpaceVec3 sun = context.suns().getFirst();
                antiSun.set(position.x() - sun.x(), position.y() - sun.y(), position.z() - sun.z());
                if (antiSun.lengthSquared() > 1.0e-9) antiSun.normalize();
            }
            double pixelBlocks = distance / Math.max(1.0f,
                    com.encdata.astronautics.client.CelestialBodyRenderer.PIXELS_PER_RADIAN);
            if (context.renderView() == CelestialBodyRenderContext.RenderView.NAVIGATION) {
                renderNavigation(context, data, head, scale, activity, pixelBlocks);
                return;
            }
            if (activity <= 0.005) return;
            Matrix4f matrix = context.poseStack().last().pose();
            Vector3f center = matrix.transformDirection(new Vector3f((float) head.x, (float) head.y, (float) head.z));
            Vector3f sunAxis = matrix.transformDirection(new Vector3f((float) antiSun.x, (float) antiSun.y,
                    (float) antiSun.z)).normalize();
            Vector3d motion = CometManager.orbitalDirection(body, context.timeDays());
            Vector3f trail = matrix.transformDirection(new Vector3f((float) -motion.x, (float) -motion.y,
                    (float) -motion.z)).normalize();
            float sweep = 0.45f + Math.max(0.0f, -trail.dot(sunAxis));
            Vector3f dust = new Vector3f(trail).mul(sweep).add(sunAxis);
            if (dust.lengthSquared() < 1.0e-6) dust.set(sunAxis);
            dust.normalize();
            Vector3f bend = new Vector3f(trail).sub(new Vector3f(dust).mul(trail.dot(dust)));
            if (bend.lengthSquared() < 1.0e-6) {
                bend.set(Math.abs(dust.y) < 0.9f ? 0.0f : 1.0f, Math.abs(dust.y) < 0.9f ? 1.0f : 0.0f, 0.0f);
                bend.sub(new Vector3f(dust).mul(bend.dot(dust)));
            }
            bend.normalize();
            float nucleus = (float) (data.nucleusRadius() * scale);
            float coma = (float) Math.max(data.comaRadius() * scale * (0.3 + 0.7 * activity), pixelBlocks * 4.0);
            float tail = (float) (data.tailLength() * scale * activity);
            double extent = tail * 1.05 + coma * 3.0;
            if (extent / distance * com.encdata.astronautics.client.CelestialBodyRenderer.PIXELS_PER_RADIAN < 1.0) return;
            Vector3f middle = new Vector3f(sunAxis).add(dust).mul(tail * 0.25f).add(center);
            Vector3f look = Minecraft.getInstance().gameRenderer.getMainCamera().getLookVector();
            if (middle.dot(look) < -extent) return;
            long seedSource = data.seed() != 0L ? data.seed() : body.id().hashCode();
            float seed = Math.floorMod(seedSource, 997L) + 0.5f;
            AsteroidFields.Rock rock = CometManager.nucleus(body);
            ClientLevel level = Minecraft.getInstance().level;
            double ticks = (level == null ? 0L : level.getGameTime())
                    + Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            Vector3d axis = AsteroidFields.spinAxis(rock, new Vector3d());
            Vector3f spinAxis = matrix.transformDirection(new Vector3f((float) axis.x, (float) axis.y, (float) axis.z))
                    .normalize();
            float spinAngle = (float) AsteroidFields.spinAngle(rock, true, ticks);
            float spinRate = (float) (Math.PI * 2.0 * 20.0 / AsteroidFields.spinPeriodTicks(rock, true));
            VOLUMES.add(new Volume(center, nucleus, sunAxis, coma, dust, tail, bend, spinAxis, spinAngle, spinRate,
                    (float) activity, seed, (float) scale, visibility(), coma / distance));
        }

        public static void beginFrame() {
            VOLUMES.clear();
            frame++;
        }

        public static void renderVolumes(Matrix4fc view, Matrix4fc projection) {
            if (VOLUMES.isEmpty()) return;
            var target = Minecraft.getInstance().getMainRenderTarget();
            if (target.width < 8 || target.height < 8) {
                VOLUMES.clear();
                return;
            }
            PostPipeline pipeline = VeilRenderSystem.renderer().getPostProcessingManager().getPipeline(VOLUME_PIPELINE);
            if (pipeline == null) {
                VOLUMES.clear();
                return;
            }
            VOLUMES.sort(Comparator.comparingDouble(Volume::priority).reversed());
            Matrix4f viewProjection = new Matrix4f(projection).mul(view);
            pipeline.getUniformSafe("CometInvViewProj").setMatrix(new Matrix4f(viewProjection).invert());
            net.minecraft.world.phys.Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            boolean continuous = renderedFrame == frame - 1L
                    && PREVIOUS_CAMERA.distanceSquared(camera.x, camera.y, camera.z) < 30.0 * 30.0;
            pipeline.getUniformSafe("CometPrevViewProj").setMatrix(continuous ? PREVIOUS_VIEW_PROJECTION : viewProjection);
            pipeline.getUniformSafe("CometHistory").setFloat(continuous ? 0.85f : 0.0f);
            pipeline.getUniformSafe("CometFrame").setFloat((float) (frame % 4096L));
            PREVIOUS_VIEW_PROJECTION.set(viewProjection);
            PREVIOUS_CAMERA.set(camera.x, camera.y, camera.z);
            renderedFrame = frame;
            ClientLevel level = Minecraft.getInstance().level;
            float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            long ticks = level == null ? 0L : level.getGameTime() % 1728000L;
            pipeline.getUniformSafe("CometTime").setFloat((ticks + partial) / 20.0f);
            for (int i = 0; i < MAX_VOLUMES; i++) {
                if (i < VOLUMES.size()) {
                    Volume volume = VOLUMES.get(i);
                    pipeline.getUniformSafe("CometCenter" + i).setVector(volume.center().x, volume.center().y,
                            volume.center().z, volume.nucleus());
                    pipeline.getUniformSafe("CometSun" + i).setVector(volume.sun().x, volume.sun().y,
                            volume.sun().z, volume.coma());
                    pipeline.getUniformSafe("CometTrail" + i).setVector(volume.dust().x, volume.dust().y,
                            volume.dust().z, volume.tail());
                    pipeline.getUniformSafe("CometBend" + i).setVector(volume.bend().x, volume.bend().y,
                            volume.bend().z, volume.spinRate());
                    pipeline.getUniformSafe("CometSpin" + i).setVector(volume.spinAxis().x, volume.spinAxis().y,
                            volume.spinAxis().z, volume.spinAngle());
                    pipeline.getUniformSafe("CometInfo" + i).setVector(volume.activity(), volume.seed(),
                            volume.scale(), volume.visibility());
                } else {
                    pipeline.getUniformSafe("CometInfo" + i).setVector(0.0f, 0.0f, 1.0f, 0.0f);
                }
            }
            VOLUMES.clear();
            VeilRenderSystem.renderer().getPostProcessingManager().runPipeline(pipeline);
            Minecraft.getInstance().getMainRenderTarget().bindWrite(false);
        }

        private static float visibility() {
            ClientLevel level = Minecraft.getInstance().level;
            if (level == null || SpaceConstants.isSpace(level)) return 1.0f;
            float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            return Math.clamp(1.25f - level.getSkyDarken(partial), 0.2f, 1.0f);
        }

        private static void renderNavigation(CelestialBodyRenderContext context, CometManager.CometData data,
                                             Vector3d head, double scale, double activity, double pixelBlocks) {
            double nucleus = Math.max(data.nucleusRadius() * scale, pixelBlocks * 1.6);
            double coma = Math.max(data.comaRadius() * scale * (0.15 + activity), pixelBlocks * 3.0);
            Matrix4f matrix = context.poseStack().last().pose();
            RenderType type = VeilRenderType.get(COMET_TYPE);
            if (type == null) return;
            VertexConsumer buffer = context.bufferSource().getBuffer(type);
            disk(buffer, matrix, head, coma, 0.55f, 0.8f, 1.0f, 0.3f + 0.35f * (float) activity);
            disk(buffer, matrix, head, nucleus, 1.0f, 0.97f, 0.9f, 0.9f);
        }

        @Override
        public boolean renderGlow(CelestialBodyRenderContext context) {
            return true;
        }

        private static void disk(VertexConsumer buffer, Matrix4f matrix, Vector3d center, double radius,
                                 float r, float g, float b, float alpha) {
            Vector3d view = new Vector3d(center).normalize();
            Vector3d right = new Vector3d(0.0, 1.0, 0.0).cross(view);
            if (right.lengthSquared() < 1.0e-9) right.set(1.0, 0.0, 0.0);
            right.normalize();
            Vector3d up = new Vector3d(view).cross(right).normalize();
            Vector3d p0 = new Vector3d();
            Vector3d p1 = new Vector3d();
            for (int i = 0; i < COMA_SEGMENTS; i++) {
                double a0 = Math.PI * 2.0 * i / COMA_SEGMENTS;
                double a1 = Math.PI * 2.0 * (i + 1) / COMA_SEGMENTS;
                point(p0, center, right, up, radius, a0);
                point(p1, center, right, up, radius, a1);
                quad(buffer, matrix, center, p0, p1, center, r, g, b, alpha, 0.0f, 0.0f, alpha);
            }
        }

        private static void point(Vector3d result, Vector3d center, Vector3d right, Vector3d up,
                                  double radius, double angle) {
            double rightScale = Math.cos(angle) * radius;
            double upScale = Math.sin(angle) * radius;
            result.set(center.x + right.x * rightScale + up.x * upScale,
                    center.y + right.y * rightScale + up.y * upScale,
                    center.z + right.z * rightScale + up.z * upScale);
        }

        private static void quad(VertexConsumer buffer, Matrix4f matrix, Vector3d p0, Vector3d p1, Vector3d p2,
                                 Vector3d p3, float r, float g, float b, float a0, float a1, float a2, float a3) {
            vertex(buffer, matrix, p0, r, g, b, a0);
            vertex(buffer, matrix, p1, r, g, b, a1);
            vertex(buffer, matrix, p2, r, g, b, a2);
            vertex(buffer, matrix, p3, r, g, b, a3);
            vertex(buffer, matrix, p3, r, g, b, a3);
            vertex(buffer, matrix, p2, r, g, b, a2);
            vertex(buffer, matrix, p1, r, g, b, a1);
            vertex(buffer, matrix, p0, r, g, b, a0);
        }

        private static void vertex(VertexConsumer buffer, Matrix4f matrix, Vector3d position,
                                   float r, float g, float b, float a) {
            buffer.addVertex(matrix, (float) position.x, (float) position.y, (float) position.z).setColor(r, g, b, a);
        }
    }
}
