package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AstraComputerScriptScreenPayload(int menuId, boolean hidden) implements CustomPacketPayload {
    public static final Type<AstraComputerScriptScreenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_script_screen"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerScriptScreenPayload> STREAM_CODEC =
            StreamCodec.of((buffer, payload) -> {
                buffer.writeVarInt(payload.menuId());
                buffer.writeBoolean(payload.hidden());
            }, buffer -> new AstraComputerScriptScreenPayload(buffer.readVarInt(), buffer.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
