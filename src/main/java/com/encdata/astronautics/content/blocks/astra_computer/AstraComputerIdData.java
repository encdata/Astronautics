package com.encdata.astronautics.content.blocks.astra_computer;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

public final class AstraComputerIdData extends SavedData {
    private static final String DATA_NAME = "astronautics_astra_computer_ids";
    private static final String NEXT_ID_KEY = "next_id";
    private static final Factory<AstraComputerIdData> FACTORY = new Factory<>(
            AstraComputerIdData::new, AstraComputerIdData::load);

    private int nextId = 1;

    private AstraComputerIdData() {}

    public static AstraComputerIdData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public int allocate() {
        int id = nextId++;
        setDirty();
        return id;
    }

    public void reserve(int id) {
        if (id >= nextId && id < Integer.MAX_VALUE) {
            nextId = id + 1;
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt(NEXT_ID_KEY, nextId);
        return tag;
    }

    private static AstraComputerIdData load(CompoundTag tag, HolderLookup.Provider registries) {
        AstraComputerIdData data = new AstraComputerIdData();
        data.nextId = Math.max(1, tag.getInt(NEXT_ID_KEY));
        return data;
    }
}
