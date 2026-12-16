package com.encdata.astronautics.api.stellar;

import com.encdata.astronautics.space.GalaxyData;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import org.joml.Vector3d;

import java.util.Objects;

@FunctionalInterface
public interface StellarObjectType<T> {
    Codec<T> dataCodec();

    default T decodeData(JsonElement data) {
        return Objects.requireNonNull(dataCodec(), "dataCodec").parse(JsonOps.INSTANCE,
                        Objects.requireNonNull(data, "data"))
                .getOrThrow(message -> new IllegalArgumentException("Could not decode stellar object type data: " + message));
    }

    default boolean providesAdditionalGravityField(GalaxyData.StarData star, T data) {
        return false;
    }

    default boolean emitsLight(GalaxyData.StarData star, T data) {
        return true;
    }

    default void addGravityField(GalaxyData.StarData star, T data, double dx, double dy, double dz,
                                 Vector3d acceleration, double[] gradient) {}

    default String navigationLabelKey(GalaxyData.StarData star, T data) {
        return "gui.astronautics.navigation.kind.star";
    }
}
