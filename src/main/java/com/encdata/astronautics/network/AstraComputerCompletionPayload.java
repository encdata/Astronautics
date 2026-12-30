package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerShell;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

public record AstraComputerCompletionPayload(int menuId, String commandLine, int cursor, List<String> candidates)
        implements CustomPacketPayload {
    public static final int MAX_CANDIDATES = 64;
    public static final Type<AstraComputerCompletionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_completion"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerCompletionPayload> STREAM_CODEC = StreamCodec.of(
            (buffer, payload) -> {
                buffer.writeVarInt(payload.menuId());
                buffer.writeUtf(payload.commandLine(), AstraComputerShell.MAX_COMMAND_LENGTH);
                buffer.writeVarInt(payload.cursor());
                buffer.writeVarInt(payload.candidates().size());
                for (String candidate : payload.candidates()) {
                    buffer.writeUtf(candidate, AstraComputerShell.MAX_COMMAND_LENGTH);
                }
            }, buffer -> {
                int menuId = buffer.readVarInt();
                String commandLine = buffer.readUtf(AstraComputerShell.MAX_COMMAND_LENGTH);
                int cursor = buffer.readVarInt();
                int count = buffer.readVarInt();
                if (count < 0 || count > MAX_CANDIDATES) {
                    throw new DecoderException("invalid A.S.T.R.A. completion size");
                }
                java.util.ArrayList<String> candidates = new java.util.ArrayList<>(count);
                for (int index = 0; index < count; index++) {
                    candidates.add(buffer.readUtf(AstraComputerShell.MAX_COMMAND_LENGTH));
                }
                return new AstraComputerCompletionPayload(menuId, commandLine, cursor, candidates);
            });

    public AstraComputerCompletionPayload {
        candidates = candidates.stream().limit(MAX_CANDIDATES).toList();
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
