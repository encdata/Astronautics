package com.encdata.astronautics.api.stellar;

import com.encdata.astronautics.space.GalaxyData;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

public final class BlackHoleStellarObjectType implements StellarObjectType<BlackHoleStellarObjectType.Data> {
    public static final BlackHoleStellarObjectType INSTANCE = new BlackHoleStellarObjectType();
    private static final Codec<Data> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.DOUBLE.optionalFieldOf("disk_inner", 3.0).forGetter(Data::diskInner),
            Codec.DOUBLE.optionalFieldOf("disk_outer", 14.0).forGetter(Data::diskOuter),
            Codec.DOUBLE.optionalFieldOf("tilt", 12.0).forGetter(Data::tilt),
            Codec.DOUBLE.optionalFieldOf("disk_temperature", 7000.0).forGetter(Data::diskTemperature),
            Codec.DOUBLE.optionalFieldOf("rotation_period", 40.0).forGetter(Data::rotationPeriod),
            Codec.DOUBLE.optionalFieldOf("spin", 0.6).forGetter(Data::spin)
    ).apply(instance, Data::new));

    private BlackHoleStellarObjectType() {}

    @Override
    public Codec<Data> dataCodec() {
        return CODEC;
    }

    @Override
    public boolean emitsLight(GalaxyData.StarData star, Data data) {
        return false;
    }

    @Override
    public String navigationLabelKey(GalaxyData.StarData star, Data data) {
        return "gui.astronautics.navigation.kind.black_hole";
    }

    public record Data(double diskInner, double diskOuter, double tilt,
                       double diskTemperature, double rotationPeriod, double spin) {
        public Data(double diskInner, double diskOuter, double tilt,
                    double diskTemperature, double rotationPeriod) {
            this(diskInner, diskOuter, tilt, diskTemperature, rotationPeriod, 0.6);
        }

        public Data {
            if (!Double.isFinite(diskInner) || diskInner < 1.05
                    || !Double.isFinite(diskOuter) || diskOuter <= diskInner
                    || !Double.isFinite(tilt)
                    || !Double.isFinite(diskTemperature) || diskTemperature < 0.0
                    || !Double.isFinite(rotationPeriod) || rotationPeriod <= 0.0
                    || !Double.isFinite(spin) || Math.abs(spin) > 0.999) {
                throw new IllegalArgumentException("invalid black hole disk data");
            }
        }
    }
}
