package com.encdata.astronautics;

import com.encdata.astronautics.client.BreathabilityClientState;
import com.encdata.astronautics.client.screens.AstraComputerScreen;
import com.encdata.astronautics.client.screens.AstraComputerControlScreen;
import com.encdata.astronautics.client.particles.ThrusterExhaustClient;
import com.encdata.astronautics.client.ZeroGGrab;
import com.encdata.astronautics.client.ZeroGOrientation;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerMenu;
import com.encdata.astronautics.content.items.HeatShieldGlueItem;
import com.encdata.astronautics.content.misc.ShipAtmosphereSystem;
import com.encdata.astronautics.network.BreathabilitySyncPayload;
import com.encdata.astronautics.network.AstraComputerApplicationInputPayload;
import com.encdata.astronautics.network.AstraComputerApplicationPayload;
import com.encdata.astronautics.network.AstraComputerCommandPayload;
import com.encdata.astronautics.network.AstraComputerCompletionPayload;
import com.encdata.astronautics.network.AstraComputerCompletionRequestPayload;
import com.encdata.astronautics.network.AstraComputerCancelScriptPayload;
import com.encdata.astronautics.network.AstraComputerScriptInputPayload;
import com.encdata.astronautics.network.AstraComputerScriptScreenPayload;
import com.encdata.astronautics.network.AstraComputerOutputPayload;
import com.encdata.astronautics.network.AstraComputerStateRequestPayload;
import com.encdata.astronautics.network.GrabPayload;
import com.encdata.astronautics.network.NavigationTableAccessPayload;
import com.encdata.astronautics.network.OrientationPayload;
import com.encdata.astronautics.network.PlanetFrameSyncPayload;
import com.encdata.astronautics.network.ReentryStatePayload;
import com.encdata.astronautics.network.ReentryStateStore;
import com.encdata.astronautics.network.ShipPushPayload;
import com.encdata.astronautics.network.ThrusterExhaustPayload;
import com.encdata.astronautics.network.SpaceGridPoseRebasePayload;
import com.encdata.astronautics.network.SpaceGridSyncPayload;
import com.encdata.astronautics.network.UniverseSyncPayload;
import com.encdata.astronautics.network.UniverseSyncStore;
import com.encdata.astronautics.space.CrewPushes;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.ReentryState;
import com.encdata.astronautics.space.ReentrySystem;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.google.gson.JsonArray;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

public final class AstronauticsNetworkSync {
    private static final long REENTRY_SYNC_INTERVAL_TICKS = 20L;
    private static final int UNIVERSE_RESYNC_DELAY_TICKS = 40;
    private static final Map<UUID, Boolean> BREATHABILITY = new HashMap<>();
    private static final Map<UUID, Long> PENDING_UNIVERSE_SYNCS = new HashMap<>();
    private static final Map<UUID, Map<UUID, ReentrySync>> REENTRY_SYNC = new HashMap<>();
    private static final Map<UUID, SpaceGridSync> SPACE_GRIDS = new HashMap<>();

    private AstronauticsNetworkSync() {}

    static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(Astronautics.MOD_ID);
        registrar.playToClient(
                UniverseSyncPayload.TYPE,
                UniverseSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    var minecraft = net.minecraft.client.Minecraft.getInstance();
                    var level = minecraft.level;
                    long clientTime = level == null ? 0L : level.getGameTime();
                    UniverseSyncStore.accept(payload, clientTime, minecraft.getConnection().registryAccess());
                }));
        registrar.playToClient(
                com.encdata.astronautics.space.AsteroidFields.SyncPayload.TYPE,
                com.encdata.astronautics.space.AsteroidFields.SyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        com.encdata.astronautics.client.AsteroidClient.accept(payload)));
        registrar.playToClient(
                SpaceGridSyncPayload.TYPE,
                SpaceGridSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        com.encdata.astronautics.client.SpaceGridClientState.set(
                                payload.revision(), payload.address())));
        registrar.playToClient(
                SpaceGridPoseRebasePayload.TYPE,
                SpaceGridPoseRebasePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        com.encdata.astronautics.client.SpaceGridClientRebase.apply(payload)));
        registrar.playToClient(
                BreathabilitySyncPayload.TYPE,
                BreathabilitySyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        BreathabilityClientState.setBreathable(payload.breathable())));
        registrar.playToClient(
                ReentryStatePayload.TYPE,
                ReentryStatePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ReentryStateStore.put(payload)));
        registrar.playToClient(
                PlanetFrameSyncPayload.TYPE,
                PlanetFrameSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        com.encdata.astronautics.client.SpaceSkyClient.setPlanetFrame(
                                payload.dimension(), payload.orientation())));
        registrar.playToClient(
                NavigationTableAccessPayload.TYPE,
                NavigationTableAccessPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        com.encdata.astronautics.client.NavigationClientState.set(payload.enabled())));
        registrar.playToClient(
                ThrusterExhaustPayload.TYPE,
                ThrusterExhaustPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ThrusterExhaustClient.emit(payload)));
        registrar.playToClient(
                HeatShieldGlueItem.ZonesPayload.TYPE,
                HeatShieldGlueItem.ZonesPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        com.encdata.astronautics.client.HeatShieldGlueClient.setZones(payload.zones())));
        registrar.playToServer(
                AstraComputerCommandPayload.TYPE,
                AstraComputerCommandPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.containerMenu instanceof AstraComputerMenu menu
                            && menu.containerId == payload.menuId()) {
                        menu.executeCommand(player, payload.command());
                    }
                }));
        registrar.playToServer(
                AstraComputerCompletionRequestPayload.TYPE,
                AstraComputerCompletionRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.containerMenu instanceof AstraComputerMenu menu
                            && menu.containerId == payload.menuId()) {
                        menu.completeCommand(player, payload.commandLine(), payload.cursor());
                    }
                }));
        registrar.playToServer(
                AstraComputerCancelScriptPayload.TYPE,
                AstraComputerCancelScriptPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.containerMenu instanceof AstraComputerMenu menu
                            && menu.containerId == payload.menuId()) {
                        menu.cancelScript(player);
                    }
                }));
        registrar.playToServer(
                AstraComputerScriptInputPayload.TYPE,
                AstraComputerScriptInputPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.containerMenu instanceof AstraComputerMenu menu
                            && menu.containerId == payload.menuId()) {
                        menu.updateScriptInput(player, payload.keys());
                    }
                }));
        registrar.playToClient(
                AstraComputerScriptScreenPayload.TYPE,
                AstraComputerScriptScreenPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() ->
                        AstraComputerControlScreen.applyScriptScreen(payload)));
        registrar.playToServer(
                AstraComputerStateRequestPayload.TYPE,
                AstraComputerStateRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.containerMenu instanceof AstraComputerMenu menu
                            && menu.containerId == payload.menuId()) {
                        menu.synchronizeState(player);
                    }
                }));
        registrar.playToServer(
                AstraComputerApplicationInputPayload.TYPE,
                AstraComputerApplicationInputPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.containerMenu instanceof AstraComputerMenu menu
                            && menu.containerId == payload.menuId()) {
                        menu.handleApplicationInput(player, payload.applicationId(), payload.action(),
                                payload.input(), payload.sequence());
                    }
                }));
        registrar.playToClient(
                AstraComputerOutputPayload.TYPE,
                AstraComputerOutputPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    var minecraft = net.minecraft.client.Minecraft.getInstance();
                    if (minecraft.screen instanceof AstraComputerScreen screen) {
                        screen.receive(payload);
                    } else if (minecraft.screen instanceof AstraComputerControlScreen screen) {
                        screen.receive(payload);
                    }
                }));
        registrar.playToClient(
                AstraComputerCompletionPayload.TYPE,
                AstraComputerCompletionPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.minecraft.client.Minecraft.getInstance().screen instanceof AstraComputerScreen screen) {
                        screen.receiveCompletion(payload);
                    }
                }));
        registrar.playToClient(
                AstraComputerApplicationPayload.TYPE,
                AstraComputerApplicationPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.minecraft.client.Minecraft.getInstance().screen instanceof AstraComputerScreen screen) {
                        screen.receiveApplication(payload);
                    }
                }));
        registrar.playToServer(
                ShipPushPayload.TYPE,
                ShipPushPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        CrewPushes.receive(player, payload.hold(), payload.velocityChange());
                    }
                }));
        registrar.playBidirectional(
                GrabPayload.TYPE,
                GrabPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        CrewPushes.relayGrab(player, payload);
                    } else {
                        ZeroGGrab.showGrab(payload);
                    }
                }));
        registrar.playBidirectional(
                OrientationPayload.TYPE,
                OrientationPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        CrewPushes.relayOrientation(player, payload.orientation());
                    } else {
                        ZeroGOrientation.showOrientation(payload);
                    }
                }));
    }

    static void clear() {
        BREATHABILITY.clear();
        PENDING_UNIVERSE_SYNCS.clear();
        REENTRY_SYNC.clear();
        SPACE_GRIDS.clear();
        CrewPushes.clear();
        UniverseSyncStore.clear();
    }

    static void removePlayer(UUID playerId) {
        BREATHABILITY.remove(playerId);
        PENDING_UNIVERSE_SYNCS.remove(playerId);
        REENTRY_SYNC.remove(playerId);
        SPACE_GRIDS.remove(playerId);
        CrewPushes.removePlayer(playerId);
    }

    static void syncBreathability(ServerPlayer player) {
        boolean breathable = ShipAtmosphereSystem.canBreathe(player);
        Boolean previous = BREATHABILITY.put(player.getUUID(), breathable);
        if (previous == null || previous != breathable) {
            player.connection.send(new ClientboundCustomPayloadPacket(
                    new BreathabilitySyncPayload(breathable)));
        }
    }

    public static void syncSpaceGrid(ServerPlayer player) {
        SpaceGridAddress address = SpaceConstants.isSpace(player.level())
                ? com.encdata.astronautics.space.SpaceProjection.frameGrid(player)
                : SpaceGridAddress.ORIGIN;
        SpaceGridSync previous = SPACE_GRIDS.get(player.getUUID());
        if (previous != null && address.equals(previous.address())) {
            if (previous.level() != player.level().dimension()) {
                SPACE_GRIDS.put(player.getUUID(),
                        new SpaceGridSync(previous.revision(), address, player.level().dimension()));
            }
            return;
        }
        if (previous != null && previous.level() == player.level().dimension()
                && com.encdata.astronautics.space.SpaceGrids.pulledOntoShip(player, previous.address(), address)) {
            if (!com.encdata.astronautics.space.SpaceGrids.shiftClient(player, previous.address(), address)) {
                return;
            }
            com.encdata.astronautics.space.SpaceGrids.moveToFrame(player,
                    player.getX(), player.getY(), player.getZ());
            return;
        }
        sendSpaceGrid(player, address);
    }

    public static void resetSpaceGrid(ServerPlayer player) {
        sendSpaceGrid(player, SpaceConstants.isSpace(player.level())
                ? com.encdata.astronautics.space.SpaceProjection.frameGrid(player)
                : SpaceGridAddress.ORIGIN);
    }

    private static void sendSpaceGrid(ServerPlayer player, SpaceGridAddress address) {
        SpaceGridSync previous = SPACE_GRIDS.get(player.getUUID());
        if (previous != null && address.equals(previous.address())) return;
        long revision = previous == null ? 0L : previous.revision() + 1L;
        SPACE_GRIDS.put(player.getUUID(), new SpaceGridSync(revision, address, player.level().dimension()));
        player.connection.send(new ClientboundCustomPayloadPacket(new SpaceGridSyncPayload(revision, address)));
    }

    public static OptionalLong rebaseSpaceGrid(ServerPlayer player, SpaceGridAddress address) {
        SpaceGridSync previous = SPACE_GRIDS.get(player.getUUID());
        if (previous != null && previous.level() != player.level().dimension()) {
            sendSpaceGrid(player, address);
            return OptionalLong.empty();
        }
        long revision = previous == null ? 0L : previous.revision() + 1L;
        SPACE_GRIDS.put(player.getUUID(), new SpaceGridSync(revision, address, player.level().dimension()));
        return OptionalLong.of(revision);
    }

    private record SpaceGridSync(long revision, SpaceGridAddress address,
                                 net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> level) {}

    static void syncReentryStates(MinecraftServer server) {
        syncReentryStatesToPlayers(server.getPlayerList().getPlayers(), false, server.getTickCount());
    }

    static void syncReentryStatesTo(ServerPlayer player, boolean force) {
        syncReentryStatesToPlayers(List.of(player), force, player.server.getTickCount());
    }

    private static void syncReentryStatesToPlayers(Iterable<ServerPlayer> players,
                                                   boolean force, long tick) {
        Map<UUID, ReentryState> states = ReentrySystem.states();
        Map<String, Map<UUID, ReentryState>> statesByDimension = new HashMap<>();
        for (var entry : states.entrySet()) {
            statesByDimension.computeIfAbsent(entry.getValue().dimensionId(), ignored -> new HashMap<>())
                    .put(entry.getKey(), entry.getValue());
        }
        for (ServerPlayer player : players) {
            String dimensionId = player.level().dimension().location().toString();
            Map<UUID, ReentryState> dimensionStates = statesByDimension.getOrDefault(dimensionId, Map.of());
            Map<UUID, ReentrySync> syncStates = REENTRY_SYNC.computeIfAbsent(
                    player.getUUID(), ignored -> new HashMap<>());
            syncStates.keySet().removeIf(shipId -> !dimensionStates.containsKey(shipId));
            if (syncStates.isEmpty()) REENTRY_SYNC.remove(player.getUUID(), syncStates);
            for (var entry : dimensionStates.entrySet()) {
                syncReentryStateTo(player, entry.getKey(), entry.getValue(), force, tick);
            }
        }
    }

    private static void syncReentryStateTo(ServerPlayer player, UUID shipId,
                                           ReentryState state, boolean force, long tick) {
        int hash = reentryHash(state);
        Map<UUID, ReentrySync> syncStates = REENTRY_SYNC.computeIfAbsent(player.getUUID(),
                ignored -> new HashMap<>());
        ReentrySync previous = syncStates.get(shipId);
        if (!force && previous != null && previous.hash() == hash
                && tick - previous.tick() < REENTRY_SYNC_INTERVAL_TICKS) return;
        syncStates.put(shipId, new ReentrySync(hash, tick));
        player.connection.send(new ClientboundCustomPayloadPacket(new ReentryStatePayload(shipId, state)));
    }

    private record ReentrySync(int hash, long tick) {}

    private static int reentryHash(ReentryState state) {
        int result = state.active() ? 1 : 0;
        result = hashQuantized(result, state.position().x, 20.0);
        result = hashQuantized(result, state.position().y, 20.0);
        result = hashQuantized(result, state.position().z, 20.0);
        result = hashQuantized(result, state.inwardSpeed(), 100.0);
        result = hashQuantized(result, state.speed(), 100.0);
        result = hashQuantized(result, state.density(), 1000.0);
        result = hashQuantized(result, state.planetDirection().x, 100.0);
        result = hashQuantized(result, state.planetDirection().y, 100.0);
        result = hashQuantized(result, state.planetDirection().z, 100.0);
        result = hashQuantized(result, state.velocity().x, 100.0);
        result = hashQuantized(result, state.velocity().y, 100.0);
        result = hashQuantized(result, state.velocity().z, 100.0);
        result = 31 * result + state.dimensionId().hashCode();
        result = 31 * result + state.planetId().hashCode();
        result = 31 * result + state.surfaceSamples().size();
        for (var sample : state.surfaceSamples()) {
            result = hashQuantized(result, sample.position().x, 4.0);
            result = hashQuantized(result, sample.position().y, 4.0);
            result = hashQuantized(result, sample.position().z, 4.0);
            result = hashQuantized(result, sample.normal().x, 100.0);
            result = hashQuantized(result, sample.normal().y, 100.0);
            result = hashQuantized(result, sample.normal().z, 100.0);
            result = hashQuantized(result, sample.exposure(), 100.0);
        }
        return result;
    }

    private static int hashQuantized(int hash, double value, double scale) {
        return 31 * hash + Long.hashCode(Math.round(value * scale));
    }

    static void syncUniverseToPlayers(MinecraftServer server) {
        if (server == null) return;
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        List<UniverseSyncPayload> payloads = universePayload(server.overworld().getGameTime());
        for (ServerPlayer player : players) sendUniverse(player, payloads);
    }

    public static void syncAsteroids(ServerPlayer player) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, asteroidPayload(player.server));
    }

    public static void syncAsteroidsToPlayers(MinecraftServer server) {
        if (server == null || server.getPlayerList().getPlayers().isEmpty()) return;
        var payload = asteroidPayload(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, payload);
        }
    }

    private static com.encdata.astronautics.space.AsteroidFields.SyncPayload asteroidPayload(MinecraftServer server) {
        var space = server.getLevel(com.encdata.astronautics.space.SpaceConstants.SPACE_LEVEL);
        long[] gone = space == null ? new long[0] : com.encdata.astronautics.space.AsteroidManager.goneIds(space);
        var moved = space == null ? java.util.List.<com.encdata.astronautics.space.AsteroidFields.Moved>of()
                : com.encdata.astronautics.space.AsteroidManager.movedRocks(space);
        return new com.encdata.astronautics.space.AsteroidFields.SyncPayload(
                com.encdata.astronautics.space.AsteroidFields.seed(),
                com.encdata.astronautics.space.AsteroidFields.sources(), gone, moved,
                space == null ? new long[0] : com.encdata.astronautics.space.AsteroidManager.modifiedIds(space),
                com.encdata.astronautics.space.CometManager.encodeVisitors());
    }

    static void syncUniverse(ServerPlayer player) {
        sendUniverse(player, universePayload(player.server.overworld().getGameTime()));
    }

    private static List<UniverseSyncPayload> universePayload(long gameTime) {
        JsonArray galaxies = new JsonArray();
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            var encoded = GalaxyData.CODEC
                    .encodeStart(com.mojang.serialization.JsonOps.INSTANCE, galaxy);
            galaxies.add(encoded.getOrThrow());
        }
        byte[] catalog = galaxies.toString().getBytes(StandardCharsets.UTF_8);
        return UniverseSyncPayload.split(SpaceCatalog.revision(), gameTime, catalog);
    }

    private static void sendUniverse(ServerPlayer player, List<UniverseSyncPayload> payloads) {
        for (UniverseSyncPayload payload : payloads) {
            player.connection.send(new ClientboundCustomPayloadPacket(payload));
        }
    }

    static void scheduleUniverseResync(ServerPlayer player) {
        PENDING_UNIVERSE_SYNCS.put(player.getUUID(),
                (long) player.server.getTickCount() + UNIVERSE_RESYNC_DELAY_TICKS);
    }

    static void resendPendingUniverseCatalogs(MinecraftServer server) {
        long tick = server.getTickCount();
        Iterator<Map.Entry<UUID, Long>> pending = PENDING_UNIVERSE_SYNCS.entrySet().iterator();
        while (pending.hasNext()) {
            Map.Entry<UUID, Long> entry = pending.next();
            if (entry.getValue() > tick) continue;
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null) syncUniverse(player);
            pending.remove();
        }
    }
}
