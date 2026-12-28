package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AstraComputerApplicationInputPayload(int menuId, ResourceLocation applicationId, String action,
                                                  CompoundTag input, long sequence) implements CustomPacketPayload {
    public static final Type<AstraComputerApplicationInputPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_application_input"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerApplicationInputPayload> STREAM_CODEC =
            StreamCodec.of((buffer, payload) -> {
                buffer.writeVarInt(payload.menuId());
                buffer.writeResourceLocation(payload.applicationId());
                buffer.writeUtf(payload.action(), 64);
                buffer.writeNbt(payload.input());
                buffer.writeVarLong(payload.sequence());
            }, buffer -> new AstraComputerApplicationInputPayload(buffer.readVarInt(), buffer.readResourceLocation(),
                    buffer.readUtf(64), buffer.readNbt(), buffer.readVarLong()));

    public AstraComputerApplicationInputPayload(int menuId, ResourceLocation applicationId,
                                                String action, CompoundTag input) {
        this(menuId, applicationId, action, input, -1L);
    }

    public AstraComputerApplicationInputPayload {
        input = input.copy();
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
