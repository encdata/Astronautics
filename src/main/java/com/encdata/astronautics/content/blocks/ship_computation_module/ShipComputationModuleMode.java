package com.encdata.astronautics.content.blocks.ship_computation_module;

public enum ShipComputationModuleMode {
    OFF(false, false),
    POSITION(true, false),
    ROTATION(false, true),
    BOTH(true, true),
    ORBIT(true, false);

    private final boolean position;
    private final boolean rotation;

    ShipComputationModuleMode(boolean position, boolean rotation) {
        this.position = position;
        this.rotation = rotation;
    }

    public boolean dampensPosition() {
        return position;
    }

    public boolean dampensRotation() {
        return rotation;
    }

    public static ShipComputationModuleMode byId(int id) {
        ShipComputationModuleMode[] values = values();
        return id >= 0 && id < values.length ? values[id] : BOTH;
    }
}
