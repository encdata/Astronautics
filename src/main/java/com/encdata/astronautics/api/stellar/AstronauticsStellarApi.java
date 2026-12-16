package com.encdata.astronautics.api.stellar;

import com.encdata.astronautics.space.GalaxyData;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NewRegistryEvent;
import net.neoforged.neoforge.registries.RegistryBuilder;
import org.joml.Vector3d;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class AstronauticsStellarApi {
    private static final Codec<JsonElement> JSON_ELEMENT_CODEC = Codec.PASSTHROUGH.xmap(
            value -> value.convert(JsonOps.INSTANCE).getValue(),
            value -> new Dynamic<>(JsonOps.INSTANCE, value));
    private static final StellarObjectType<JsonElement> DEFAULT_TYPE = () -> JSON_ELEMENT_CODEC;
    private static final Map<ResourceLocation, CachedData> DECODED_DATA = new ConcurrentHashMap<>();
    public static final ResourceKey<Registry<StellarObjectType<?>>> TYPE_REGISTRY_KEY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath("astronautics", "stellar_object_type"));
    public static final Registry<StellarObjectType<?>> TYPE_REGISTRY =
            new RegistryBuilder<>(TYPE_REGISTRY_KEY).sync(true).create();
    private static final DeferredRegister<StellarObjectType<?>> BUILTIN_TYPES =
            DeferredRegister.create(TYPE_REGISTRY, "astronautics");

    static {
        BUILTIN_TYPES.register("star", () -> DEFAULT_TYPE);
        BUILTIN_TYPES.register("black_hole", () -> BlackHoleStellarObjectType.INSTANCE);
    }

    private AstronauticsStellarApi() {}

    public static DeferredRegister<StellarObjectType<?>> createTypes(String modId) {
        return DeferredRegister.create(TYPE_REGISTRY, Objects.requireNonNull(modId, "modId"));
    }

    public static void registerRegistry(NewRegistryEvent event) {
        Objects.requireNonNull(event, "event").register(TYPE_REGISTRY);
    }

    public static void registerBuiltinTypes(IEventBus modEventBus) {
        BUILTIN_TYPES.register(Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static void attachTypes(IEventBus modEventBus, DeferredRegister<StellarObjectType<?>> types) {
        Objects.requireNonNull(types, "types").register(Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static Optional<StellarObjectType<?>> type(ResourceLocation id) {
        return Optional.ofNullable(TYPE_REGISTRY.get(Objects.requireNonNull(id, "id")));
    }

    public static <T> T decodeData(GalaxyData.StarData star, StellarObjectType<T> type) {
        Objects.requireNonNull(star, "star");
        Objects.requireNonNull(type, "type");
        CachedData cached = cachedData(star);
        if (cached == null || cached.type() != type) {
            throw new IllegalArgumentException("The stellar object type is not registered for " + star.typeId());
        }
        if (cached.type() == DEFAULT_TYPE) {
            @SuppressWarnings("unchecked")
            T copy = (T) ((JsonElement) cached.data()).deepCopy();
            return copy;
        }
        @SuppressWarnings("unchecked")
        T data = (T) cached.data();
        return data;
    }

    public static void validate(GalaxyData.StarData star) {
        Objects.requireNonNull(star, "star");
        StellarObjectType<?> type = TYPE_REGISTRY.get(star.typeId());
        if (type == null) throw new IllegalArgumentException("Unknown stellar object type " + star.typeId()
                + " for " + star.id());
        Object data = decodeUncached(type, star);
        String label = navigationLabelKey(type, star, data);
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("Stellar object type returned an empty navigation label for " + star.id());
        }
    }

    public static String navigationLabelKey(GalaxyData.StarData star) {
        Objects.requireNonNull(star, "star");
        CachedData cached = cachedData(star);
        String key = cached == null ? "gui.astronautics.navigation.kind.star"
                : navigationLabelKey(cached.type(), star, cached.data());
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Stellar object type returned an empty navigation label for " + star.id());
        }
        return key;
    }

    public static boolean providesAdditionalGravityField(GalaxyData.StarData star) {
        CachedData cached = cachedData(Objects.requireNonNull(star, "star"));
        return cached != null && providesAdditionalGravityField(cached.type(), star, cached.data());
    }

    public static boolean emitsLight(GalaxyData.StarData star) {
        CachedData cached = cachedData(Objects.requireNonNull(star, "star"));
        return cached == null || emitsLight(cached.type(), star, cached.data());
    }

    public static void addGravityField(GalaxyData.StarData star, double dx, double dy, double dz,
                                       Vector3d acceleration, double[] gradient) {
        CachedData cached = cachedData(Objects.requireNonNull(star, "star"));
        if (cached != null) applyGravityField(cached.type(), star, cached.data(), dx, dy, dz, acceleration, gradient);
    }

    public static void clearDecodedData() {
        DECODED_DATA.clear();
    }

    private static CachedData cachedData(GalaxyData.StarData star) {
        CachedData cached = DECODED_DATA.get(star.id());
        if (cached != null && cached.star() == star) return cached;
        StellarObjectType<?> type = TYPE_REGISTRY.get(star.typeId());
        if (type == null) return null;
        return DECODED_DATA.compute(star.id(), (id, current) -> current != null
                && current.star() == star && current.type() == type
                ? current : new CachedData(star, type, decodeUncached(type, star)));
    }

    private static Object decodeUncached(StellarObjectType<?> type, GalaxyData.StarData star) {
        return Objects.requireNonNull(type.decodeData(star.typeData()), "stellar object type decoded null data for " + star.id());
    }

    private static <T> boolean providesAdditionalGravityField(StellarObjectType<T> type,
                                                               GalaxyData.StarData star, Object data) {
        @SuppressWarnings("unchecked") T typedData = (T) data;
        return type.providesAdditionalGravityField(star, typedData);
    }

    private static <T> boolean emitsLight(StellarObjectType<T> type, GalaxyData.StarData star, Object data) {
        @SuppressWarnings("unchecked") T typedData = (T) data;
        return type.emitsLight(star, typedData);
    }

    private static <T> void applyGravityField(StellarObjectType<T> type, GalaxyData.StarData star, Object data,
                                               double dx, double dy, double dz,
                                               Vector3d acceleration, double[] gradient) {
        @SuppressWarnings("unchecked") T typedData = (T) data;
        type.addGravityField(star, typedData, dx, dy, dz, acceleration, gradient);
    }

    private static <T> String navigationLabelKey(StellarObjectType<T> type,
                                                  GalaxyData.StarData star, Object data) {
        @SuppressWarnings("unchecked") T typedData = (T) data;
        return type.navigationLabelKey(star, typedData);
    }

    private record CachedData(GalaxyData.StarData star, StellarObjectType<?> type, Object data) {}
}
