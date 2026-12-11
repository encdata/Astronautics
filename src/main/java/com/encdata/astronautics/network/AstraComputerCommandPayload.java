package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerShell;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AstraComputerCommandPayload(int menuId, String command) implements CustomPacketPayload {
    public static final Type<AstraComputerCommandPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_command"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerCommandPayload> STREAM_CODEC = StreamCodec.of(
            (buffer, payload) -> {
                buffer.writeVarInt(payload.menuId());
                buffer.writeUtf(payload.command(), AstraComputerShell.MAX_COMMAND_LENGTH);
            },
            buffer -> new AstraComputerCommandPayload(buffer.readVarInt(),
                    buffer.readUtf(AstraComputerShell.MAX_COMMAND_LENGTH)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
