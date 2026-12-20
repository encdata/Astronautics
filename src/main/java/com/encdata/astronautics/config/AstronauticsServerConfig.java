package com.encdata.astronautics.config;

import net.createmod.catnip.config.ConfigBase;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.apache.commons.lang3.tuple.Pair;

public final class AstronauticsServerConfig extends ConfigBase {
    private static final int MAX_ALTITUDE = 1_000_000;
    public static final AstronauticsServerConfig INSTANCE;
    public static final ModConfigSpec SPEC;

    static {
        Pair<AstronauticsServerConfig, ModConfigSpec> pair = new ModConfigSpec.Builder().configure(builder -> {
            AstronauticsServerConfig config = new AstronauticsServerConfig();
            config.registerAll(builder);
            return config;
        });
        INSTANCE = pair.getLeft();
        SPEC = pair.getRight();
        INSTANCE.specification = SPEC;
    }

    public final ConfigInt celestialVisibilityStart = i(1_000, 0, MAX_ALTITUDE,
            "celestial_visibility_start", "Altitude where celestial bodies appear and the local atmosphere ends");
    public final ConfigInt gravityFadeStart = i(8_500, 0, MAX_ALTITUDE,
            "gravity_fade_start", "Altitude where planetary gravity starts fading");
    public final ConfigInt spaceAltitude = i(10_000, 2, MAX_ALTITUDE,
            "space_altitude", "Altitude where players leave the planet dimension");
    public final ConfigInt planetArrivalY = i(8_000, 0, MAX_ALTITUDE,
            "planet_arrival_y", "Y coordinate used for automatic planet entry and return to Earth");
    public final ConfigInt commandPlanetArrivalY = i(300, 0, 319,
            "command_planet_arrival_y", "Y coordinate used by the planet command");
    public final ConfigInt planetEntryClearance = i(150, 0, MAX_ALTITUDE,
            "planet_entry_clearance", "Distance beyond a planet radius that triggers player or ship entry");
    public final ConfigInt planetExitClearance = i(1_000, 0, MAX_ALTITUDE,
            "planet_exit_clearance", "Distance above a planet radius used when exiting to space");
    public final ConfigInt reentryEndAltitude = i(5_000, 0, MAX_ALTITUDE,
            "reentry_end_altitude", "Planet altitude below which reentry damage stops");
    public final ConfigInt spaceReentryEntryRange = i(1_000, 0, MAX_ALTITUDE,
            "space_reentry_entry_range", "Distance from an atmosphere where space reentry can begin");
    public final ConfigBool disableReentryDamage = b(false,
            "disable_reentry_damage", "Disable ship block damage caused by reentry");
    public final ConfigInt asteroidRange = i(384, 64, 2048,
            "asteroid_range", "Distance from a player where asteroids become Sable sublevels");
    public final ConfigInt asteroidsPerPlayer = i(32, 0, 512,
            "asteroids_per_player", "Maximum number of asteroid sublevels around one player");
    public final ConfigInt asteroidsTotal = i(160, 0, 4096,
            "asteroids_total", "Maximum number of asteroid sublevels on the whole server");
    public final ConfigInt cometVisitorDays = i(8, 0, 10000,
            "comet_visitor_days", "Average in-game days between random visitor comets, 0 disables them");
    public final ConfigInt cometVisitorsMax = i(2, 0, 16,
            "comet_visitors_max", "Maximum number of visitor comets in the system at once");

    private AstronauticsServerConfig() {}

    public static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, SPEC);
    }

    public int spaceAltitudeBlocks() {
        return Math.max(2, spaceAltitude.get());
    }

    public int gravityFadeStartBlocks() {
        return Math.clamp(gravityFadeStart.get(), 0, spaceAltitudeBlocks() - 1);
    }

    public int celestialVisibilityStartBlocks() {
        return Math.clamp(celestialVisibilityStart.get(), 0, spaceAltitudeBlocks());
    }

    public int planetArrivalYBlocks() {
        return Math.clamp(planetArrivalY.get(), 0, spaceAltitudeBlocks() - 1);
    }

    public int commandPlanetArrivalYBlocks() {
        return Math.clamp(commandPlanetArrivalY.get(), 0,
                Math.min(319, spaceAltitudeBlocks() - 1));
    }

    public int reentryEndAltitudeBlocks() {
        return Math.clamp(reentryEndAltitude.get(), 0, spaceAltitudeBlocks() - 1);
    }

    @Override
    public String getName() {
        return "server";
    }
}
