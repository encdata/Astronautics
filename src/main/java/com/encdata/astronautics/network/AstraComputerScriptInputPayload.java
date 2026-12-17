package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

public record AstraComputerScriptInputPayload(int menuId, List<Integer> keys) implements CustomPacketPayload {
    public static final int MAX_KEY_COUNT = 64;
    public static final int MAX_KEY_CODE = 348;
    public static final Type<AstraComputerScriptInputPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "astra_computer_script_input"));
    public static final StreamCodec<FriendlyByteBuf, AstraComputerScriptInputPayload> STREAM_CODEC =
            StreamCodec.of(AstraComputerScriptInputPayload::encode, AstraComputerScriptInputPayload::decode);

    public AstraComputerScriptInputPayload {
        keys = List.copyOf(keys);
        if (keys.size() > MAX_KEY_COUNT || keys.stream().anyMatch(key -> key < 0 || key > MAX_KEY_CODE)
                || keys.stream().distinct().count() != keys.size()) {
            throw new IllegalArgumentException("invalid A.S.T.R.A. input state");
        }
    }

    private static void encode(FriendlyByteBuf buffer, AstraComputerScriptInputPayload payload) {
        buffer.writeVarInt(payload.menuId());
        buffer.writeVarInt(payload.keys().size());
        for (int key : payload.keys()) buffer.writeVarInt(key);
    }

    private static AstraComputerScriptInputPayload decode(FriendlyByteBuf buffer) {
        int menuId = buffer.readVarInt();
        int count = buffer.readVarInt();
        if (count < 0 || count > MAX_KEY_COUNT) throw new DecoderException("invalid A.S.T.R.A. input state");
        List<Integer> keys = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int keyCode = buffer.readVarInt();
            if (keyCode < 0 || keyCode > MAX_KEY_CODE || keys.contains(keyCode)) {
                throw new DecoderException("invalid A.S.T.R.A. input state");
            }
            keys.add(keyCode);
        }
        return new AstraComputerScriptInputPayload(menuId, keys);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
