package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import dev.ryanhcode.sable.sublevel.SubLevel;
import org.joml.Vector3d;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.UUID;

public final class AsteroidFields extends SimpleJsonResourceReloadListener {
    private static final Gson GSON = new Gson();
    public static final AsteroidFields INSTANCE = new AsteroidFields();

    public record Weighted(Block block, int weight) {
        static final Codec<Weighted> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BuiltInRegistries.BLOCK.byNameCodec().fieldOf("block").forGetter(Weighted::block),
                Codec.INT.optionalFieldOf("weight", 1).forGetter(Weighted::weight)
        ).apply(instance, Weighted::new));
    }

    public record Ore(Block block, double chance) {
        static final Codec<Ore> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BuiltInRegistries.BLOCK.byNameCodec().fieldOf("block").forGetter(Ore::block),
                Codec.DOUBLE.fieldOf("chance").forGetter(Ore::chance)
        ).apply(instance, Ore::new));
    }

    public record Composition(String name, int weight, Optional<Block> surface, List<Weighted> body,
                              Optional<Block> core, double coreFraction, List<Ore> ores) {
        static final Codec<Composition> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("name").forGetter(Composition::name),
                Codec.INT.optionalFieldOf("weight", 1).forGetter(Composition::weight),
                BuiltInRegistries.BLOCK.byNameCodec().optionalFieldOf("surface").forGetter(Composition::surface),
                Weighted.CODEC.listOf().fieldOf("body").forGetter(Composition::body),
                BuiltInRegistries.BLOCK.byNameCodec().optionalFieldOf("core").forGetter(Composition::core),
                Codec.DOUBLE.optionalFieldOf("core_fraction", 0.4).forGetter(Composition::coreFraction),
                Ore.CODEC.listOf().optionalFieldOf("ores", List.of()).forGetter(Composition::ores)
        ).apply(instance, Composition::new));
    }

    public record Settings(ResourceLocation center, double innerRadius, double outerRadius, double thickness,
                           int cellSize, double density, double clumping, double minRadius, double maxRadius,
                           double sizePower, double giantChance, double giantMaxRadius, int color,
                           List<Composition> compositions) {
        static final Codec<Settings> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ResourceLocation.CODEC.fieldOf("center").forGetter(Settings::center),
                Codec.DOUBLE.fieldOf("inner_radius").forGetter(Settings::innerRadius),
                Codec.DOUBLE.fieldOf("outer_radius").forGetter(Settings::outerRadius),
                Codec.DOUBLE.fieldOf("thickness").forGetter(Settings::thickness),
                Codec.INT.optionalFieldOf("cell_size", 512).forGetter(Settings::cellSize),
                Codec.DOUBLE.fieldOf("density").forGetter(Settings::density),
                Codec.DOUBLE.optionalFieldOf("clumping", 0.5).forGetter(Settings::clumping),
                Codec.DOUBLE.optionalFieldOf("min_radius", 3.0).forGetter(Settings::minRadius),
                Codec.DOUBLE.optionalFieldOf("max_radius", 24.0).forGetter(Settings::maxRadius),
                Codec.DOUBLE.optionalFieldOf("size_power", 2.0).forGetter(Settings::sizePower),
                Codec.DOUBLE.optionalFieldOf("giant_chance", 0.0).forGetter(Settings::giantChance),
                Codec.DOUBLE.optionalFieldOf("giant_max_radius", 32.0).forGetter(Settings::giantMaxRadius),
                Codec.INT.optionalFieldOf("color", 0x7A7068).forGetter(Settings::color),
                Composition.CODEC.listOf().fieldOf("compositions").forGetter(Settings::compositions)
        ).apply(instance, Settings::new));
    }

    public record Field(ResourceLocation id, Settings settings, long salt) {
        public double cellSize() {
            return Math.max(64, settings.cellSize());
        }

        public double reach() {
            return settings.giantMaxRadius() * 1.4 + 4.0;
        }
    }

    public record Rock(long id, Field field, double x, double y, double z, double radius,
                       float ax, float ay, float az, float qx, float qy, float qz, float qw,
                       long shapeSeed, int composition) {
        public double extent() {
            return radius * Math.max(ax, Math.max(ay, az)) * 1.32 + 2.0;
        }

        public Composition compositionData() {
            return field.settings().compositions().get(composition);
        }
    }

    private static volatile List<Field> fields = List.of();
    private static volatile Map<ResourceLocation, String> sources = Map.of();
    private static volatile long seed;

    private AsteroidFields() {
        super(GSON, "astronautics/asteroid_field");
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, String> loaded = new LinkedHashMap<>();
        files.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            try {
                decode(entry.getKey(), entry.getValue());
                loaded.put(entry.getKey(), entry.getValue().toString());
            } catch (RuntimeException ignored) {
            }
        });
        replace(loaded);
        Astronautics.syncAsteroidsToPlayers();
    }

    @Override
    public String getName() {
        return "Astronautics asteroid fields";
    }

    public static void replace(Map<ResourceLocation, String> definitions) {
        List<Field> decoded = new ArrayList<>();
        for (Map.Entry<ResourceLocation, String> entry : definitions.entrySet()) {
            try {
                decoded.add(decode(entry.getKey(), JsonParser.parseString(entry.getValue())));
            } catch (RuntimeException ignored) {
            }
        }
        decoded.sort(Comparator.comparing(field -> field.id().toString()));
        sources = Map.copyOf(definitions);
        fields = List.copyOf(decoded);
    }

    private static Field decode(ResourceLocation id, JsonElement json) {
        Settings settings = Settings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(IllegalArgumentException::new);
        if (settings.compositions().isEmpty()) throw new IllegalArgumentException();
        if (settings.outerRadius() <= settings.innerRadius()) throw new IllegalArgumentException();
        return new Field(id, settings, AsteroidFields.mix(id.toString().hashCode() * 0x9E3779B97F4A7C15L));
    }

    public static List<Field> fields() {
        return fields;
    }

    public static Map<ResourceLocation, String> sources() {
        return sources;
    }

    public static long seed() {
        return seed;
    }

    public static void setSeed(long worldSeed) {
        seed = AsteroidFields.mix(worldSeed ^ 0x51A7E01DL);
    }

    public static void setSyncedSeed(long syncedSeed) {
        seed = syncedSeed;
    }

    public static Optional<SpacePosition> center(Field field) {
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            for (GalaxyData.StarData star : galaxy.stars()) {
                if (!star.id().equals(field.settings().center())) continue;
                SpaceVec3 position = galaxy.position().add(star.position());
                return Optional.of(SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                        position.x(), position.y(), position.z()));
            }
        }
        return Optional.empty();
    }

    public static double profile(Field field, double x, double y, double z) {
        Settings settings = field.settings();
        double radial = Math.sqrt(x * x + z * z);
        double width = settings.outerRadius() - settings.innerRadius();
        double edge = Math.max(1.0, width * 0.18);
        double inner = smooth((radial - settings.innerRadius()) / edge);
        double outer = smooth((settings.outerRadius() - radial) / edge);
        double vertical = y / Math.max(1.0, settings.thickness());
        return inner * outer * Math.exp(-vertical * vertical * 2.0);
    }

    public static boolean near(Field field, double x, double y, double z, double margin) {
        Settings settings = field.settings();
        double radial = Math.sqrt(x * x + z * z);
        return radial > settings.innerRadius() - margin && radial < settings.outerRadius() + margin
                && Math.abs(y) < settings.thickness() * 2.5 + margin;
    }

    private static double smooth(double value) {
        double t = Math.clamp(value, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    public static void rocksInCell(Field field, int cx, int cy, int cz, List<Rock> out) {
        Settings settings = field.settings();
        double size = field.cellSize();
        double centerX = (cx + 0.5) * size;
        double centerY = (cy + 0.5) * size;
        double centerZ = (cz + 0.5) * size;
        double profile = profile(field, centerX, centerY, centerZ);
        if (profile < 0.002) return;

        long cellSeed = AsteroidFields.hash(seed ^ field.salt(), cx, cy, cz);
        double clump = AsteroidFields.valueNoise(seed ^ field.salt() ^ 0x5EEDL, cx * 0.23, cy * 0.23, cz * 0.23);
        double clumping = Math.clamp(settings.clumping(), 0.0, 1.0);
        double modulation = (1.0 - clumping) + clumping * 3.2 * clump * clump * clump;
        double expected = settings.density() * profile * modulation;
        SplittableRandom random = new SplittableRandom(cellSeed);
        int count = poisson(random, expected);
        int start = out.size();
        for (int index = 0; index < count; index++) {
            Rock rock = createRock(field, random, cellSeed, index, cx, cy, cz, size, out, start);
            if (rock != null) out.add(rock);
        }
    }

    private static Rock createRock(Field field, SplittableRandom random, long cellSeed, int index,
                                   int cx, int cy, int cz, double size, List<Rock> existing, int start) {
        Settings settings = field.settings();
        double radius;
        if (random.nextDouble() < settings.giantChance()) {
            radius = settings.maxRadius() + random.nextDouble()
                    * Math.max(0.0, settings.giantMaxRadius() - settings.maxRadius());
        } else {
            double minimum = Math.max(1.5, settings.minRadius());
            double maximum = Math.max(minimum, settings.maxRadius());
            double power = Math.max(0.2, settings.sizePower());
            double tail = Math.pow(minimum / maximum, power);
            radius = minimum / Math.pow(1.0 - random.nextDouble() * (1.0 - tail), 1.0 / power);
        }
        float[] axes = {1.0f, (float) (0.55 + random.nextDouble() * 0.45), (float) (0.5 + random.nextDouble() * 0.5)};
        for (int i = 2; i > 0; i--) {
            int j = random.nextInt(i + 1);
            float swap = axes[i];
            axes[i] = axes[j];
            axes[j] = swap;
        }
        double u1 = random.nextDouble();
        double u2 = random.nextDouble() * Math.PI * 2.0;
        double u3 = random.nextDouble() * Math.PI * 2.0;
        float qx = (float) (Math.sqrt(1.0 - u1) * Math.sin(u2));
        float qy = (float) (Math.sqrt(1.0 - u1) * Math.cos(u2));
        float qz = (float) (Math.sqrt(u1) * Math.sin(u3));
        float qw = (float) (Math.sqrt(u1) * Math.cos(u3));
        long shapeSeed = random.nextLong();
        int composition = pickComposition(settings.compositions(), random);
        long id = AsteroidFields.mix(cellSeed + index * 0x632BE59BD9B4E019L);

        double extent = radius * 1.32 + 2.0;
        double margin = Math.min(extent, size * 0.5);
        double span = Math.max(0.0, size - margin * 2.0);
        for (int attempt = 0; attempt < 4; attempt++) {
            double x = cx * size + margin + random.nextDouble() * span;
            double y = cy * size + margin + random.nextDouble() * span;
            double z = cz * size + margin + random.nextDouble() * span;
            boolean free = true;
            for (int i = start; i < existing.size(); i++) {
                Rock other = existing.get(i);
                double dx = other.x() - x;
                double dy = other.y() - y;
                double dz = other.z() - z;
                double gap = other.extent() + extent + 4.0;
                if (dx * dx + dy * dy + dz * dz < gap * gap) {
                    free = false;
                    break;
                }
            }
            if (free) {
                return new Rock(id, field, x, y, z, radius, axes[0], axes[1], axes[2], qx, qy, qz, qw,
                        shapeSeed, composition);
            }
        }
        return null;
    }

    private static int pickComposition(List<Composition> compositions, SplittableRandom random) {
        int total = 0;
        for (Composition composition : compositions) total += Math.max(0, composition.weight());
        if (total <= 0) return 0;
        int roll = random.nextInt(total);
        for (int i = 0; i < compositions.size(); i++) {
            roll -= Math.max(0, compositions.get(i).weight());
            if (roll < 0) return i;
        }
        return compositions.size() - 1;
    }

    private static int poisson(SplittableRandom random, double mean) {
        if (mean <= 0.0) return 0;
        double limit = Math.exp(-Math.min(mean, 30.0));
        double product = random.nextDouble();
        int count = 0;
        while (product > limit && count < 40) {
            product *= random.nextDouble();
            count++;
        }
        return count;
    }

    public static Optional<Rock> rockById(long id, int cx, int cy, int cz, Field field) {
        List<Rock> rocks = new ArrayList<>();
        rocksInCell(field, cx, cy, cz, rocks);
        for (Rock rock : rocks) {
            if (rock.id() == id) return Optional.of(rock);
        }
        return Optional.empty();
    }

    public record Moved(long id, SpacePosition position, double qx, double qy, double qz, double qw, long time,
                        ResourceLocation field, int cx, int cy, int cz, double vx, double vy, double vz) {}

    public static int[] homeCell(Rock rock) {
        double size = rock.field().cellSize();
        int bx = (int) Math.floor(rock.x() / size);
        int by = (int) Math.floor(rock.y() / size);
        int bz = (int) Math.floor(rock.z() / size);
        List<Rock> rocks = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    rocks.clear();
                    rocksInCell(rock.field(), bx + dx, by + dy, bz + dz, rocks);
                    for (Rock other : rocks) {
                        if (other.id() == rock.id()) return new int[]{bx + dx, by + dy, bz + dz};
                    }
                }
            }
        }
        return null;
    }

    public static Rock movedRock(long id, ResourceLocation fieldId, int cx, int cy, int cz) {
        for (Field field : fields()) {
            if (field.id().equals(fieldId)) return rockById(id, cx, cy, cz, field).orElse(null);
        }
        return null;
    }

    public static double spinPeriodTicks(Rock rock, boolean comet) {
        SplittableRandom random = new SplittableRandom(rock.id() ^ 0x51A1E5L);
        double h = random.nextDouble();
        boolean fast = random.nextDouble() < (comet ? 0.25 : 0.2);
        double seconds;
        if (comet) seconds = fast ? 90.0 + 60.0 * h : 240.0 + 240.0 * h;
        else seconds = fast ? (6.0 + 0.8 * rock.radius()) * (0.8 + 0.4 * h)
                : (60.0 + 25.0 * rock.radius()) * (0.6 + 0.8 * h);
        return seconds * 20.0;
    }

    public static org.joml.Vector3d spinAxis(Rock rock, org.joml.Vector3d dest) {
        SplittableRandom random = new SplittableRandom(rock.id() ^ 0x5B1AE5L);
        double u = random.nextDouble() * 2.0 - 1.0;
        double angle = random.nextDouble() * Math.PI * 2.0;
        double planar = Math.sqrt(1.0 - u * u);
        return dest.set(planar * Math.cos(angle), u, planar * Math.sin(angle));
    }

    public static double spinAngle(Rock rock, boolean comet, double ticks) {
        double turns = ticks / spinPeriodTicks(rock, comet);
        return (turns - Math.floor(turns)) * Math.PI * 2.0;
    }

    public static org.joml.Quaterniond spin(Rock rock, boolean comet, double ticks, org.joml.Quaterniondc base,
                                            org.joml.Quaterniond dest) {
        org.joml.Vector3d axis = spinAxis(rock, new org.joml.Vector3d());
        return dest.identity().rotateAxis(spinAngle(rock, comet, ticks), axis.x, axis.y, axis.z).mul(base);
    }

    public static org.joml.Vector3d spinVelocity(Rock rock, boolean comet, org.joml.Vector3d dest) {
        return spinAxis(rock, dest).mul(Math.PI * 2.0 * 20.0 / spinPeriodTicks(rock, comet));
    }

    public static org.joml.Vector3d drift(Rock rock, double ticks, org.joml.Vector3d dest) {
        return driftAt(rock, ticks, dest, false);
    }

    public static org.joml.Vector3d driftVelocity(Rock rock, double ticks, org.joml.Vector3d dest) {
        return driftAt(rock, ticks, dest, true);
    }

    private static org.joml.Vector3d driftAt(Rock rock, double ticks, org.joml.Vector3d dest, boolean velocity) {
        SplittableRandom random = new SplittableRandom(rock.id() ^ 0xD71F7L);
        if (random.nextDouble() >= 0.4) return dest.zero();
        double amplitude = 6.0 + 18.0 * random.nextDouble();
        double period = (1200.0 + 1800.0 * random.nextDouble()) * 20.0;
        double phase = random.nextDouble() * Math.PI * 2.0;
        double u = random.nextDouble() * 2.0 - 1.0;
        double angle = random.nextDouble() * Math.PI * 2.0;
        double planar = Math.sqrt(1.0 - u * u);
        double turns = ticks / period;
        double wave = (turns - Math.floor(turns)) * Math.PI * 2.0 + phase;
        double scale = velocity ? amplitude * Math.PI * 2.0 * 20.0 / period * Math.cos(wave) : amplitude * Math.sin(wave);
        return dest.set(planar * Math.cos(angle), u, planar * Math.sin(angle)).mul(scale);
    }

    public static boolean relative(SpacePosition from, SpacePosition to, double range, org.joml.Vector3d out) {
        return from.deltaWithin(to, range, out);
    }

    public record SyncPayload(long seed, Map<ResourceLocation, String> definitions, long[] gone, List<Moved> moved,
                              long[] modified, List<String> visitors)
            implements CustomPacketPayload {
        public static final Type<SyncPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "asteroid_fields"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SyncPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                    buffer.writeLong(payload.seed());
                    buffer.writeVarInt(payload.definitions().size());
                    for (Map.Entry<ResourceLocation, String> entry : payload.definitions().entrySet()) {
                        buffer.writeResourceLocation(entry.getKey());
                        buffer.writeUtf(entry.getValue(), 1 << 20);
                    }
                    buffer.writeLongArray(payload.gone());
                    buffer.writeLongArray(payload.modified());
                    buffer.writeVarInt(payload.visitors().size());
                    for (String visitor : payload.visitors()) buffer.writeUtf(visitor, 1 << 16);
                    buffer.writeVarInt(payload.moved().size());
                    for (Moved moved : payload.moved()) {
                        buffer.writeLong(moved.id());
                        buffer.writeNbt(SpacePosition.CODEC.encodeStart(net.minecraft.nbt.NbtOps.INSTANCE,
                                moved.position()).getOrThrow());
                        buffer.writeDouble(moved.qx());
                        buffer.writeDouble(moved.qy());
                        buffer.writeDouble(moved.qz());
                        buffer.writeDouble(moved.qw());
                        buffer.writeLong(moved.time());
                        buffer.writeDouble(moved.vx());
                        buffer.writeDouble(moved.vy());
                        buffer.writeDouble(moved.vz());
                        buffer.writeBoolean(moved.field() != null);
                        if (moved.field() != null) {
                            buffer.writeResourceLocation(moved.field());
                            buffer.writeInt(moved.cx());
                            buffer.writeInt(moved.cy());
                            buffer.writeInt(moved.cz());
                        }
                    }
                },
                buffer -> {
                    long syncedSeed = buffer.readLong();
                    int count = buffer.readVarInt();
                    Map<ResourceLocation, String> definitions = new LinkedHashMap<>();
                    for (int i = 0; i < count; i++) {
                        definitions.put(buffer.readResourceLocation(), buffer.readUtf(1 << 20));
                    }
                    long[] gone = buffer.readLongArray();
                    long[] modified = buffer.readLongArray();
                    int visitorCount = buffer.readVarInt();
                    List<String> visitors = new ArrayList<>(visitorCount);
                    for (int i = 0; i < visitorCount; i++) visitors.add(buffer.readUtf(1 << 16));
                    int movedCount = buffer.readVarInt();
                    List<Moved> moved = new ArrayList<>(movedCount);
                    for (int i = 0; i < movedCount; i++) {
                        long id = buffer.readLong();
                        SpacePosition position = SpacePosition.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE,
                                buffer.readNbt()).getOrThrow();
                        double qx = buffer.readDouble();
                        double qy = buffer.readDouble();
                        double qz = buffer.readDouble();
                        double qw = buffer.readDouble();
                        long time = buffer.readLong();
                        double vx = buffer.readDouble();
                        double vy = buffer.readDouble();
                        double vz = buffer.readDouble();
                        ResourceLocation field = buffer.readBoolean() ? buffer.readResourceLocation() : null;
                        int cx = field == null ? 0 : buffer.readInt();
                        int cy = field == null ? 0 : buffer.readInt();
                        int cz = field == null ? 0 : buffer.readInt();
                        moved.add(new Moved(id, position, qx, qy, qz, qw, time, field, cx, cy, cz, vx, vy, vz));
                    }
                    return new SyncPayload(syncedSeed, definitions, gone, moved, modified, visitors);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Volume(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, int step,
                         byte[] data, BlockState[] palette, int solid) {
        public int index(int x, int y, int z) {
            return (x * sizeY + y) * sizeZ + z;
        }

        public int at(int x, int y, int z) {
            if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) return 0;
            return data[index(x, y, z)];
        }
    }

    public static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    public static long hash(long seed, long a, long b, long c) {
        long h = mix(seed ^ 0x9E3779B97F4A7C15L);
        h = mix(h ^ (a * 0xC2B2AE3D27D4EB4FL));
        h = mix(h ^ (b * 0x165667B19E3779F9L));
        return mix(h ^ (c * 0x27D4EB2F165667C5L));
    }

    private static double lattice(long seed, int x, int y, int z) {
        long h = seed ^ x * 0x8DA6B343L ^ y * 0xD8163841L ^ z * 0xCB1AB31FL;
        h = mix(h);
        return (h >>> 11) * 0x1.0p-53;
    }

    public static double valueNoise(long seed, double x, double y, double z) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        int z0 = (int) Math.floor(z);
        double fx = x - x0;
        double fy = y - y0;
        double fz = z - z0;
        double sx = fx * fx * (3.0 - 2.0 * fx);
        double sy = fy * fy * (3.0 - 2.0 * fy);
        double sz = fz * fz * (3.0 - 2.0 * fz);
        double c000 = lattice(seed, x0, y0, z0);
        double c100 = lattice(seed, x0 + 1, y0, z0);
        double c010 = lattice(seed, x0, y0 + 1, z0);
        double c110 = lattice(seed, x0 + 1, y0 + 1, z0);
        double c001 = lattice(seed, x0, y0, z0 + 1);
        double c101 = lattice(seed, x0 + 1, y0, z0 + 1);
        double c011 = lattice(seed, x0, y0 + 1, z0 + 1);
        double c111 = lattice(seed, x0 + 1, y0 + 1, z0 + 1);
        double x00 = c000 + (c100 - c000) * sx;
        double x10 = c010 + (c110 - c010) * sx;
        double x01 = c001 + (c101 - c001) * sx;
        double x11 = c011 + (c111 - c011) * sx;
        double y0v = x00 + (x10 - x00) * sy;
        double y1v = x01 + (x11 - x01) * sy;
        return y0v + (y1v - y0v) * sz;
    }

    public static double fbm(long seed, double x, double y, double z, int octaves) {
        double total = 0.0;
        double amplitude = 0.5;
        double weight = 0.0;
        double frequency = 1.0;
        for (int octave = 0; octave < octaves; octave++) {
            total += valueNoise(seed + octave * 0x2545F491L, x * frequency, y * frequency, z * frequency) * amplitude;
            weight += amplitude;
            amplitude *= 0.5;
            frequency *= 2.03;
        }
        return total / weight;
    }

    private record Crater(double x, double y, double z, double radius) {}

    private static final class Shape {
        final double radius;
        final double ax;
        final double ay;
        final double az;
        final double amplitude;
        final double bumps;
        final long seed;
        final List<Crater> craters = new ArrayList<>();

        Shape(AsteroidFields.Rock rock) {
            this.radius = rock.radius();
            this.ax = rock.ax();
            this.ay = rock.ay();
            this.az = rock.az();
            this.seed = rock.shapeSeed();
            SplittableRandom random = new SplittableRandom(seed);
            double small = Math.clamp((radius - 2.0) / 8.0, 0.0, 1.0);
            this.amplitude = (0.1 + random.nextDouble() * 0.14) * (0.45 + 0.55 * small);
            this.bumps = 0.05 + random.nextDouble() * 0.05;
            int count = radius < 5.0 ? 0 : Math.min(7, 1 + (int) (radius / 6.0) + random.nextInt(2));
            for (int i = 0; i < count; i++) {
                double u = random.nextDouble() * 2.0 - 1.0;
                double angle = random.nextDouble() * Math.PI * 2.0;
                double planar = Math.sqrt(1.0 - u * u);
                double dx = planar * Math.cos(angle);
                double dz = planar * Math.sin(angle);
                double craterRadius = radius * (0.16 + random.nextDouble() * 0.26);
                double distance = radius + craterRadius * 0.5;
                craters.add(new Crater(dx * distance * ax, u * distance * ay, dz * distance * az, craterRadius));
            }
        }

        double extent() {
            return radius * Math.max(ax, Math.max(ay, az)) * (1.0 + amplitude + bumps) + 2.0;
        }

        double inner() {
            return radius * Math.min(ax, Math.min(ay, az)) * (1.0 - amplitude - bumps) - 2.0;
        }

        double distance(double x, double y, double z) {
            double qx = x / ax;
            double qy = y / ay;
            double qz = z / az;
            double length = Math.sqrt(qx * qx + qy * qy + qz * qz);
            double value;
            if (length < 1.0e-6) {
                value = -radius;
            } else {
                double inv = 1.0 / length;
                double directional = fbm(seed, qx * inv * 1.7 + 11.0, qy * inv * 1.7 + 23.0, qz * inv * 1.7 + 37.0, 3);
                double displaced = radius * (1.0 + amplitude * (directional - 0.5) * 2.0);
                double lumps = (valueNoise(seed ^ 0xB0B5L, x * 0.11, y * 0.11, z * 0.11) - 0.5) * 2.0 * radius * bumps;
                value = length - displaced + lumps;
            }
            for (Crater crater : craters) {
                double dx = x - crater.x;
                double dy = y - crater.y;
                double dz = z - crater.z;
                double carve = crater.radius - Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (carve > value) value = carve;
            }
            return value;
        }
    }

    public static double extent(AsteroidFields.Rock rock) {
        return new Shape(rock).extent();
    }

    public static float[] surface(AsteroidFields.Rock rock, float[] directions) {
        Shape shape = new Shape(rock);
        double inner = Math.max(0.0, shape.inner());
        double outer = shape.extent();
        float[] radii = new float[directions.length / 3];
        for (int i = 0; i < radii.length; i++) {
            double dx = directions[i * 3];
            double dy = directions[i * 3 + 1];
            double dz = directions[i * 3 + 2];
            double low = inner;
            double high = outer;
            for (int step = 0; step < 7; step++) {
                double middle = (low + high) * 0.5;
                if (shape.distance(dx * middle, dy * middle, dz * middle) > 0.0) high = middle;
                else low = middle;
            }
            radii[i] = (float) ((low + high) * 0.5);
        }
        return radii;
    }

    public static Volume build(AsteroidFields.Rock rock, int step) {
        Shape shape = new Shape(rock);
        AsteroidFields.Composition composition = rock.compositionData();
        List<BlockState> palette = new ArrayList<>();
        palette.add(Blocks.AIR.defaultBlockState());
        int surface = composition.surface().map(block -> add(palette, block)).orElse(-1);
        int core = composition.core().map(block -> add(palette, block)).orElse(-1);
        int[] body = new int[composition.body().size()];
        int[] bodyWeights = new int[body.length];
        int bodyTotal = 0;
        for (int i = 0; i < body.length; i++) {
            body[i] = add(palette, composition.body().get(i).block());
            bodyWeights[i] = Math.max(1, composition.body().get(i).weight());
            bodyTotal += bodyWeights[i];
        }
        int[] ores = new int[composition.ores().size()];
        double[] oreThresholds = new double[ores.length];
        for (int i = 0; i < ores.length; i++) {
            ores[i] = add(palette, composition.ores().get(i).block());
            oreThresholds[i] = 1.0 - Math.clamp(composition.ores().get(i).chance(), 0.0, 1.0) * 1.9;
        }

        int unit = Math.max(1, step);
        int half = (int) Math.ceil(shape.extent());
        int min = -((half + unit - 1) / unit) * unit;
        int size = (-min * 2) / unit;
        double inner = shape.inner();
        double innerSq = inner > 0.0 ? inner * inner : -1.0;
        double coreRadius = shape.radius * composition.coreFraction() * 0.85;
        double coreSq = coreRadius * coreRadius;
        double surfaceDepth = shape.radius < 4.0 ? 0.0 : unit * 1.25;
        long seed = shape.seed;
        byte[] data = new byte[size * size * size];
        int solid = 0;
        double offset = unit * 0.5;
        for (int ix = 0; ix < size; ix++) {
            double x = min + ix * unit + offset;
            for (int iy = 0; iy < size; iy++) {
                double y = min + iy * unit + offset;
                for (int iz = 0; iz < size; iz++) {
                    double z = min + iz * unit + offset;
                    double radialSq = x * x + y * y + z * z;
                    double distance;
                    if (radialSq < innerSq && shape.craters.isEmpty()) {
                        distance = -inner;
                    } else {
                        distance = shape.distance(x, y, z);
                    }
                    if (distance > 0.0) continue;
                    int material;
                    if (surface >= 0 && distance > -surfaceDepth) {
                        material = surface;
                    } else {
                        material = -1;
                        for (int i = 0; i < ores.length; i++) {
                            double vein = valueNoise(seed + 0x0E5L * (i + 1), x * 0.19, y * 0.19, z * 0.19);
                            if (vein > oreThresholds[i]) {
                                material = ores[i];
                                break;
                            }
                        }
                        if (material < 0) {
                            if (core >= 0 && radialSq < coreSq) {
                                material = core;
                            } else if (body.length == 1) {
                                material = body[0];
                            } else {
                                double patch = valueNoise(seed ^ 0xB0D7L, x * 0.07, y * 0.07, z * 0.07);
                                int roll = (int) Math.min(bodyTotal - 1, patch * bodyTotal);
                                material = body[body.length - 1];
                                for (int i = 0; i < body.length; i++) {
                                    roll -= bodyWeights[i];
                                    if (roll < 0) {
                                        material = body[i];
                                        break;
                                    }
                                }
                            }
                        }
                    }
                    data[(ix * size + iy) * size + iz] = (byte) material;
                    solid++;
                }
            }
        }
        return new Volume(min, min, min, size, size, size, unit, data, palette.toArray(BlockState[]::new), solid);
    }

    private static int add(List<BlockState> palette, Block block) {
        BlockState state = block.defaultBlockState();
        int index = palette.indexOf(state);
        if (index >= 0) return index;
        palette.add(state);
        return palette.size() - 1;
    }

    private static volatile LongOpenHashSet claimed = new LongOpenHashSet();
    public static final long MARKER = 0xA57E01D000000000L;
    public static final long MARKER_MASK = 0xFFFFFFFF00000000L;
    public static final int ASTEROID = 1;
    public static final int COMET = 2;
    public static final double TRACKING_RANGE = 900.0;


    public static UUID uuid(int kind, long id) {
        return new UUID(MARKER | (kind & 0xFFFFL), id);
    }

    public static boolean isRock(UUID id) {
        return id != null && (id.getMostSignificantBits() & MARKER_MASK) == MARKER
                && !claimed.contains(id.getLeastSignificantBits());
    }

    public static boolean isRockId(UUID id) {
        return id != null && (id.getMostSignificantBits() & MARKER_MASK) == MARKER;
    }

    public static void setClaimed(long[] ids) {
        claimed = new LongOpenHashSet(ids);
    }

    public static void addClaimed(long id) {
        LongOpenHashSet next = new LongOpenHashSet(claimed);
        next.add(id);
        claimed = next;
    }

    public static boolean isRock(SubLevel subLevel) {
        return subLevel != null && isRock(subLevel.getUniqueId());
    }

    public static int kind(UUID id) {
        return (int) (id.getMostSignificantBits() & 0xFFFFL);
    }

    public static long id(UUID id) {
        return id.getLeastSignificantBits();
    }

    public static boolean isComet(UUID id) {
        return isRock(id) && kind(id) == COMET;
    }
}
