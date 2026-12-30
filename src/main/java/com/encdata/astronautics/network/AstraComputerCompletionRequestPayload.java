package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerShell;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AstraComputerCompletionRequestPayload(int menuId, String commandLine, int cursor)
        implements CustomPacketPayload {
    public static final Type<AstraComputerCompletionRequestPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_completion_request"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerCompletionRequestPayload> STREAM_CODEC =
            StreamCodec.of((buffer, payload) -> {
                buffer.writeVarInt(payload.menuId());
                buffer.writeUtf(payload.commandLine(), AstraComputerShell.MAX_COMMAND_LENGTH);
                buffer.writeVarInt(payload.cursor());
            }, buffer -> new AstraComputerCompletionRequestPayload(buffer.readVarInt(),
                    buffer.readUtf(AstraComputerShell.MAX_COMMAND_LENGTH), buffer.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
