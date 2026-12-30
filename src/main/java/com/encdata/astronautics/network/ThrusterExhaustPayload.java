package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record ThrusterExhaustPayload(BlockPos position, Direction facing, float power, float size,
                                     float startupProgress) implements CustomPacketPayload {
    public static final Type<ThrusterExhaustPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "thruster_exhaust"));
    public static final StreamCodec<FriendlyByteBuf, ThrusterExhaustPayload> STREAM_CODEC = StreamCodec.of(
            (buffer, payload) -> {
                buffer.writeLong(payload.position().asLong());
                buffer.writeByte(payload.facing().get3DDataValue());
                buffer.writeFloat(payload.power());
                buffer.writeFloat(payload.size());
                buffer.writeFloat(payload.startupProgress());
            },
            buffer -> new ThrusterExhaustPayload(BlockPos.of(buffer.readLong()),
                    Direction.from3DDataValue(buffer.readUnsignedByte()), buffer.readFloat(),
                    buffer.readFloat(), buffer.readFloat()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
