package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.network.ReentryStateStore;
import com.encdata.astronautics.space.ReentryState;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceShipIntegration;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import foundry.veil.api.client.render.shader.program.ShaderProgram;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4d;
import org.joml.Vector3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class ReentryClientRenderer {
    private static final ResourceLocation PLASMA = ResourceLocation.fromNamespaceAndPath(
            Astronautics.MOD_ID, "reentry_plasma");
    private static final long HULL_REFRESH_TICKS = 40L;
    private static final double FULL_SPEED = 40.0;
    private static final double PLASMA_START_SPEED = 28.0;
    private static final double PLASMA_FULL_SPEED = 70.0;
    private static final float MIN_INTENSITY = 0.12f;
    private static final double STEP_HEIGHT = 3.0;
    private static final int FIRE_ROWS = 6;
    private static final int SHELL_SEGMENTS = 6;
    private static final int SPARKS_PER_BLOCK = 45;
    private static final int MAX_BURSTS = 8;
    private static final double SHAKE_DEGREES = 0.45;
    private static final int KIND_SHELL = 0, KIND_BOW = 1, KIND_FIRE = 2, KIND_EMBER = 3;
    private static final Map<ClientSubLevel, HullData> HULLS = new IdentityHashMap<>();
    private static final Map<ClientSubLevel, Effect> EFFECTS = new IdentityHashMap<>();

    private ReentryClientRenderer() {}

    public static void renderPlasma(Camera camera, MultiBufferSource.BufferSource buffers) {
        ClientSubLevelContainer container = camera.getEntity() != null
                && camera.getEntity().level() instanceof ClientLevel level
                && SpaceCatalog.isPlanetDimension(level.dimension()) ? SubLevelContainer.getContainer(level) : null;
        if (container == null) {
            HULLS.clear();
            EFFECTS.clear();
            return;
        }

        List<ClientSubLevel> ships = container.getAllSubLevels();
        Map<UUID, ReentryState> states = ReentryStateStore.states();
        HULLS.keySet().retainAll(ships);
        EFFECTS.keySet().retainAll(ships);
        RenderType type = VeilRenderType.get(PLASMA);
        if (type == null) return;

        Minecraft minecraft = Minecraft.getInstance();
        float partialTick = minecraft.getTimer().getGameTimeDeltaPartialTick(true);
        double time = (Math.floorMod(container.getLevel().getGameTime(), 12000L) + partialTick) / 20.0;
        VertexConsumer out = null;
        for (ClientSubLevel ship : ships) {
            if (ship.isRemoved() || !ship.isFinalized()) continue;
            Effect effect = updateEffect(ship, states.get(ship.getUniqueId()), time);
            if (effect == null) continue;
            Vec3 cameraPosition = camera.getPosition();
            Matrix4d transform = ship.renderPose(partialTick).bakeIntoMatrix(new Matrix4d())
                    .translateLocal(-cameraPosition.x, -cameraPosition.y, -cameraPosition.z);
            HullBounds bounds = effect.hull.bounds();
            Vector3d center = transform.transformPosition(bounds.center());
            if (!ReentryRenderLimits.withinRenderRange(Vec3.ZERO, new Vec3(center.x, center.y, center.z))) continue;
            if (out == null) out = buffers.getBuffer(type);
            new Painter(out, transform, effect, time, center.length()).paint();
        }
        if (out == null) return;
        ShaderProgram shader = VeilRenderSystem.setShader(PLASMA);
        if (shader != null) CelestialShaderUniforms.setFloat(shader, "Time", (float) time);
        buffers.endBatch(type);
    }

    private static Effect updateEffect(ClientSubLevel ship, ReentryState state, double time) {
        boolean active = state != null && state.active() && state.planetDimension();
        Effect effect = EFFECTS.get(ship);
        if (!active && effect == null) return null;
        var plot = ship.getPlot().getBoundingBox();
        if (plot.minX() > plot.maxX() || plot.minY() > plot.maxY() || plot.minZ() > plot.maxZ()) return null;
        List<HullFace> burned = effect == null || effect.mesh == null ? List.of() : burnedFaces(ship, effect);
        if (!burned.isEmpty()) HULLS.remove(ship);
        HullData hull = hullFor(ship, new HullBounds(plot.minX(), plot.minY(), plot.minZ(),
                plot.maxX() + 1.0, plot.maxY() + 1.0, plot.maxZ() + 1.0));
        if (effect == null) {
            effect = new Effect();
            effect.time = time;
            EFFECTS.put(ship, effect);
        }

        float target = active ? MIN_INTENSITY + (1.0f - MIN_INTENSITY)
                * (float) Math.min(1.0, state.speed() / FULL_SPEED) : 0.0f;
        double elapsed = Math.clamp(time - effect.time, 0.0, 0.25);
        effect.time = time;
        float plasma = active ? (float) Math.clamp((state.speed() - PLASMA_START_SPEED)
                / (PLASMA_FULL_SPEED - PLASMA_START_SPEED), 0.0, 1.0) : 0.0f;
        float blend = (float) (1.0 - Math.exp(-elapsed * 2.5));
        effect.intensity += (target - effect.intensity) * blend;
        effect.plasma += (plasma - effect.plasma) * blend;
        if (!active && effect.intensity < 0.02f) {
            EFFECTS.remove(ship);
            HULLS.remove(ship);
            return null;
        }

        Vector3d velocity = Sable.HELPER.getVelocity(ship.getLevel(), ship, hull.bounds().center(), new Vector3d());
        if (velocity.lengthSquared() < 1.0 && active) {
            velocity.set(state.velocity().x, state.velocity().y, state.velocity().z);
        }
        ship.logicalPose().orientation().transformInverse(velocity);
        if (velocity.lengthSquared() > 1.0e-6) velocity.normalize();
        else if (effect.mesh != null) velocity.set(effect.forward);
        else velocity.set(ship.logicalPose().orientation().transformInverse(new Vector3d(0.0, -1.0, 0.0)));
        if (effect.mesh == null || effect.hull != hull || effect.forward.dot(velocity) < 0.9995) {
            effect.hull = hull;
            effect.forward.set(velocity);
            effect.mesh = buildMesh(hull, velocity);
        }
        effect.sparks.removeIf(spark -> spark.birth() > time + 1.0 || time > spark.birth() + spark.travel() + spark.life());
        for (HullFace face : burned) addSparks(effect, face, time);
        return effect;
    }

    private static List<HullFace> burnedFaces(ClientSubLevel ship, Effect effect) {
        List<HullFace> burned = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (HullFace face : effect.hull.faces()) {
            Direction direction = face.direction();
            if (direction.getStepX() * effect.forward.x + direction.getStepY() * effect.forward.y
                    + direction.getStepZ() * effect.forward.z < 0.2) continue;
            pos.set(face.x(), face.y(), face.z());
            if (!ship.getLevel().getBlockState(pos).isAir() || !seen.add(pos.asLong())) continue;
            burned.add(face);
            if (burned.size() == MAX_BURSTS) break;
        }
        return burned;
    }

    private static void addSparks(Effect effect, HullFace face, double time) {
        Mesh mesh = effect.mesh;
        List<Wall> edges = mesh.walls().stream().filter(wall -> wall.limit() == Double.POSITIVE_INFINITY).toList();
        if (edges.isEmpty()) return;
        Flow flow = mesh.flow();
        double depth = flow.depth(face.x() + 0.5, face.y() + 0.5, face.z() + 0.5);
        double u = uOf(flow.axis(), face.x(), face.y(), face.z()) + 0.5 - flow.shearU() * depth;
        double v = vOf(flow.axis(), face.x(), face.y(), face.z()) + 0.5 - flow.shearV() * depth;
        for (int index = 0; index < SPARKS_PER_BLOCK; index++) {
            int seed = ++effect.sparkSeed * 31;
            Wall exit = null;
            double exitU = 0.0, exitV = 0.0, distance = Double.POSITIVE_INFINITY;
            for (int attempt = 0; attempt < 5; attempt++) {
                Wall wall = edges.get((int) (random(seed, attempt) * edges.size()));
                double along = random(seed, attempt + 5);
                double wallU = wall.a().u() + (wall.b().u() - wall.a().u()) * along + SIDE_U[wall.side()] * 0.2;
                double wallV = wall.a().v() + (wall.b().v() - wall.a().v()) * along + SIDE_V[wall.side()] * 0.2;
                double reach = Math.hypot(wallU - u, wallV - v);
                if (reach >= distance) continue;
                exit = wall;
                exitU = wallU;
                exitV = wallV;
                distance = reach;
            }
            effect.sparks.add(new Spark(time + random(seed, 11) * 0.35, distance / (14.0 + 30.0 * effect.intensity),
                    0.5 + random(seed, 12) * 0.6, depth - 0.8, u + random(seed, 13) - 0.5, v + random(seed, 14) - 0.5,
                    exit.a().front() - 0.3, exitU, exitV, exit.side(), seed));
        }
    }

    @SubscribeEvent
    public static void shakeCamera(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (EFFECTS.isEmpty() || minecraft.player == null || minecraft.isPaused()
                || event.getCamera().getEntity() != minecraft.player) return;
        if (!(SpaceShipIntegration.containing(minecraft.player) instanceof ClientSubLevel ship)) return;
        Effect effect = EFFECTS.get(ship);
        if (effect == null) return;
        double amount = SHAKE_DEGREES * effect.intensity * effect.intensity
                * minecraft.options.screenEffectScale().get();
        double time = effect.time;
        event.setPitch(event.getPitch() + (float) (amount * (Math.sin(time * 71.0) + Math.sin(time * 113.0)) * 0.5));
        event.setYaw(event.getYaw() + (float) (amount * (Math.sin(time * 83.0) + Math.sin(time * 97.0)) * 0.5));
        event.setRoll(event.getRoll() + (float) (amount * Math.sin(time * 59.0)));
    }

    private static HullData hullFor(ClientSubLevel ship, HullBounds bounds) {
        long tick = ship.getLevel().getGameTime();
        HullData cached = HULLS.get(ship);
        if (cached != null && cached.bounds().equals(bounds) && tick - cached.builtAt() < HULL_REFRESH_TICKS) {
            return cached;
        }
        HullData rebuilt = buildHull(ship, bounds, tick);
        HULLS.put(ship, rebuilt);
        return rebuilt;
    }

    private static HullData buildHull(ClientSubLevel ship, HullBounds bounds, long tick) {
        Set<Long> blocks = new HashSet<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minX = (int) bounds.minX();
        int minY = (int) bounds.minY();
        int minZ = (int) bounds.minZ();
        int maxX = (int) Math.ceil(bounds.maxX()) - 1;
        int maxY = (int) Math.ceil(bounds.maxY()) - 1;
        int maxZ = (int) Math.ceil(bounds.maxZ()) - 1;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    pos.set(x, y, z);
                    if (ship.getLevel().getBlockState(pos).isAir()) continue;
                    blocks.add(BlockPos.asLong(x, y, z));
                }
            }
        }

        int airMinX = minX - 1;
        int airMinY = minY - 1;
        int airMinZ = minZ - 1;
        int airMaxX = maxX + 1;
        int airMaxY = maxY + 1;
        int airMaxZ = maxZ + 1;
        int sizeY = airMaxY - airMinY + 1;
        int sizeZ = airMaxZ - airMinZ + 1;
        int volume = Math.multiplyExact(Math.multiplyExact(airMaxX - airMinX + 1, sizeY), sizeZ);
        BitSet exteriorAir = new BitSet(volume);
        int[] airToVisit = new int[volume];
        int airCount = 0;
        for (int x = airMinX; x <= airMaxX; x++) {
            for (int y = airMinY; y <= airMaxY; y++) {
                for (int z = airMinZ; z <= airMaxZ; z++) {
                    if (x != airMinX && x != airMaxX && y != airMinY && y != airMaxY
                            && z != airMinZ && z != airMaxZ) continue;
                    int index = voxelIndex(x, y, z, airMinX, airMinY, airMinZ, sizeY, sizeZ);
                    if (!blocks.contains(BlockPos.asLong(x, y, z)) && !exteriorAir.get(index)) {
                        exteriorAir.set(index);
                        airToVisit[airCount++] = index;
                    }
                }
            }
        }
        for (int head = 0; head < airCount; head++) {
            int index = airToVisit[head];
            int z = index % sizeZ + airMinZ;
            int yz = index / sizeZ;
            int y = yz % sizeY + airMinY;
            int x = yz / sizeY + airMinX;
            for (Direction direction : Direction.values()) {
                int nextX = x + direction.getStepX();
                int nextY = y + direction.getStepY();
                int nextZ = z + direction.getStepZ();
                if (nextX < airMinX || nextX > airMaxX || nextY < airMinY || nextY > airMaxY
                        || nextZ < airMinZ || nextZ > airMaxZ
                        || blocks.contains(BlockPos.asLong(nextX, nextY, nextZ))) continue;
                int nextIndex = voxelIndex(nextX, nextY, nextZ,
                        airMinX, airMinY, airMinZ, sizeY, sizeZ);
                if (exteriorAir.get(nextIndex)) continue;
                exteriorAir.set(nextIndex);
                airToVisit[airCount++] = nextIndex;
            }
        }

        List<HullFace> exposedFaces = new ArrayList<>();
        for (long blockKey : blocks) {
            BlockPos block = BlockPos.of(blockKey);
            for (Direction direction : Direction.values()) {
                int airX = block.getX() + direction.getStepX();
                int airY = block.getY() + direction.getStepY();
                int airZ = block.getZ() + direction.getStepZ();
                int airIndex = voxelIndex(airX, airY, airZ,
                        airMinX, airMinY, airMinZ, sizeY, sizeZ);
                if (!exteriorAir.get(airIndex)) continue;
                boolean flat = ship.getLevel().getBlockState(block)
                        .isFaceSturdy(ship.getLevel(), block, direction);
                exposedFaces.add(new HullFace(block.getX(), block.getY(), block.getZ(), direction, flat));
            }
        }
        return new HullData(bounds, tick, List.copyOf(exposedFaces));
    }

    private static int voxelIndex(int x, int y, int z, int minX, int minY, int minZ,
                                  int sizeY, int sizeZ) {
        return ((x - minX) * sizeY + y - minY) * sizeZ + z - minZ;
    }

    private static Mesh buildMesh(HullData hull, Vector3d forward) {
        Direction.Axis axis = Direction.getNearest(forward.x, forward.y, forward.z).getAxis();
        Direction bow = Direction.fromAxisAndDirection(axis, axis.choose(forward.x, forward.y, forward.z) > 0.0
                ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE);
        HullBounds bounds = hull.bounds();
        int sign = bow.getAxisDirection().getStep();
        double bowPlane = sign > 0 ? axis.choose(bounds.maxX(), bounds.maxY(), bounds.maxZ())
                : axis.choose(bounds.minX(), bounds.minY(), bounds.minZ());
        double run = Math.abs(axis.choose(forward.x, forward.y, forward.z));
        Vector3d trail = new Vector3d(forward).div(-run);
        Flow flow = new Flow(axis, sign, bowPlane, uOf(axis, trail.x, trail.y, trail.z),
                vOf(axis, trail.x, trail.y, trail.z));

        Map<Long, Double> fronts = new HashMap<>();
        double depth = 0.0;
        for (HullFace face : hull.faces()) {
            double i = flow.depth(face.x() + 0.5, face.y() + 0.5, face.z() + 0.5);
            fronts.merge(flow.cell(face, i), i - 0.5, Math::min);
            depth = Math.max(depth, i + 0.5);
        }

        double centerU = 0.0, centerV = 0.0;
        Map<Long, Integer> inset = new HashMap<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        for (long cell : fronts.keySet()) {
            int u = cellU(cell), v = cellV(cell);
            centerU += u + 0.5;
            centerV += v + 0.5;
            if (!fronts.containsKey(packCell(u + 1, v)) || !fronts.containsKey(packCell(u - 1, v))
                    || !fronts.containsKey(packCell(u, v + 1)) || !fronts.containsKey(packCell(u, v - 1))) {
                inset.put(cell, 1);
                queue.add(cell);
            }
        }
        centerU /= Math.max(1, fronts.size());
        centerV /= Math.max(1, fronts.size());
        while (!queue.isEmpty()) {
            long cell = queue.remove();
            int next = inset.get(cell) + 1;
            for (int side = 0; side < 4; side++) {
                long neighbor = packCell(cellU(cell) + SIDE_U[side], cellV(cell) + SIDE_V[side]);
                if (fronts.containsKey(neighbor) && inset.putIfAbsent(neighbor, next) == null) queue.add(neighbor);
            }
        }

        List<Cap> caps = new ArrayList<>(fronts.size());
        List<Wall> walls = new ArrayList<>();
        double radius = 1.0;
        for (Map.Entry<Long, Double> entry : fronts.entrySet()) {
            int u = cellU(entry.getKey()), v = cellV(entry.getKey());
            double front = entry.getValue();
            radius = Math.max(radius, Math.hypot(u + 0.5 - centerU, v + 0.5 - centerV));
            caps.add(new Cap(corner(fronts, inset, u, v, front), corner(fronts, inset, u + 1, v, front),
                    corner(fronts, inset, u + 1, v + 1, front), corner(fronts, inset, u, v + 1, front)));
            for (int side = 0; side < 4; side++) {
                int du = SIDE_U[side], dv = SIDE_V[side];
                Double neighbor = fronts.get(packCell(u + du, v + dv));
                if (neighbor != null && neighbor - front < STEP_HEIGHT) continue;
                int u0 = u + Math.max(du, 0), v0 = v + Math.max(dv, 0);
                Corner a = corner(fronts, inset, u0, v0, front);
                Corner b = corner(fronts, inset, u0 + Math.abs(dv), v0 + Math.abs(du), front);
                if (neighbor != null) {
                    a = new Corner(a.u(), a.v(), a.front(), du, dv, 0);
                    b = new Corner(b.u(), b.v(), b.front(), du, dv, 0);
                }
                walls.add(new Wall(a, b, side, neighbor == null ? Double.POSITIVE_INFINITY : neighbor));
            }
        }
        return new Mesh(flow, depth, centerU, centerV, radius, List.copyOf(caps), List.copyOf(walls),
                buildFire(hull, flow, fronts));
    }

    private static Corner corner(Map<Long, Double> fronts, Map<Long, Integer> inset, int u, int v, double cellFront) {
        double front = cellFront;
        int outU = 0, outV = 0, distance = Integer.MAX_VALUE;
        for (int du = -1; du <= 0; du++) {
            for (int dv = -1; dv <= 0; dv++) {
                long cell = packCell(u + du, v + dv);
                Double other = fronts.get(cell);
                if (other == null) {
                    outU += du * 2 + 1;
                    outV += dv * 2 + 1;
                    distance = 0;
                } else {
                    if (Math.abs(other - cellFront) < STEP_HEIGHT) front = Math.min(front, other);
                    distance = Math.min(distance, inset.get(cell));
                }
            }
        }
        return new Corner(u, v, front, Integer.signum(outU), Integer.signum(outV), distance);
    }

    private static List<FireQuad> buildFire(HullData hull, Flow flow, Map<Long, Double> fronts) {
        Map<FirePlane, Set<Long>> planes = new HashMap<>();
        for (HullFace face : hull.faces()) {
            Direction direction = face.direction();
            if (!face.flat() || direction.getAxis() == flow.axis()) continue;
            double depth = flow.depth(face.x() + 0.5, face.y() + 0.5, face.z() + 0.5);
            int row = (int) Math.round(depth - 0.5 - fronts.get(flow.cell(face, depth)));
            HullFace outside = new HullFace(face.x() + direction.getStepX(), face.y() + direction.getStepY(),
                    face.z() + direction.getStepZ(), direction, false);
            Double shelter = fronts.get(flow.cell(outside, depth));
            if (row >= FIRE_ROWS || shelter != null && shelter < depth) continue;
            Direction.Axis axis = direction.getAxis();
            int plane = axis.choose(face.x(), face.y(), face.z())
                    + (direction.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0);
            planes.computeIfAbsent(new FirePlane(direction, plane, row), ignored -> new HashSet<>())
                    .add(packCell((int) uOf(axis, face.x(), face.y(), face.z()),
                            (int) vOf(axis, face.x(), face.y(), face.z())));
        }
        List<FireQuad> quads = new ArrayList<>();
        for (Map.Entry<FirePlane, Set<Long>> entry : planes.entrySet()) {
            Set<Long> cells = entry.getValue();
            for (long first : new ArrayList<>(cells)) {
                if (!cells.remove(first)) continue;
                int u = cellU(first), v = cellV(first), width = 1, height = 1;
                while (cells.contains(packCell(u + width, v))) width++;
                boolean grow = true;
                while (grow) {
                    for (int du = 0; du < width && grow; du++) grow = cells.contains(packCell(u + du, v + height));
                    if (grow) height++;
                }
                for (int du = 0; du < width; du++)
                    for (int dv = 0; dv < height; dv++) cells.remove(packCell(u + du, v + dv));
                quads.add(new FireQuad(entry.getKey(), u, v, width, height));
            }
        }
        return List.copyOf(quads);
    }

    private static final int[] SIDE_U = {1, -1, 0, 0};
    private static final int[] SIDE_V = {0, 0, 1, -1};

    private static double uOf(Direction.Axis axis, double x, double y, double z) {
        return axis == Direction.Axis.X ? z : x;
    }

    private static double vOf(Direction.Axis axis, double x, double y, double z) {
        return axis == Direction.Axis.Y ? z : y;
    }

    private static long packCell(int u, int v) {
        return ((long) u << 32) | (v & 0xFFFF_FFFFL);
    }

    private static int cellU(long cell) {
        return (int) (cell >> 32);
    }

    private static int cellV(long cell) {
        return (int) cell;
    }

    private static double random(int seed, int salt) {
        return new SplittableRandom(seed * 31L + salt).nextDouble();
    }

    private static final class Effect {
        private final Vector3d forward = new Vector3d();
        private HullData hull;
        private Mesh mesh;
        private float intensity;
        private float plasma;
        private double time;
        private int sparkSeed;
        private final List<Spark> sparks = new ArrayList<>();
    }

    private static final class Painter {
        private final VertexConsumer out;
        private final Matrix4d transform;
        private final Mesh mesh;
        private final List<Spark> sparks;
        private final double time;
        private final double distance;
        private final float intensity;
        private final int plasma;
        private final double tail;
        private final Vector3d scratch = new Vector3d();
        private final Vector3d head = new Vector3d(), foot = new Vector3d(), side = new Vector3d();

        private Painter(VertexConsumer out, Matrix4d transform, Effect effect, double time, double distance) {
            this.out = out;
            this.transform = transform;
            this.mesh = effect.mesh;
            this.sparks = effect.sparks;
            this.time = time;
            this.distance = distance;
            this.intensity = effect.intensity;
            this.plasma = Math.round(effect.plasma * 63.0f) << 2;
            this.tail = effect.intensity * Math.min(72.0, 22.0 + mesh.radius() * 5.0);
        }

        private void paint() {
            blockFire();
            for (int layer = distance < 200.0 ? 2 : 0; layer >= 0; layer--) {
                for (Wall wall : mesh.walls()) shell(wall, layer);
            }
            for (int layer = 0; layer < 2; layer++) {
                for (Cap cap : mesh.caps()) {
                    capVertex(cap.a(), layer);
                    capVertex(cap.b(), layer);
                    capVertex(cap.c(), layer);
                    capVertex(cap.d(), layer);
                }
            }
            if (distance > 300.0) return;
            embers();
        }

        private void blockFire() {
            double clearance = 0.008 + distance * 0.0002;
            for (FireQuad quad : mesh.fire()) {
                Direction direction = quad.plane().direction();
                double fixed = quad.plane().coordinate() + direction.getAxisDirection().getStep() * clearance;
                fireVertex(quad, fixed, 0, 0);
                fireVertex(quad, fixed, quad.width(), 0);
                fireVertex(quad, fixed, quad.width(), quad.height());
                fireVertex(quad, fixed, 0, quad.height());
            }
        }

        private void fireVertex(FireQuad quad, double fixed, int du, int dv) {
            Direction.Axis axis = quad.plane().direction().getAxis();
            int u = quad.u() + du, v = quad.v() + dv;
            double x = axis == Direction.Axis.X ? fixed : u;
            double y = axis == Direction.Axis.Y ? fixed : v;
            double z = axis == Direction.Axis.X ? u : axis == Direction.Axis.Y ? v : fixed;
            boolean alongU = mesh.flow().axis() == (axis == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X);
            int across = alongU ? Math.floorMod(quad.v(), 1024) + dv : Math.floorMod(quad.u(), 1024) + du;
            double depth = mesh.flow().depth(x, y, z);
            transform.transformPosition(scratch.set(x, y, z));
            vertex(scratch.x, scratch.y, scratch.z, across + quad.plane().direction().ordinal() * 1100, (float) depth,
                    quad.plane().row() / (double) FIRE_ROWS, KIND_FIRE, 0.0, intensity);
        }

        private double lift(Corner corner) {
            return 0.35 + Math.min(corner.inset(), 4) * 0.35 * (0.4 + 0.6 * intensity);
        }

        private void capVertex(Corner corner, int layer) {
            double lift = lift(corner) + layer * (0.2 + Math.min(corner.inset(), 4) * 0.3) * intensity;
            double offset = 0.3 + layer * 0.3 * intensity;
            local(corner.front() - lift, corner.u() + corner.outU() * offset, corner.v() + corner.outV() * offset);
            vertex(scratch.x, scratch.y, scratch.z, Math.floorMod(corner.u(), 1024), Math.floorMod(corner.v(), 1024),
                    Math.min(corner.inset(), 4) / 4.0, KIND_BOW, layer, intensity);
        }

        private void shell(Wall wall, int layer) {
            double end = mesh.depth() + tail * (layer == 0 ? 1.0 : layer == 1 ? 0.65 : 0.35);
            double startA = wall.a().front() - lift(wall.a()), startB = wall.b().front() - lift(wall.b());
            double limit = Math.min(end, wall.limit());
            for (int segment = 0; segment < SHELL_SEGMENTS; segment++) {
                double from = segment / (double) SHELL_SEGMENTS, to = (segment + 1.0) / SHELL_SEGMENTS;
                from *= from;
                to *= to;
                shellVertex(wall.a(), wall, layer, startA + (limit - startA) * from, startA, end);
                shellVertex(wall.b(), wall, layer, startB + (limit - startB) * from, startB, end);
                shellVertex(wall.b(), wall, layer, startB + (limit - startB) * to, startB, end);
                shellVertex(wall.a(), wall, layer, startA + (limit - startA) * to, startA, end);
            }
        }

        private void shellVertex(Corner corner, Wall wall, int layer, double depth, double start, double end) {
            double offset = 0.3 + (1.0 - Math.exp(-(depth - start) / 3.0)) * (0.15 + 0.4 * (2 - layer)) * intensity;
            double behind = Math.max(0.0, depth - mesh.depth()) / Math.max(1.0, tail);
            double taper = 1.0 - 0.62 * behind;
            double u = mesh.centerU() + (corner.u() + corner.outU() * offset - mesh.centerU()) * taper;
            double v = mesh.centerV() + (corner.v() + corner.outV() * offset - mesh.centerV()) * taper;
            local(depth, u, v);
            int across = wall.side() < 2 ? corner.v() : corner.u();
            vertex(scratch.x, scratch.y, scratch.z, (float) depth,
                    Math.floorMod(across, 1024) + (wall.side() * 3 + layer) * 1024,
                    (depth - start) / (end - start), KIND_SHELL, layer / 2.0, intensity);
        }

        private void embers() {
            double wind = 18.0 + 50.0 * intensity;
            for (Spark spark : sparks) {
                double age = time - spark.birth(), total = spark.travel() + spark.life();
                if (age < 0.0 || age > total) continue;
                Vector3d from = position(spark, wind, Math.max(0.0, age - 0.025));
                Vector3d to = position(spark, wind, age);
                double width = (0.06 + 0.08 * random(spark.seed(), 15)) * (1.0 - 0.6 * age / total);
                ribbon(from.x - width * 2.0, from.y, from.z, to.x, to.y, to.z,
                        width, KIND_EMBER, age / total, random(spark.seed(), 16), 1.0);
            }
        }

        private static Vector3d position(Spark spark, double wind, double age) {
            if (age < spark.travel()) {
                double t = age / spark.travel();
                return new Vector3d(spark.depth() + (spark.exitDepth() - spark.depth()) * t,
                        spark.u() + (spark.exitU() - spark.u()) * t, spark.v() + (spark.exitV() - spark.v()) * t);
            }
            double flight = age - spark.travel();
            double spread = (2.0 + 12.0 * random(spark.seed(), 17)) * flight;
            double drift = (random(spark.seed(), 18) - 0.5) * 7.0 * flight;
            double outU = SIDE_U[spark.side()], outV = SIDE_V[spark.side()];
            return new Vector3d(spark.exitDepth() + blown(wind * (0.7 + 0.6 * random(spark.seed(), 19)), flight),
                    spark.exitU() + outU * spread + Math.abs(outV) * drift,
                    spark.exitV() + outV * spread + Math.abs(outU) * drift);
        }

        private static double blown(double wind, double age) {
            return wind * (age - (1.0 - Math.exp(-age * 7.0)) / 7.0);
        }

        private void ribbon(double from, double fromU, double fromV, double to, double toU, double toV,
                            double width, int kind, double progress, double detail, double strength) {
            local(from, fromU, fromV);
            head.set(scratch);
            local(to, toU, toV);
            foot.set(scratch);
            foot.sub(head, side);
            double nearest = Math.clamp(-head.dot(side) / Math.max(side.lengthSquared(), 1.0e-6), 0.0, 1.0);
            double near = head.lerp(foot, nearest, scratch).length();
            side.cross(head);
            if (near < 1.0 || side.lengthSquared() < 1.0e-6) return;
            side.normalize(Math.min(width, 0.005 * near));
            vertex(head.x - side.x, head.y - side.y, head.z - side.z, 0.0f, 0.0f, progress, kind, detail, strength);
            vertex(head.x + side.x, head.y + side.y, head.z + side.z, 0.0f, 1.0f, progress, kind, detail, strength);
            vertex(foot.x + side.x, foot.y + side.y, foot.z + side.z, 1.0f, 1.0f, progress, kind, detail, strength);
            vertex(foot.x - side.x, foot.y - side.y, foot.z - side.z, 1.0f, 0.0f, progress, kind, detail, strength);
        }

        private void local(double depth, double u, double v) {
            Flow flow = mesh.flow();
            double along = flow.bowPlane() - flow.sign() * depth;
            double a = u + flow.shearU() * depth, b = v + flow.shearV() * depth;
            switch (flow.axis()) {
                case X -> scratch.set(along, b, a);
                case Y -> scratch.set(a, along, b);
                case Z -> scratch.set(a, b, along);
            }
            transform.transformPosition(scratch);
        }

        private void vertex(double x, double y, double z, float u, float v,
                            double progress, int kind, double detail, double strength) {
            out.addVertex((float) x, (float) y, (float) z).setUv(u, v).setColor(channel(progress), kind | plasma,
                    channel(detail), channel(strength));
        }

        private static int channel(double value) {
            return (int) Math.round(Math.clamp(value, 0.0, 1.0) * 255.0);
        }
    }

    private record HullBounds(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        Vector3d center() {
            return new Vector3d((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5);
        }
    }
    private record HullFace(int x, int y, int z, Direction direction, boolean flat) {}
    private record HullData(HullBounds bounds, long builtAt, List<HullFace> faces) {}
    private record Flow(Direction.Axis axis, int sign, double bowPlane, double shearU, double shearV) {
        double depth(double x, double y, double z) {
            return (bowPlane - axis.choose(x, y, z)) * sign;
        }

        long cell(HullFace face, double depth) {
            double u = uOf(axis, face.x(), face.y(), face.z()) + 0.5 - shearU * depth;
            double v = vOf(axis, face.x(), face.y(), face.z()) + 0.5 - shearV * depth;
            return packCell((int) Math.floor(u), (int) Math.floor(v));
        }
    }
    private record Corner(int u, int v, double front, int outU, int outV, int inset) {}
    private record Cap(Corner a, Corner b, Corner c, Corner d) {}
    private record Wall(Corner a, Corner b, int side, double limit) {}
    private record Spark(double birth, double travel, double life, double depth, double u, double v,
                         double exitDepth, double exitU, double exitV, int side, int seed) {}
    private record FirePlane(Direction direction, int coordinate, int row) {}
    private record FireQuad(FirePlane plane, int u, int v, int width, int height) {}
    private record Mesh(Flow flow, double depth, double centerU, double centerV, double radius,
                        List<Cap> caps, List<Wall> walls, List<FireQuad> fire) {}
}
