package com.encdata.astronautics.space;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.encdata.astronautics.api.celestial.CelestialBodyType;
import com.encdata.astronautics.api.celestial.CelestialEnvironment;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class CometManager {
    public static final ResourceLocation TYPE_ID = ResourceLocation.fromNamespaceAndPath("astronautics", "comet");

    public record CometData(double nucleusRadius, double activeDistance, double tailLength, double comaRadius,
                            long seed, AsteroidFields.Composition composition) {
        public static final Codec<CometData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.DOUBLE.optionalFieldOf("nucleus_radius", 28.0).forGetter(CometData::nucleusRadius),
                Codec.DOUBLE.optionalFieldOf("active_distance", 700000.0).forGetter(CometData::activeDistance),
                Codec.DOUBLE.optionalFieldOf("tail_length", 24000.0).forGetter(CometData::tailLength),
                Codec.DOUBLE.optionalFieldOf("coma_radius", 900.0).forGetter(CometData::comaRadius),
                Codec.LONG.optionalFieldOf("seed", 0L).forGetter(CometData::seed),
                AsteroidFields.Composition.CODEC.fieldOf("composition").forGetter(CometData::composition)
        ).apply(instance, CometData::new));
    }

    public static final CelestialBodyType<CometData> TYPE = new CelestialBodyType<>() {
        @Override
        public Codec<CometData> dataCodec() {
            return CometData.CODEC;
        }

        @Override
        public CelestialEnvironment environment(CelestialBodyData body, CometData data) {
            return CelestialEnvironment.from(new PlanetEnvironmentData(false, 0.0, -200.0, 0.0, 1.0, false, "z"));
        }

        @Override
        public double atmosphericDensity(CelestialBodyData body, CometData data, double altitude) {
            return 0.0;
        }

        @Override
        public java.util.Optional<OrbitData> orbitPreview(CelestialBodyData body, CometData data) {
            return isVisitor(body) ? java.util.Optional.empty() : body.orbit();
        }

        @Override
        public String navigationLabelKey(CelestialBodyData body, CometData data, String defaultKind) {
            return "gui.astronautics.navigation.kind.comet";
        }
    };

    private static final Map<ResourceLocation, AsteroidFields.Rock> NUCLEI = new ConcurrentHashMap<>();

    private CometManager() {}

    public static boolean isVisitor(CelestialBodyData body) {
        String path = body.id().getPath();
        return path.startsWith("visitor_") || path.matches("comet_\\d+");
    }

    public static boolean isComet(CelestialBodyData body) {
        return TYPE_ID.equals(body.typeId());
    }

    public record Visitor(ResourceLocation star, CelestialBodyData body) {}

    private record Parent(SpacePosition position, double timeScale) {}

    private static volatile List<Visitor> visitors = List.of();
    private static volatile it.unimi.dsi.fastutil.longs.LongOpenHashSet gone =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private static volatile long revision;

    public static long revision() {
        return revision;
    }

    public static List<CelestialBodyData> comets() {
        List<CelestialBodyData> result = new ArrayList<>();
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            for (GalaxyData.StarData star : galaxy.stars()) {
                for (CelestialBodyData body : star.bodies()) {
                    if (isComet(body) && !isGone(body)) result.add(body);
                }
            }
        }
        for (Visitor visitor : visitors) {
            if (!isGone(visitor.body())) result.add(visitor.body());
        }
        return result;
    }

    public static List<CelestialBodyData> visitorsOf(ResourceLocation star) {
        List<CelestialBodyData> result = new ArrayList<>();
        for (Visitor visitor : visitors) {
            if (visitor.star().equals(star) && !isGone(visitor.body())) result.add(visitor.body());
        }
        return result;
    }

    public static List<CelestialBodyData> navigationBodies(GalaxyData.StarData star) {
        List<CelestialBodyData> result = new ArrayList<>();
        for (CelestialBodyData body : star.bodies()) {
            if (!isComet(body) || !isGone(body)) result.add(body);
        }
        result.addAll(visitorsOf(star.id()));
        return result;
    }

    public static boolean isGone(CelestialBodyData body) {
        return gone.contains(id(body));
    }

    public static void setGone(long[] ids) {
        gone = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(ids);
        revision++;
    }

    static void markGone(long id) {
        it.unimi.dsi.fastutil.longs.LongOpenHashSet next = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(gone);
        next.add(id);
        gone = next;
        revision++;
    }

    public static List<Visitor> visitors() {
        return visitors;
    }

    public static void setVisitors(List<Visitor> list) {
        visitors = List.copyOf(list);
        revision++;
    }

    public static List<String> encodeVisitors() {
        List<String> encoded = new ArrayList<>();
        for (Visitor visitor : visitors) encoded.add(encode(visitor));
        return encoded;
    }

    public static void acceptVisitors(List<String> encoded) {
        List<Visitor> decoded = new ArrayList<>();
        for (String json : encoded) {
            Visitor visitor = decode(json);
            if (visitor != null) decoded.add(visitor);
        }
        setVisitors(decoded);
    }

    private static String encode(Visitor visitor) {
        com.google.gson.JsonObject object = new com.google.gson.JsonObject();
        object.addProperty("star", visitor.star().toString());
        object.add("body", CelestialBodyData.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE,
                visitor.body()).getOrThrow());
        return object.toString();
    }

    private static Visitor decode(String json) {
        try {
            com.google.gson.JsonObject object = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            CelestialBodyData body = CelestialBodyData.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE,
                    object.get("body")).getOrThrow();
            data(body);
            return new Visitor(ResourceLocation.parse(object.get("star").getAsString()), body);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    public static CometData data(CelestialBodyData body) {
        return AstronauticsCelestialApi.decodeBodyTypeData(body, TYPE);
    }

    public static long id(CelestialBodyData body) {
        return AsteroidFields.mix(body.id().toString().hashCode() * 0x2545F4914F6CDD1DL ^ 0xC0FE7L);
    }

    private static volatile long cacheRevision = Long.MIN_VALUE;

    public static AsteroidFields.Rock nucleus(CelestialBodyData body) {
        long revision = SpaceCatalog.revision();
        if (revision != cacheRevision) {
            NUCLEI.clear();
            cacheRevision = revision;
        }
        return NUCLEI.computeIfAbsent(body.id(), ignored -> {
            CometData data = data(body);
            AsteroidFields.Settings settings = new AsteroidFields.Settings(body.id(), 0.0, 1.0, 1.0, 512, 0.0, 0.0,
                    data.nucleusRadius(), data.nucleusRadius(), 1.0, 0.0, data.nucleusRadius(), 0xD8E4EC,
                    List.of(data.composition()));
            AsteroidFields.Field field = new AsteroidFields.Field(body.id(), settings, id(body));
            long seed = data.seed() != 0L ? data.seed() : id(body);
            return new AsteroidFields.Rock(id(body), field, 0.0, 0.0, 0.0, data.nucleusRadius(),
                    1.0f, 0.78f, 0.66f, 0.0f, 0.0f, 0.0f, 1.0f, seed, 0);
        });
    }

    public static void clearCache() {
        NUCLEI.clear();
    }

    private static Parent parent(CelestialBodyData body) {
        ResourceLocation starId = null;
        for (Visitor visitor : visitors) {
            if (visitor.body().id().equals(body.id())) starId = visitor.star();
        }
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            for (GalaxyData.StarData star : galaxy.stars()) {
                boolean owns = starId != null ? star.id().equals(starId) : star.bodyIds().contains(body.id());
                if (!owns) continue;
                SpaceVec3 position = galaxy.position().add(star.position());
                return new Parent(SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                        position.x(), position.y(), position.z()), galaxy.timeScale());
            }
        }
        return null;
    }

    public static SpacePosition position(CelestialBodyData body, double timeDays) {
        Parent parent = parent(body);
        if (parent == null) return null;
        return parent.position().add(body.positionAt(timeDays * parent.timeScale()));
    }

    public static double activity(CelestialBodyData body, double timeDays) {
        Parent parent = parent(body);
        double scale = parent == null ? 1.0 : parent.timeScale();
        SpaceVec3 offset = body.positionAt(timeDays * scale);
        double distance = Math.sqrt(offset.x() * offset.x() + offset.y() * offset.y() + offset.z() * offset.z());
        double active = data(body).activeDistance();
        double t = Math.clamp(1.0 - distance / Math.max(1.0, active), 0.0, 1.0);
        return Math.sqrt(t);
    }

    public static Vector3d orbitalDirection(CelestialBodyData body, double timeDays) {
        Parent parent = parent(body);
        double scaled = timeDays * (parent == null ? 1.0 : parent.timeScale());
        SpaceVec3 before = body.positionAt(scaled - 1.0);
        SpaceVec3 after = body.positionAt(scaled + 1.0);
        Vector3d direction = new Vector3d(after.x() - before.x(), after.y() - before.y(), after.z() - before.z());
        return direction.lengthSquared() < 1.0e-12 ? new Vector3d(1.0, 0.0, 0.0) : direction.normalize();
    }

    private static double starDistance(CelestialBodyData body, double scaledDays) {
        SpaceVec3 offset = body.positionAt(scaledDays);
        return Math.sqrt(offset.x() * offset.x() + offset.y() * offset.y() + offset.z() * offset.z());
    }

    static void tick(ServerLevel level, long now) {
        List<CelestialBodyData> comets = comets();
        if (comets.isEmpty()) return;
        double timeDays = level.getDayTime() / 24000.0;
        double range = AsteroidManager.materializeRange();
        Vector3d delta = new Vector3d();
        for (CelestialBodyData body : comets) {
            SpacePosition position = position(body, timeDays);
            if (position == null) continue;
            AsteroidFields.Rock rock = nucleus(body);
            for (ServerPlayer player : level.players()) {
                if (player.isSpectator()) continue;
                if (!SpaceProjection.observerPosition(player).deltaWithin(position, range + rock.extent(), delta)) continue;
                AsteroidManager.ensureComet(level, body, rock, position, player.getUUID(), now);
                break;
            }
        }
    }

    private static final double VISITOR_SPAWN_RADIUS = 1600000.0;
    private static final double VISITOR_DESPAWN_RADIUS = 1700000.0;
    private static final String VISITOR_COMPOSITION = "{\"name\":\"cometary\",\"surface\":\"minecraft:packed_ice\","
            + "\"body\":[{\"block\":\"minecraft:packed_ice\",\"weight\":5},{\"block\":\"minecraft:snow_block\",\"weight\":2},"
            + "{\"block\":\"minecraft:blue_ice\",\"weight\":1},{\"block\":\"minecraft:deepslate\",\"weight\":1}],"
            + "\"core\":\"minecraft:deepslate\",\"core_fraction\":0.3}";

    public static void start(ServerLevel level) {
        setVisitors(VisitorData.get(level).decoded());
        setGone(AsteroidManager.goneIds(level));
    }

    static void tickVisitors(ServerLevel level, long now) {
        if (now % 1200 != 0) return;
        VisitorData data = VisitorData.get(level);
        double timeDays = level.getDayTime() / 24000.0;
        boolean changed = false;
        List<Visitor> kept = new ArrayList<>();
        for (Visitor visitor : visitors) {
            Parent parent = parent(visitor.body());
            double scaled = timeDays * (parent == null ? 1.0 : parent.timeScale());
            double distance = starDistance(visitor.body(), scaled);
            boolean leaving = starDistance(visitor.body(), scaled + 1000.0) > distance;
            if (parent == null || isGone(visitor.body()) || leaving && distance > VISITOR_DESPAWN_RADIUS) {
                AsteroidManager.dropComet(level, id(visitor.body()));
                changed = true;
                continue;
            }
            kept.add(visitor);
        }
        int limit = com.encdata.astronautics.config.AstronauticsServerConfig.INSTANCE.cometVisitorsMax.get();
        double days = com.encdata.astronautics.config.AstronauticsServerConfig.INSTANCE.cometVisitorDays.get();
        java.util.Random random = new java.util.Random();
        if (kept.size() < limit && days > 0.0 && random.nextDouble() < 1.0 / (days * 20.0)) {
            Visitor visitor = createVisitor(level, random);
            if (visitor != null) {
                kept.add(visitor);
                changed = true;
            }
        }
        if (!changed) return;
        setVisitors(kept);
        data.store(kept);
        AsteroidManager.markSyncDirty();
    }

    private static Visitor createVisitor(ServerLevel level, java.util.Random random) {
        GalaxyData galaxy = null;
        GalaxyData.StarData star = null;
        for (GalaxyData candidateGalaxy : SpaceCatalog.galaxies().values()) {
            for (GalaxyData.StarData candidate : candidateGalaxy.stars()) {
                if (star == null || candidate.bodyIds().size() > star.bodyIds().size()) {
                    star = candidate;
                    galaxy = candidateGalaxy;
                }
            }
        }
        if (star == null) return null;
        double timeDays = level.getDayTime() / 24000.0;
        double perihelion = 200000.0 + random.nextDouble() * 450000.0;
        double eccentricity = 0.93 + random.nextDouble() * 0.05;
        double axis = perihelion / (1.0 - eccentricity);
        double period = 365256.0 * Math.pow(axis / 420000.0, 1.5);
        double cosAnomaly = (1.0 - VISITOR_SPAWN_RADIUS / axis) / eccentricity;
        double eccentricAnomaly = -Math.acos(Math.clamp(cosAnomaly, -1.0, 1.0));
        double meanAnomaly = eccentricAnomaly - eccentricity * Math.sin(eccentricAnomaly);
        double scaledNow = timeDays * galaxy.timeScale();
        double phase = (scaledNow % period) / period * Math.PI * 2.0;
        OrbitData orbit = new OrbitData(axis, period, Math.toDegrees(meanAnomaly - phase),
                random.nextDouble() * 35.0, eccentricity, random.nextDouble() * 360.0, random.nextDouble() * 360.0);
        double radius = 24.0 + random.nextDouble() * 28.0;
        com.google.gson.JsonObject typeData = new com.google.gson.JsonObject();
        typeData.addProperty("nucleus_radius", radius);
        typeData.addProperty("active_distance", 720000.0);
        typeData.addProperty("tail_length", 18000.0 + random.nextDouble() * 18000.0);
        typeData.addProperty("coma_radius", 700.0 + random.nextDouble() * 600.0);
        typeData.addProperty("seed", random.nextLong());
        typeData.add("composition", com.google.gson.JsonParser.parseString(VISITOR_COMPOSITION));
        VisitorData data = VisitorData.get(level);
        int number = Math.max(1, data.next);
        while (true) {
            ResourceLocation candidate = ResourceLocation.fromNamespaceAndPath("astronautics", "comet_" + number);
            if (SpaceCatalog.body(candidate).isEmpty()
                    && visitors.stream().noneMatch(visitor -> visitor.body().id().equals(candidate))) break;
            number++;
        }
        data.next = number + 1;
        data.setDirty();
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("astronautics", "comet_" + number);
        CelestialBodyData body = new CelestialBodyData(id, "Comet " + number, "comet", typeData, SpaceVec3.ZERO,
                radius, 0.0, 1.0, java.util.Optional.of(orbit), java.util.Optional.empty(),
                new PlanetEnvironmentData(false, 0.0, -200.0, 0.0, 1.0, false, "z"),
                CelestialVisualData.defaults(), List.of());
        try {
            AstronauticsCelestialApi.validateBodyTypeData(body);
        } catch (RuntimeException ignored) {
            return null;
        }
        return new Visitor(star.id(), body);
    }

    static final class VisitorData extends net.minecraft.world.level.saveddata.SavedData {
        private static final Factory<VisitorData> FACTORY = new Factory<>(VisitorData::new, VisitorData::load);
        private final List<String> encoded = new ArrayList<>();
        private int next = 1;

        static VisitorData get(ServerLevel level) {
            ServerLevel space = level.getServer().getLevel(SpaceConstants.SPACE_LEVEL);
            return (space == null ? level : space).getDataStorage().computeIfAbsent(FACTORY, "astronautics_comets");
        }

        List<Visitor> decoded() {
            List<Visitor> result = new ArrayList<>();
            for (String json : encoded) {
                Visitor visitor = decode(json);
                if (visitor != null) result.add(visitor);
            }
            return result;
        }

        void store(List<Visitor> list) {
            encoded.clear();
            for (Visitor visitor : list) encoded.add(encode(visitor));
            setDirty();
        }

        @Override
        public net.minecraft.nbt.CompoundTag save(net.minecraft.nbt.CompoundTag tag,
                                                  net.minecraft.core.HolderLookup.Provider registries) {
            net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
            for (String json : encoded) list.add(net.minecraft.nbt.StringTag.valueOf(json));
            tag.put("visitors", list);
            tag.putInt("next", next);
            return tag;
        }

        private static VisitorData load(net.minecraft.nbt.CompoundTag tag,
                                        net.minecraft.core.HolderLookup.Provider registries) {
            VisitorData data = new VisitorData();
            net.minecraft.nbt.ListTag list = tag.getList("visitors", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) data.encoded.add(list.getString(i));
            data.next = Math.max(1, tag.getInt("next"));
            return data;
        }
    }

    static void drive(ServerSubLevel subLevel, RigidBodyHandle handle, double timeStep, double timeDays,
                      double ticks) {
        AsteroidManager.driveComet(subLevel, handle, timeDays, ticks);
    }

    private record Follow(UUID player, CelestialBodyData comet, int ticks) {}

    private static final List<Follow> FOLLOWS = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void matchVelocity(ServerPlayer player, CelestialBodyData comet) {
        FOLLOWS.removeIf(follow -> follow.player().equals(player.getUUID()));
        FOLLOWS.add(new Follow(player.getUUID(), comet, 4));
    }

    static void tickFollows(ServerLevel level) {
        if (FOLLOWS.isEmpty()) return;
        double timeDays = level.getDayTime() / 24000.0;
        for (Follow follow : FOLLOWS) {
            if (follow.ticks() > 1) {
                FOLLOWS.set(FOLLOWS.indexOf(follow), new Follow(follow.player(), follow.comet(), follow.ticks() - 1));
                continue;
            }
            FOLLOWS.remove(follow);
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(follow.player());
            if (player == null || player.level() != level) continue;
            Vector3d velocity = velocity(follow.comet(), timeDays);
            player.setDeltaMovement(velocity.x / 20.0, velocity.y / 20.0, velocity.z / 20.0);
            player.hurtMarked = true;
        }
    }

    public static Vector3d velocity(CelestialBodyData body, double timeDays) {
        double half = 0.5 / 1200.0;
        SpacePosition before = position(body, timeDays - half);
        SpacePosition after = position(body, timeDays + half);
        Vector3d result = new Vector3d();
        if (before == null || after == null || !before.deltaWithin(after, 1.0e5, result)) return new Vector3d();
        return result;
    }
}
