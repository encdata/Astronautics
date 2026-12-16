package com.encdata.astronautics.api.atmosphere;

public interface OxygenProvider extends AtmosphereUnit {
    boolean hasAvailableOxygen();

    // return only the oxygen removed from this provider during the requested transfer
    OxygenTransferResult supplyOxygen(OxygenTransferRequest request);
}
