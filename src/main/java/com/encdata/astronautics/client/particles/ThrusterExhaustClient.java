package com.encdata.astronautics.client.particles;

import com.encdata.astronautics.network.ThrusterExhaustPayload;
import com.encdata.astronautics.registry.client.AstronauticsParticles;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;

public final class ThrusterExhaustClient {
    private static final double VIEW_DISTANCE = 150.0;
    private static final double PARTICLE_SPACING = 0.5;
    private static final double PARTICLE_VELOCITY = 4.0;
    private static final double PLUME_SPEED_MULTIPLIER = 0.144;
    private static final int MAX_PARTICLES_PER_TICK = 8;
    private static final int IMPACT_PARTICLE_INTERVAL = 3;
    private static final Map<ClientLevel, EmitterCache> EMITTERS = new WeakHashMap<>();

    private ThrusterExhaustClient() {}

    public static void emit(ThrusterExhaustPayload payload) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || Minecraft.getInstance().player == null || !(payload.power() > 0.0F)) return;

        BlockPos blockPos = payload.position();
        Direction facing = payload.facing();
        Vec3 direction = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        Vec3 exit = Vec3.atCenterOf(blockPos).add(direction.scale(0.58));
        SubLevel ship = Sable.HELPER.getContaining(level, blockPos);
        Vec3 worldExit = ship == null ? exit : Sable.HELPER.projectOutOfSubLevel(level, exit);
        Vec3 worldDirection = ship == null ? direction
                : Sable.HELPER.projectOutOfSubLevel(level, exit.add(direction)).subtract(worldExit).normalize();

        long gameTime = level.getGameTime();
        EmitterCache cache = EMITTERS.computeIfAbsent(level, ignored -> new EmitterCache());
        if (gameTime - cache.lastCleanupGameTime >= 100) {
            cache.emitters.values().removeIf(emitter -> emitter.lastGameTime + 100 < gameTime);
            cache.lastCleanupGameTime = gameTime;
        }
        EmitterState emitter = cache.emitters.computeIfAbsent(blockPos.immutable(), ignored -> new EmitterState());
        if (emitter.hasSample && emitter.lastGameTime == gameTime) return;

        UUID subLevelId = ship == null ? null : ship.getUniqueId();
        boolean hasPrevious = emitter.hasSample && emitter.lastGameTime + 1 == gameTime
                && Objects.equals(emitter.subLevelId, subLevelId);
        if (!hasPrevious) emitter.emissionCarry = 0.0;
        Vec3 previousPosition = hasPrevious ? emitter.worldPosition : worldExit;
        Vec3 previousDirection = hasPrevious ? emitter.worldDirection : worldDirection;
        Vec3 finiteDifferenceVelocity = hasPrevious ? worldExit.subtract(emitter.worldPosition) : Vec3.ZERO;
        Vec3 previousVelocity = hasPrevious ? emitter.nozzleVelocity : finiteDifferenceVelocity;
        Vec3 nozzleVelocity = ship == null ? Vec3.ZERO : Sable.HELPER.getVelocity(level, ship, exit).scale(0.05);

        emitter.worldPosition = worldExit;
        emitter.worldDirection = worldDirection;
        emitter.nozzleVelocity = nozzleVelocity;
        emitter.subLevelId = subLevelId;
        emitter.lastGameTime = gameTime;
        emitter.hasSample = true;

        double power = payload.power();
        double size = payload.size();
        double startupProgress = payload.startupProgress();
        double subLevelScale = ship == null ? 1.0 : ParticleScale.valid(ship.logicalPose().scale().x());
        double speedPerTick = PARTICLE_VELOCITY * power;
        double range = (16.0 + 26.0 * power) * Math.sqrt(size);
        RandomSource random = level.getRandom();
        var player = Minecraft.getInstance().player;
        Vec3 viewerPosition = player == null ? null : player.position();
        double density = speedPerTick / PARTICLE_SPACING
                * (0.7 + 0.3 * Math.clamp(startupProgress, 0.0, 1.0));
        double emission = density + emitter.emissionCarry;
        int particleCount = Math.min(MAX_PARTICLES_PER_TICK, (int) emission);
        emitter.emissionCarry = particleCount == MAX_PARTICLES_PER_TICK ? 0.0 : emission - particleCount;

        for (int i = 0; i < particleCount; i++) {
            double t = hasPrevious ? (i + 0.5) / particleCount : 1.0;
            Vec3 sampleDirection = slerp(previousDirection, worldDirection, t);
            Vec3 samplePosition = hasPrevious
                    ? hermite(previousPosition, previousVelocity, worldExit, nozzleVelocity, t)
                    : worldExit;
            Vec3 sampleVelocity = previousVelocity.lerp(nozzleVelocity, t);
            double ageOffset = 1.0 - t;
            samplePosition = samplePosition.add(sampleVelocity.scale(ageOffset))
                    .add(sampleDirection.scale(speedPerTick * PLUME_SPEED_MULTIPLIER * subLevelScale * ageOffset));
            Vec3 particleVelocity = sampleDirection.scale(speedPerTick);

            Vec3 spawnPosition = samplePosition;
            if (ship != null) {
                Vector3d localPosition = ship.logicalPose().transformPositionInverse(
                        new Vector3d(samplePosition.x, samplePosition.y, samplePosition.z));
                Vector3d localDirection = ship.logicalPose().transformNormalInverse(
                        new Vector3d(sampleDirection.x, sampleDirection.y, sampleDirection.z)).normalize();
                spawnPosition = new Vec3(localPosition.x, localPosition.y, localPosition.z);
                particleVelocity = new Vec3(localDirection.x, localDirection.y, localDirection.z)
                        .scale(speedPerTick);
            }
            spawn(level, viewerPosition, AstronauticsParticles.EXHAUST_PLUME.get(), 1.0F, (float) startupProgress,
                    spawnPosition, particleVelocity, samplePosition);
        }

        if (Math.floorMod(gameTime + blockPos.asLong(), IMPACT_PARTICLE_INTERVAL) != 0) return;
        BlockHitResult hit = level.clip(new ClipContext(worldExit,
                worldExit.add(worldDirection.scale(range)), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, net.minecraft.world.phys.shapes.CollisionContext.empty()));
        double hitDistance = hit.getLocation().distanceTo(worldExit);
        if (hit.getType() != HitResult.Type.BLOCK || hitDistance > range + 1.0e-4) return;

        double closeness = 1.0 - hitDistance / range;
        Vec3 normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
        Vec3 surfaceA = perpendicular(normal);
        Vec3 surfaceB = normal.cross(surfaceA);
        int spread = (int) Math.ceil((1 + 2 * size) * closeness * (0.5 + power));
        for (int i = 0; i < spread; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            Vec3 out = surfaceA.scale(Math.cos(angle)).add(surfaceB.scale(Math.sin(angle)));
            Vec3 at = hit.getLocation().add(normal.scale(0.4 + random.nextDouble() * 0.4))
                    .add(out.scale(random.nextDouble() * size));
            double speed = (0.25 + 0.45 * closeness) * (0.6 + power) * (0.7 + random.nextDouble() * 0.6);
            spawn(level, viewerPosition, AstronauticsParticles.EXHAUST_CLOUD.get(),
                    (float) (size * (0.9 + 0.8 * closeness)), 1.0F,
                    at, out.scale(speed).add(normal.scale(0.04)), at);
        }

        if (closeness > 0.6 && random.nextDouble() < power) {
            double angle = random.nextDouble() * Math.PI * 2;
            Vec3 out = surfaceA.scale(Math.cos(angle)).add(surfaceB.scale(Math.sin(angle)));
            Vec3 at = hit.getLocation().add(normal.scale(0.3));
            spawn(level, viewerPosition, AstronauticsParticles.EXHAUST_PLUME.get(), 1.0F, 1.0F,
                    at, out.scale(0.5 * speedPerTick), at);
        }
    }

    private static void spawn(ClientLevel level, Vec3 viewerPosition, ParticleType<ExhaustParticleOptions> type, float scale,
                              float startupProgress, Vec3 position, Vec3 velocity, Vec3 worldPosition) {
        if (viewerPosition != null && viewerPosition.distanceToSqr(worldPosition) > VIEW_DISTANCE * VIEW_DISTANCE) return;
        level.addParticle(new ExhaustParticleOptions(type, scale, startupProgress),
                position.x, position.y, position.z, velocity.x, velocity.y, velocity.z);
    }

    private static Vec3 hermite(Vec3 from, Vec3 fromVelocity, Vec3 to, Vec3 toVelocity, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return from.scale(2 * t3 - 3 * t2 + 1)
                .add(fromVelocity.scale(t3 - 2 * t2 + t))
                .add(to.scale(-2 * t3 + 3 * t2))
                .add(toVelocity.scale(t3 - t2));
    }

    private static Vec3 slerp(Vec3 from, Vec3 to, double t) {
        double dot = Math.clamp(from.dot(to), -1.0, 1.0);
        if (dot > 0.9995) return from.lerp(to, t).normalize();
        if (dot < -0.9995) {
            Vec3 axis = perpendicular(from);
            double angle = Math.PI * t;
            return from.scale(Math.cos(angle)).add(axis.scale(Math.sin(angle))).normalize();
        }
        double angle = Math.acos(dot);
        double denominator = Math.sin(angle);
        return from.scale(Math.sin((1.0 - t) * angle) / denominator)
                .add(to.scale(Math.sin(t * angle) / denominator)).normalize();
    }

    private static Vec3 perpendicular(Vec3 vector) {
        Vec3 axis = Math.abs(vector.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        return vector.cross(axis).normalize();
    }

    private static final class EmitterState {
        private Vec3 worldPosition;
        private Vec3 worldDirection;
        private Vec3 nozzleVelocity;
        private UUID subLevelId;
        private long lastGameTime;
        private double emissionCarry;
        private boolean hasSample;
    }

    private static final class EmitterCache {
        private final Map<BlockPos, EmitterState> emitters = new HashMap<>();
        private long lastCleanupGameTime;
    }
}
