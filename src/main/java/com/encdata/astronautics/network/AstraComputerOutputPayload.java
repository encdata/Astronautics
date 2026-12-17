package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

public record AstraComputerOutputPayload(int menuId, String workingDirectory, boolean scriptRunning,
                                         List<String> terminalLines, List<String> commandHistory)
        implements CustomPacketPayload {
    public static final int MAX_LINES = 256;
    public static final int MAX_LINE_LENGTH = 512;
    public static final int MAX_COMMANDS = 100;

    public static final Type<AstraComputerOutputPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_output"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerOutputPayload> STREAM_CODEC = StreamCodec.of(
            AstraComputerOutputPayload::encode, AstraComputerOutputPayload::decode);

    public AstraComputerOutputPayload {
        workingDirectory = limit(workingDirectory);
        terminalLines = limitLines(terminalLines, MAX_LINES);
        commandHistory = limitLines(commandHistory, MAX_COMMANDS);
    }

    private static void encode(FriendlyByteBuf buffer, AstraComputerOutputPayload payload) {
        buffer.writeVarInt(payload.menuId());
        buffer.writeUtf(payload.workingDirectory(), MAX_LINE_LENGTH);
        buffer.writeBoolean(payload.scriptRunning());
        writeLines(buffer, payload.terminalLines());
        writeLines(buffer, payload.commandHistory());
    }

    private static AstraComputerOutputPayload decode(FriendlyByteBuf buffer) {
        int menuId = buffer.readVarInt();
        String workingDirectory = buffer.readUtf(MAX_LINE_LENGTH);
        boolean scriptRunning = buffer.readBoolean();
        return new AstraComputerOutputPayload(menuId, workingDirectory, scriptRunning,
                readLines(buffer, MAX_LINES), readLines(buffer, MAX_COMMANDS));
    }

    private static void writeLines(FriendlyByteBuf buffer, List<String> values) {
        buffer.writeVarInt(values.size());
        for (String value : values) buffer.writeUtf(value, MAX_LINE_LENGTH);
    }

    private static List<String> readLines(FriendlyByteBuf buffer, int maxLines) {
        int lineCount = buffer.readVarInt();
        if (lineCount < 0 || lineCount > maxLines) {
            throw new DecoderException("invalid A.S.T.R.A. terminal state size");
        }
        List<String> lines = new ArrayList<>(lineCount);
        for (int index = 0; index < lineCount; index++) lines.add(buffer.readUtf(MAX_LINE_LENGTH));
        return lines;
    }

    private static List<String> limitLines(List<String> values, int maxLines) {
        return values.stream().skip(Math.max(0, values.size() - maxLines)).map(AstraComputerOutputPayload::limit).toList();
    }

    private static String limit(String value) {
        return value.length() <= MAX_LINE_LENGTH ? value : value.substring(0, MAX_LINE_LENGTH);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
