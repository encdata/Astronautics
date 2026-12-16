package com.encdata.astronautics.api.atmosphere;

public interface CarbonDioxideScrubber extends AtmosphereUnit {
    double scrubCarbonDioxide(double requestedMoles);
}
