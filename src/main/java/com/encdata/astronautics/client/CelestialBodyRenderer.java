package com.encdata.astronautics.client;

import com.encdata.astronautics.api.client.AstronauticsClientApi;
import com.encdata.astronautics.api.client.CelestialBodyRenderContext;
import com.encdata.astronautics.api.client.StellarObjectRenderContext;
import com.encdata.astronautics.client.CelestialGalaxyCache.ResolvedGalaxy;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CelestialVisualData;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.PlanetTransitions;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceFlightPhysics;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

final class CelestialBodyRenderer {
    static final Matrix4f CLIP_MATRIX = new Matrix4f();
    static final Matrix4f VIEW_MATRIX = new Matrix4f();
    static volatile float PIXELS_PER_RADIAN = 360.0f;
    private static SortedDraw[] draws = new SortedDraw[0];
    private static SortedDraw[] drawSortBuffer = new SortedDraw[0];
    private static int drawCount;

    private CelestialBodyRenderer() {}

    static void render(PoseStack poseStack, MultiBufferSource bufferSource, Entity observer, Camera camera,
                       boolean glowOnly, Quaternionf skyOrientation, float timeSeconds, float partialTick) {
        SpaceVec3 observerSpace = CelestialObserver.spacePosition(observer, camera, skyOrientation, partialTick);
        double timeDays = CelestialObserver.timeDays(observer.level());
        List<ResolvedGalaxy> resolvedGalaxies = CelestialGalaxyCache.resolve(timeDays);
        boolean projected = SpaceConstants.isSpace(observer.level());
        if (projected) {
            SpaceGridAddress grid = SpaceGridClientState.received()
                    ? SpaceGridClientState.address() : SpaceGridAddress.ORIGIN;
            resolvedGalaxies = CelestialGalaxyCache.projectForObserver(resolvedGalaxies, grid,
                    observerSpace, observerSpace);
        }
        List<SpaceVec3> suns = CelestialGalaxyCache.sunPositions(resolvedGalaxies);
        boolean registerScene = CelestialLighting.beginFrame(resolvedGalaxies,
                projected ? CelestialGalaxyCache.projectedRevision() : 0L);
        float sunVisibility = applyGroundHaze(observer, observerSpace, resolvedGalaxies, partialTick);
        if (registerScene) {
            for (ResolvedGalaxy resolved : resolvedGalaxies) {
                GalaxyData galaxy = resolved.galaxy();
                var positions = resolved.positions();
                for (GalaxyData.StarData star : galaxy.stars()) {
                    SpaceVec3 starPosition = positions.get(star.id());
                    if (starPosition != null) {
                        CelestialLighting.registerStar(starPosition, resolved.sourcePositions().get(star.id()),
                                star, resolved.renderScale(star.id()));
                    }
                    CelestialLighting.collectOcculters(star.bodies(), positions, resolved.sourcePositions(),
                            resolved.renderScales(), CelestialBodyRenderer::isObserverBody);
                }
            }
        }
        if (!glowOnly) {
            renderSorted(poseStack, bufferSource, resolvedGalaxies, observerSpace, suns, timeDays,
                    observer, camera, skyOrientation, timeSeconds, partialTick);
            return;
        }

        boolean denseLocalAtmosphere = hasDenseLocalAtmosphere(observer, partialTick);
        for (ResolvedGalaxy resolved : resolvedGalaxies) {
            GalaxyData galaxy = resolved.galaxy();
            var positions = resolved.positions();
            for (GalaxyData.StarData star : galaxy.stars()) {
                if (!denseLocalAtmosphere) {
                    if (star.visual().glow()) {
                        renderStarGlow(poseStack, bufferSource, star, positions.get(star.id()), observerSpace,
                                suns, timeDays, resolved.renderScale(star.id()), sunVisibility);
                    }
                }
                renderGlowBodies(poseStack, bufferSource, star.bodies(), positions, resolved.renderScales(),
                        observerSpace, suns, timeDays);
            }
        }
    }

    private static void renderSorted(PoseStack poseStack, MultiBufferSource bufferSource,
                                     List<ResolvedGalaxy> resolvedGalaxies, SpaceVec3 observerSpace,
                                     List<SpaceVec3> suns, double timeDays,
                                     Entity observer, Camera camera, Quaternionf skyOrientation, float timeSeconds,
                                     float partialTick) {
        SpaceVec3 observerUniverse = CelestialObserver.universePosition(observer, partialTick);
        Vector3f cameraForward = new Vector3f((float) camera.getLookVector().x,
                (float) camera.getLookVector().y, (float) camera.getLookVector().z);
        new Quaternionf(skyOrientation).conjugate().transform(cameraForward).normalize();
        drawCount = 0;
        for (ResolvedGalaxy resolved : resolvedGalaxies) {
            GalaxyData galaxy = resolved.galaxy();
            var positions = resolved.positions();
            for (GalaxyData.StarData star : galaxy.stars()) {
                SpaceVec3 starPosition = positions.get(star.id());
                if (starPosition != null) {
                    SpaceVec3 sourcePosition = resolved.sourcePositions().get(star.id());
                    double starScale = resolved.renderScale(star.id());
                    addDraw(distance(sourcePosition, observerUniverse), star, null,
                            starPosition, starScale, false);
                }
                addBodyDraws(star.bodies(), resolved, observerUniverse, observerSpace);
                addBodyDraws(
                        com.encdata.astronautics.space.CometManager.visitorsOf(star.id()),
                        resolved, observerUniverse, observerSpace);
            }
        }
        sortDraws(drawCount);
        try {
            for (int index = 0; index < drawCount; index++) {
                SortedDraw draw = draws[index];
                clearDepth();
                if (draw.star != null) {
                    GalaxyData.StarData star = draw.star;
                    renderAtmosphereBody(poseStack, bufferSource, draw.position, star.radius(),
                            star.visual(), observerSpace, suns, draw.scale);
                    flushCelestialBuffers(bufferSource);
                    renderStar(poseStack, bufferSource, star, draw.position, observerSpace,
                            observer, skyOrientation, cameraForward, timeSeconds, draw.scale, suns, timeDays);
                } else {
                    renderBody(new CelestialBodyRenderContext(poseStack, bufferSource, draw.body,
                            draw.position, observerSpace, suns, timeDays, draw.scale,
                            CelestialBodyRenderContext.RenderView.SKY), draw.defaultBodyVisible);
                }
                flushCelestialBuffers(bufferSource);
            }
        } finally {
            for (int index = 0; index < drawCount; index++) draws[index].clear();
        }
    }

    private static void addBodyDraws(Iterable<CelestialBodyData> bodies,
                                     ResolvedGalaxy resolved, SpaceVec3 observerUniverse,
                                     SpaceVec3 observerSpace) {
        for (CelestialBodyData body : bodies) {
            if (!isObserverBody(body)) {
                SpaceVec3 position = resolved.positions().get(body.id());
                if (position != null) {
                    SpaceVec3 sourcePosition = resolved.sourcePositions().get(body.id());
                    double bodyScale = resolved.renderScales().getOrDefault(body.id(), 1.0);
                    boolean defaultRenderer = AstronauticsClientApi.celestialBodyRenderer(body.typeId()) == null;
                    boolean defaultBodyVisible = defaultRenderer && isPlanetVisible(position,
                            body.radius() * bodyScale, body.visual(), observerSpace, bodyScale);
                    if (!defaultRenderer || defaultBodyVisible) {
                        addDraw(distance(sourcePosition, observerUniverse), null, body,
                                position, bodyScale, defaultBodyVisible);
                    }
                }
            }
            addBodyDraws(body.bodies(), resolved, observerUniverse, observerSpace);
        }
    }

    private static void addDraw(double distance, GalaxyData.StarData star, CelestialBodyData body,
                                SpaceVec3 position, double scale, boolean defaultBodyVisible) {
        ensureDrawCapacity(drawCount + 1);
        draws[drawCount++].set(distance, star, body, position, scale, defaultBodyVisible);
    }

    private static void ensureDrawCapacity(int required) {
        if (draws.length >= required) return;
        int oldCapacity = draws.length;
        int capacity = Math.max(required, Math.max(16, oldCapacity * 2));
        SortedDraw[] expanded = new SortedDraw[capacity];
        System.arraycopy(draws, 0, expanded, 0, oldCapacity);
        for (int index = oldCapacity; index < capacity; index++) expanded[index] = new SortedDraw();
        draws = expanded;
        drawSortBuffer = new SortedDraw[capacity];
    }

    private static void sortDraws(int count) {
        SortedDraw[] source = draws;
        SortedDraw[] destination = drawSortBuffer;
        for (int width = 1; width < count; width = width > count / 2 ? count : width * 2) {
            for (int start = 0; start < count; start += width * 2) {
                int middle = Math.min(start + width, count);
                int end = Math.min(start + width * 2, count);
                int left = start;
                int right = middle;
                int output = start;
                while (left < middle && right < end) {
                    if (Double.compare(source[left].distance, source[right].distance) >= 0) {
                        destination[output++] = source[left++];
                    } else {
                        destination[output++] = source[right++];
                    }
                }
                while (left < middle) destination[output++] = source[left++];
                while (right < end) destination[output++] = source[right++];
            }
            SortedDraw[] swap = source;
            source = destination;
            destination = swap;
        }
        if (source != draws) System.arraycopy(source, 0, draws, 0, count);
    }

    private static final class SortedDraw {
        private double distance;
        private GalaxyData.StarData star;
        private CelestialBodyData body;
        private SpaceVec3 position;
        private double scale;
        private boolean defaultBodyVisible;

        private void set(double distance, GalaxyData.StarData star, CelestialBodyData body,
                         SpaceVec3 position, double scale, boolean defaultBodyVisible) {
            this.distance = distance;
            this.star = star;
            this.body = body;
            this.position = position;
            this.scale = scale;
            this.defaultBodyVisible = defaultBodyVisible;
        }

        private void clear() {
            star = null;
            body = null;
            position = null;
        }
    }

    private static double distance(SpaceVec3 position, SpaceVec3 observerSpace) {
        if (position == null) return Double.NEGATIVE_INFINITY;
        return Math.hypot(Math.hypot(position.x() - observerSpace.x(),
                        position.y() - observerSpace.y()),
                position.z() - observerSpace.z());
    }

    private static void clearDepth() {
        RenderSystem.depthMask(true);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    private static void renderStar(PoseStack poseStack, MultiBufferSource bufferSource, GalaxyData.StarData star,
                                   SpaceVec3 position, SpaceVec3 observerSpace, Entity observer,
                                   Quaternionf skyOrientation, Vector3f cameraForward, float timeSeconds,
                                   double scale, List<SpaceVec3> suns, double timeDays) {
        Vector3f direction = new Vector3f((float) (position.x() - observerSpace.x()),
                (float) (position.y() - observerSpace.y()),
                (float) (position.z() - observerSpace.z()));
        Vector3f transmission = new Vector3f(1.0f);
        if (direction.lengthSquared() > 1.0e-8f) {
            skyOrientation.transform(direction).normalize();
            transmission = AtmosphericLightTransmission.transmittance(observer, direction);
        }
        float fade = vanillaSunFade(observer);
        var renderer = AstronauticsClientApi.stellarObjectRenderer(star.typeId());
        if (renderer == null) {
            CelestialSunRenderer.render(poseStack, bufferSource, star, position,
                    observerSpace, false, cameraForward, timeSeconds, transmission, scale, fade);
        } else if (fade > 0.0f) {
            renderer.render(new StellarObjectRenderContext(poseStack, bufferSource, star, position,
                    observerSpace, suns, timeDays, scale, cameraForward, timeSeconds,
                    new Vector3f(transmission).mul(fade), false, StellarObjectRenderContext.RenderView.SKY));
        }
    }

    private static void renderStarGlow(PoseStack poseStack, MultiBufferSource bufferSource,
                                       GalaxyData.StarData star, SpaceVec3 position,
                                       SpaceVec3 observerSpace, List<SpaceVec3> suns,
                                       double timeDays, double scale, float fade) {
        if (fade <= 0.0f) return;
        var renderer = AstronauticsClientApi.stellarObjectRenderer(star.typeId());
        StellarObjectRenderContext context = new StellarObjectRenderContext(poseStack, bufferSource, star,
                position, observerSpace, suns, timeDays, scale, null, 0.0f, new Vector3f(fade), true,
                StellarObjectRenderContext.RenderView.SKY);
        if (renderer == null || !renderer.renderGlow(context)) {
            CelestialSunRenderer.render(poseStack, bufferSource, star, position,
                    observerSpace, true, null, 0.0f, new Vector3f(1.0f), scale, fade);
        }
    }

    private static float applyGroundHaze(Entity observer, SpaceVec3 observerSpace,
                                         List<ResolvedGalaxy> galaxies, float partialTick) {
        if (SpaceConstants.isSpace(observer.level())) return 1.0f;
        CelestialBodyData body = SpaceCatalog.bodyForDimension(observer.level().dimension()).orElse(null);
        if (body == null) return 1.0f;
        float strength = (float) PlanetTransitions.groundHaze(body,
                CelestialObserver.renderAltitude(observer, partialTick));
        if (strength <= 0.0f) return 1.0f;
        for (ResolvedGalaxy resolved : galaxies) {
            SpaceVec3 position = resolved.positions().get(body.id());
            if (position == null) continue;
            float[] fog = RenderSystem.getShaderFogColor();
            CelestialLighting.setGroundHaze(position, observerSpace, strength,
                    body.visual().atmosphere().enabled() ? 1.0f : 0.0f, new Vector3f(fog[0], fog[1], fog[2]));
            break;
        }
        return vanillaSunFade(observer);
    }

    private static float vanillaSunFade(Entity observer) {
        if (SpaceCatalog.usesCustomSkybox(observer.level().dimension())) return 1.0f;
        return 1.0f - CelestialLighting.groundHaze();
    }

    private static void flushCelestialBuffers(MultiBufferSource bufferSource) {
        if (bufferSource instanceof MultiBufferSource.BufferSource source) {
            source.endBatch();
        }
    }

    private static boolean hasDenseLocalAtmosphere(Entity observer, float partialTick) {
        return SpaceCatalog.bodyForDimension(observer.level().dimension())
                .map(body -> body.visual().atmosphere().density() >= 0.30f
                        && AtmosphereClientEvents.localAtmosphereStrength(observer,
                        CelestialObserver.renderAltitude(observer, partialTick)) >= 0.80f)
                .orElse(false);
    }

    private static void renderGlowBodies(PoseStack poseStack, MultiBufferSource bufferSource,
                                         Iterable<CelestialBodyData> bodies,
                                         Map<ResourceLocation, SpaceVec3> positions,
                                         Map<ResourceLocation, Double> scales,
                                         SpaceVec3 observerSpace, List<SpaceVec3> suns, double timeDays) {
        for (CelestialBodyData body : bodies) {
            if (!isObserverBody(body)) {
                SpaceVec3 position = positions.get(body.id());
                if (position != null) {
                    renderGlowBody(new CelestialBodyRenderContext(poseStack, bufferSource, body,
                            position, observerSpace, suns, timeDays,
                            scales.getOrDefault(body.id(), 1.0),
                            CelestialBodyRenderContext.RenderView.SKY));
                }
            }
            renderGlowBodies(poseStack, bufferSource, body.bodies(), positions, scales,
                    observerSpace, suns, timeDays);
        }
    }

    private static void renderAtmosphereBody(PoseStack poseStack, MultiBufferSource bufferSource,
                                             SpaceVec3 position, double radius,
                                             CelestialVisualData visual,
                                             SpaceVec3 observerSpace, List<SpaceVec3> suns, double scale) {
        renderAtmosphereBody(poseStack, bufferSource, position, radius, visual, observerSpace, suns, scale,
                false, false);
    }

    private static void renderAtmosphereBody(PoseStack poseStack, MultiBufferSource bufferSource,
                                             SpaceVec3 position, double radius,
                                             CelestialVisualData visual,
                                             SpaceVec3 observerSpace, List<SpaceVec3> suns, double scale,
                                             boolean visibilityKnown, boolean visible) {
        radius *= scale;
        if (!visual.atmosphere().enabled()
                || !(visibilityKnown ? visible : isPlanetVisible(position, radius, visual, observerSpace, scale))) return;
        CelestialAtmosphereRenderer.render(poseStack, bufferSource, position, radius, visual,
                observerSpace, suns, scale);
    }

    static void renderBody(CelestialBodyRenderContext context) {
        renderBody(context, false);
    }

    private static void renderBody(CelestialBodyRenderContext context, boolean defaultBodyVisible) {
        var renderer = AstronauticsClientApi.celestialBodyRenderer(context.body().typeId());
        boolean visible = false;
        if (renderer != null) {
            renderer.render(context);
            if (context.renderView() == CelestialBodyRenderContext.RenderView.NAVIGATION) {
                if (!renderer.renderGlow(context)) renderDefaultGlow(context);
            }
        } else {
            visible = defaultBodyVisible || isPlanetVisible(context.position(),
                    context.body().radius() * context.renderScale(), context.body().visual(),
                    context.observerPosition(), context.renderScale());
            if (visible) renderDefaultBody(context);
        }
        if (context.bufferSource() instanceof MultiBufferSource.BufferSource source) source.endBatch();
        CelestialVisualData visual = context.body().visual();
        renderAtmosphereBody(context.poseStack(), context.bufferSource(), context.position(),
                context.body().radius(), visual, context.observerPosition(), context.suns(), context.renderScale(),
                renderer == null, visible);
    }

    private static void renderGlowBody(CelestialBodyRenderContext context) {
        var renderer = AstronauticsClientApi.celestialBodyRenderer(context.body().typeId());
        if (renderer == null || !renderer.renderGlow(context)) {
            renderDefaultGlow(context);
        }
    }

    private static void renderDefaultGlow(CelestialBodyRenderContext context) {
        CelestialVisualData visual = context.body().visual();
        double radius = context.body().radius() * context.renderScale();
        if (!visual.glow() || !isPlanetVisible(context.position(), radius, visual,
                context.observerPosition(), context.renderScale())) return;
        CelestialSurfaceRenderer.renderBodyPass(context.poseStack(), context.bufferSource(), context.position(),
                radius, visual, context.observerPosition(), context.suns(), context.timeDays(),
                true, true, false);
    }

    private static void renderDefaultBody(CelestialBodyRenderContext context) {
        PoseStack poseStack = context.poseStack();
        MultiBufferSource bufferSource = context.bufferSource();
        SpaceVec3 position = context.position();
        double radius = context.body().radius();
        CelestialVisualData visual = context.body().visual();
        SpaceVec3 observerSpace = context.observerPosition();
        List<SpaceVec3> suns = context.suns();
        double timeDays = context.timeDays();
        double scale = context.renderScale();
        radius *= scale;
        CelestialFeatureRenderer.renderRings(poseStack, bufferSource, position, radius, visual,
                observerSpace, suns, timeDays, false, scale, context.body().mass(), context.body().radius(),
                context.body().environment().gravity());
        CelestialSurfaceRenderer.renderBodyPass(poseStack, bufferSource, position, radius, visual,
                observerSpace, suns, timeDays, false, false, false);
        if (visual.emissiveTexture().isPresent()) {
            CelestialSurfaceRenderer.renderBodyPass(poseStack, bufferSource, position, radius, visual,
                    observerSpace, suns, timeDays, true, false, true);
        }
        CelestialFeatureRenderer.renderCloudLayers(poseStack, bufferSource, position, radius, visual,
                observerSpace, suns, timeDays, scale);
        CelestialFeatureRenderer.renderRings(poseStack, bufferSource, position, radius, visual,
                observerSpace, suns, timeDays, true, scale, context.body().mass(), context.body().radius(),
                context.body().environment().gravity());
        if (context.renderView() == CelestialBodyRenderContext.RenderView.NAVIGATION && visual.glow()) {
            CelestialSurfaceRenderer.renderBodyPass(poseStack, bufferSource, position, radius, visual,
                    observerSpace, suns, timeDays, true, true, false);
        }
    }

    private static boolean isPlanetVisible(SpaceVec3 position, double radius,
                                           CelestialVisualData visual,
                                           SpaceVec3 observerSpace, double renderScale) {
        if (position == null) return false;

        if (celestialSkyActive()) return true;
        double atmosphereRadius = visual.atmosphere().enabled()
                ? visual.atmosphere().height() + visual.atmosphere().radiusOffset()
                : 0.0;
        double ringRadius = 0.0;
        for (var ring : visual.geometry().rings()) {
            ringRadius = Math.max(ringRadius, ring.outerRadius() * renderScale);
        }
        double bound = Math.max(1.0e-6, Math.max(radius + atmosphereRadius, ringRadius));
        SpaceVec3 relative = position.subtract(observerSpace);

        double distanceSquared = relative.x() * relative.x()
                + relative.y() * relative.y() + relative.z() * relative.z();
        if (distanceSquared <= bound * bound) return true;

        double centerX = relative.x();
        double centerY = relative.y();
        double centerZ = relative.z();
        double clipW = CLIP_MATRIX.m03() * centerX + CLIP_MATRIX.m13() * centerY
                + CLIP_MATRIX.m23() * centerZ + CLIP_MATRIX.m33();
        double wExtent = bound * (Math.abs(CLIP_MATRIX.m03())
                + Math.abs(CLIP_MATRIX.m13()) + Math.abs(CLIP_MATRIX.m23()));
        if (clipW - wExtent <= 0.0) return true;

        return !outsideClipPlane(centerX, centerY, centerZ, bound,
                CLIP_MATRIX.m00() + CLIP_MATRIX.m03(),
                CLIP_MATRIX.m10() + CLIP_MATRIX.m13(),
                CLIP_MATRIX.m20() + CLIP_MATRIX.m23(),
                CLIP_MATRIX.m30() + CLIP_MATRIX.m33())
                && !outsideClipPlane(centerX, centerY, centerZ, bound,
                CLIP_MATRIX.m03() - CLIP_MATRIX.m00(),
                CLIP_MATRIX.m13() - CLIP_MATRIX.m10(),
                CLIP_MATRIX.m23() - CLIP_MATRIX.m20(),
                CLIP_MATRIX.m33() - CLIP_MATRIX.m30())
                && !outsideClipPlane(centerX, centerY, centerZ, bound,
                CLIP_MATRIX.m01() + CLIP_MATRIX.m03(),
                CLIP_MATRIX.m11() + CLIP_MATRIX.m13(),
                CLIP_MATRIX.m21() + CLIP_MATRIX.m23(),
                CLIP_MATRIX.m31() + CLIP_MATRIX.m33())
                && !outsideClipPlane(centerX, centerY, centerZ, bound,
                CLIP_MATRIX.m03() - CLIP_MATRIX.m01(),
                CLIP_MATRIX.m13() - CLIP_MATRIX.m11(),
                CLIP_MATRIX.m23() - CLIP_MATRIX.m21(),
                CLIP_MATRIX.m33() - CLIP_MATRIX.m31());
    }

    private static boolean outsideClipPlane(double x, double y, double z, double bound,
                                            double planeX, double planeY, double planeZ, double planeW) {
        double center = planeX * x + planeY * y + planeZ * z + planeW;
        double extent = bound * (Math.abs(planeX) + Math.abs(planeY) + Math.abs(planeZ));
        double tolerance = Math.ulp(Math.max(Math.abs(center), extent)) * 4.0;
        return center + extent < -tolerance;
    }

    private static boolean celestialSkyActive() {
        Entity observer = Minecraft.getInstance().getCameraEntity();
        return observer != null && SpaceCatalog.usesCustomSkybox(observer.level().dimension());
    }

    static float projectedRadiusPixels(double radius, double distance) {
        if (distance <= 1.0e-6) return Float.MAX_VALUE;
        return (float) (radius / distance * PIXELS_PER_RADIAN);
    }

    static Vector3f viewCenter(PoseStack poseStack) {
        Vector3f center = poseStack.last().pose().getTranslation(new Vector3f());
        return VIEW_MATRIX.transformPosition(center);
    }

    static boolean isObserverBody(CelestialBodyData body) {
        Entity observer = Minecraft.getInstance().getCameraEntity();
        if (observer == null || body.dimension()
                .filter(observer.level().dimension().location()::equals).isEmpty()) return false;

        return SpaceFlightPhysics.logicalAltitude(observer)
                < AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks();
    }

}
