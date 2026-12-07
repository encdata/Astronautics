package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;

public record PlanetFrameSyncPayload(ResourceLocation dimension, Quaternionf orientation)
        implements CustomPacketPayload {
    public static final Type<PlanetFrameSyncPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "planet_frame"));
    public static final StreamCodec<FriendlyByteBuf, PlanetFrameSyncPayload> STREAM_CODEC =
            StreamCodec.of(PlanetFrameSyncPayload::write, PlanetFrameSyncPayload::read);

    private static void write(FriendlyByteBuf buffer, PlanetFrameSyncPayload payload) {
        buffer.writeBoolean(payload.dimension() != null);
        if (payload.dimension() == null) return;
        buffer.writeResourceLocation(payload.dimension());
        buffer.writeFloat(payload.orientation().x);
        buffer.writeFloat(payload.orientation().y);
        buffer.writeFloat(payload.orientation().z);
        buffer.writeFloat(payload.orientation().w);
    }

    private static PlanetFrameSyncPayload read(FriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) return new PlanetFrameSyncPayload(null, new Quaternionf());
        ResourceLocation dimension = buffer.readResourceLocation();
        Quaternionf orientation = new Quaternionf(buffer.readFloat(), buffer.readFloat(),
                buffer.readFloat(), buffer.readFloat());
        return new PlanetFrameSyncPayload(dimension, orientation);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
