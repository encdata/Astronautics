package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

public record AstraComputerApplicationPayload(int menuId, ResourceLocation applicationId,
                                             CompoundTag state, boolean close, boolean snapshot,
                                             UUID sourcePlayer, long inputSequence)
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
                buffer.writeBoolean(payload.sourcePlayer() != null);
                if (payload.sourcePlayer() != null) buffer.writeUUID(payload.sourcePlayer());
                buffer.writeVarLong(payload.inputSequence());
            }, buffer -> new AstraComputerApplicationPayload(buffer.readVarInt(), buffer.readResourceLocation(),
                    buffer.readNbt(), buffer.readBoolean(), buffer.readBoolean(),
                    buffer.readBoolean() ? buffer.readUUID() : null, buffer.readVarLong()));

    public AstraComputerApplicationPayload(int menuId, ResourceLocation applicationId,
                                           CompoundTag state, boolean close, boolean snapshot) {
        this(menuId, applicationId, state, close, snapshot, null, -1L);
    }

    public AstraComputerApplicationPayload {
        state = state.copy();
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
