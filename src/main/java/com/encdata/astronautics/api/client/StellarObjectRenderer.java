package com.encdata.astronautics.api.client;

@FunctionalInterface
public interface StellarObjectRenderer {
    void render(StellarObjectRenderContext context);

    default boolean renderGlow(StellarObjectRenderContext context) { return false; }
}
