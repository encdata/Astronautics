package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AstraComputerApplicationPayload(int menuId, ResourceLocation applicationId,
                                             CompoundTag state, boolean close, boolean snapshot)
        implements CustomPacketPayload {
    public static final Type<AstraComputerApplicationPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_application"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerApplicationPayload> STREAM_CODEC =
            StreamCodec.of((buffer, payload) -> {
                buffer.writeVarInt(payload.menuId());
                buffer.writeResourceLocation(payload.applicationId());
                buffer.writeNbt(payload.state());
                buffer.writeBoolean(payload.close());
                buffer.writeBoolean(payload.snapshot());
            }, buffer -> new AstraComputerApplicationPayload(buffer.readVarInt(), buffer.readResourceLocation(),
                    buffer.readNbt(), buffer.readBoolean(), buffer.readBoolean()));

    public AstraComputerApplicationPayload {
        state = state.copy();
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
