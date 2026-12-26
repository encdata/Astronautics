in vec3 fragLocalPos;
out vec4 fragColor;

uniform float HorizonRadius;
uniform float DiskInner;
uniform float DiskOuter;
uniform float DiskTilt;
uniform float DiskTemperature;
uniform float Spin;
uniform float Time;
uniform float ShadowPass;
uniform vec3 SunTint;
uniform vec3 CameraLocalPos;

const int MAX_STEPS = 128;

float diskHash(vec2 cell) {
    uvec2 key = uvec2(ivec2(cell));
    uint hash = key.x * 1664525u + key.y * 1013904223u + 0x9e3779b9u;
    hash ^= hash >> 16u;
    hash *= 2246822519u;
    hash ^= hash >> 13u;
    return float(hash) * (1.0 / 4294967295.0);
}

float diskNoise(vec2 point) {
    vec2 cell = floor(point);
    vec2 blend = fract(point);
    blend = blend * blend * (3.0 - 2.0 * blend);
    float a = diskHash(cell);
    float b = diskHash(cell + vec2(1.0, 0.0));
    float c = diskHash(cell + vec2(0.0, 1.0));
    float d = diskHash(cell + vec2(1.0, 1.0));
    return mix(mix(a, b, blend.x), mix(c, d, blend.x), blend.y);
}

float diskDensityProfile(float radius, float diskInner, float diskOuter) {
    float radialFraction = clamp((radius - diskInner) / max(diskOuter - diskInner, 0.001), 0.0, 1.0);
    float effectiveRadius = 1.0 - radialFraction * 0.5;
    float alpha = 4.0;
    float beta = 0.9;
    float normalization = pow(alpha + beta, alpha + beta)
            / (pow(alpha, alpha) * pow(beta, beta));
    return normalization * pow(effectiveRadius, alpha) * pow(1.0 - effectiveRadius, beta);
}

float diskTurbulence(vec2 point) {
    return diskNoise(point) * 0.57
            + diskNoise(point * 2.03 + vec2(7.1, 3.7)) * 0.29
            + diskNoise(point * 4.06 + vec2(2.9, 11.3)) * 0.14;
}

float diskTemperatureAt(float radius, float diskInner) {
    float radiusRatio = max(radius / diskInner, 1.0);
    float inverseRatio = 1.0 / radiusRatio;
    float fluxProfile = pow(inverseRatio, 3.0)
            * max(1.0 - sqrt(inverseRatio), 0.000001);
    return DiskTemperature * pow(fluxProfile / 0.05665278, 0.25);
}

vec3 blackbody(float kelvin) {
    float t = clamp(kelvin, 1000.0, 40000.0) / 100.0;
    float r = t <= 66.0 ? 1.0 : clamp(1.2929362 * pow(t - 60.0, -0.1332047), 0.0, 1.0);
    float g = t <= 66.0 ? clamp(0.3900816 * log(t) - 0.6318414, 0.0, 1.0)
                        : clamp(1.1298909 * pow(t - 60.0, -0.0755148), 0.0, 1.0);
    float b = t >= 66.0 ? 1.0 : (t <= 19.0 ? 0.0 : clamp(0.5432068 * log(t - 10.0) - 1.1962541, 0.0, 1.0));
    return vec3(r, g, b);
}

vec3 toneMap(vec3 color) {
    return clamp((color * (2.51 * color + 0.03))
            / (color * (2.43 * color + 0.59) + 0.14), 0.0, 1.0);
}

vec4 dualMultiply(vec4 first, vec4 second) {
    return vec4(first.x * second.x, first.x * second.yzw + second.x * first.yzw);
}

vec4 dualDivide(vec4 numerator, vec4 denominator) {
    float value = numerator.x / denominator.x;
    return vec4(value, (numerator.yzw - value * denominator.yzw) / denominator.x);
}

vec4 dualSquareRoot(vec4 value) {
    float root = sqrt(max(value.x, 0.0));
    return vec4(root, value.yzw * (0.5 / max(root, 1.0e-8)));
}

float kerrRadius(vec3 position, float spin) {
    float spinSquared = spin * spin;
    float w = dot(position, position) - spinSquared;
    return sqrt(max(0.5 * w + sqrt(max(0.25 * w * w
            + spinSquared * position.z * position.z, 0.0)), 0.0));
}

void geodesic(vec3 q, vec3 p, float pt, out vec3 dq, out vec3 dp) {
    float spin = Spin;
    float spinSquared = spin * spin;
    vec4 x = vec4(q.x, 1.0, 0.0, 0.0);
    vec4 y = vec4(q.y, 0.0, 1.0, 0.0);
    vec4 z = vec4(q.z, 0.0, 0.0, 1.0);
    vec4 w = dualMultiply(x, x) + dualMultiply(y, y) + dualMultiply(z, z)
            - vec4(spinSquared, 0.0, 0.0, 0.0);
    vec4 radiusSquared = 0.5 * w + dualSquareRoot(0.25 * dualMultiply(w, w)
            + spinSquared * dualMultiply(z, z));
    vec4 radius = dualSquareRoot(radiusSquared);
    vec4 metric = dualDivide(2.0 * dualMultiply(radiusSquared, radius),
            dualMultiply(radiusSquared, radiusSquared) + spinSquared * dualMultiply(z, z));
    vec4 denominator = radiusSquared + vec4(spinSquared, 0.0, 0.0, 0.0);
    vec4 nullX = dualDivide(dualMultiply(radius, x) + spin * y, denominator);
    vec4 nullY = dualDivide(dualMultiply(radius, y) - spin * x, denominator);
    vec4 nullZ = dualDivide(z, radius);
    float contraction = -pt + nullX.x * p.x + nullY.x * p.y + nullZ.x * p.z;
    float metricContraction = metric.x * contraction;
    dq = p - metricContraction * vec3(nullX.x, nullY.x, nullZ.x);
    dp = 0.5 * metric.yzw * contraction * contraction
            + metricContraction * (p.x * nullX.yzw + p.y * nullY.yzw + p.z * nullZ.yzw);
}

void kerrRungeKuttaStep(vec3 position, vec3 momentum, float timeMomentum, float affineStep,
                        out vec3 nextPosition, out vec3 nextMomentum) {
    vec3 k1PositionRate;
    vec3 k1MomentumRate;
    vec3 k2PositionRate;
    vec3 k2MomentumRate;
    vec3 k3PositionRate;
    vec3 k3MomentumRate;
    vec3 k4PositionRate;
    vec3 k4MomentumRate;
    geodesic(position, momentum, timeMomentum, k1PositionRate, k1MomentumRate);
    geodesic(position + 0.5 * affineStep * k1PositionRate,
            momentum + 0.5 * affineStep * k1MomentumRate, timeMomentum,
            k2PositionRate, k2MomentumRate);
    geodesic(position + 0.5 * affineStep * k2PositionRate,
            momentum + 0.5 * affineStep * k2MomentumRate, timeMomentum,
            k3PositionRate, k3MomentumRate);
    geodesic(position + affineStep * k3PositionRate,
            momentum + affineStep * k3MomentumRate, timeMomentum,
            k4PositionRate, k4MomentumRate);
    nextPosition = position + affineStep / 6.0
            * (k1PositionRate + 2.0 * k2PositionRate + 2.0 * k3PositionRate + k4PositionRate);
    nextMomentum = momentum + affineStep / 6.0
            * (k1MomentumRate + 2.0 * k2MomentumRate + 2.0 * k3MomentumRate + k4MomentumRate);
}

float kerrInnermostStableOrbit(float spin) {
    float spinSquared = spin * spin;
    float z1 = 1.0 + pow(1.0 - spinSquared, 1.0 / 3.0)
            * (pow(1.0 + spin, 1.0 / 3.0) + pow(1.0 - spin, 1.0 / 3.0));
    float z2 = sqrt(3.0 * spinSquared + z1 * z1);
    return 3.0 + z2 - sign(spin) * sqrt(max((3.0 - z1)
            * (3.0 + z1 + 2.0 * z2), 0.0));
}

float kerrDiskShift(float radius, float spin, float energy, float angularMomentum) {
    float orbitRadius = max(radius, kerrInnermostStableOrbit(spin));
    float rootRadius = sqrt(orbitRadius);
    float radiusToThreeHalves = orbitRadius * rootRadius;
    float orbitalDenominator = max(radiusToThreeHalves - 3.0 * rootRadius + 2.0 * spin, 1.0e-6);
    float timeComponent = (radiusToThreeHalves + spin)
            / (pow(orbitRadius, 0.75) * sqrt(orbitalDenominator));
    float angularVelocity = 1.0 / max(radiusToThreeHalves + spin, 1.0e-6);
    return energy / max(timeComponent * (energy - angularVelocity * angularMomentum), 1.0e-4);
}

void initializePhoton(vec3 position, vec3 viewDirection, float spin,
                      float radialScale, out vec3 momentum, out vec4 photonState) {
    momentum = -normalize(viewDirection);
    float radius = kerrRadius(position, spin);
    float radiusSquared = radius * radius;
    float denominator = radiusSquared + spin * spin;
    vec3 nullVector = vec3((radius * position.x + spin * position.y) / denominator,
            (radius * position.y - spin * position.x) / denominator,
            position.z / max(radius, 1.0e-6));
    float metric = 2.0 * radius * radius * radius
            / max(radiusSquared * radiusSquared + spin * spin * position.z * position.z, 1.0e-6);
    float contraction = dot(nullVector, momentum);
    float timeTerm = metric * contraction;
    float discriminant = (1.0 + metric) * dot(momentum, momentum)
            - metric * contraction * contraction;
    float timeMomentum = (timeTerm - sqrt(max(discriminant, 1.0e-6))) / (1.0 + metric);
    photonState = vec4(timeMomentum, -timeMomentum,
            position.x * momentum.y - position.y * momentum.x, radius <= radialScale ? 1.0 : 0.0);
}

void initializeRay(vec3 fragmentPosition, vec3 cameraPosition, float box, float diskTilt,
                   out vec3 position, out vec3 viewDirection) {
    vec3 diskNormal = normalize(vec3(0.0, cos(diskTilt), sin(diskTilt)));
    vec3 axisA = normalize(cross(diskNormal, vec3(1.0, 0.0, 0.0)));
    vec3 axisB = cross(diskNormal, axisA);
    vec3 rayVector = fragmentPosition - cameraPosition;
    float rayLengthSquared = dot(rayVector, rayVector);
    vec3 fallbackDirection = length(cameraPosition) > 1.0e-6
            ? normalize(-cameraPosition) : vec3(0.0, 0.0, -1.0);
    vec3 viewDir = rayLengthSquared > 1.0e-12
            ? rayVector * inversesqrt(rayLengthSquared) : fallbackDirection;
    vec3 safeDirection = vec3(
            abs(viewDir.x) > 1.0e-6 ? viewDir.x : (viewDir.x < 0.0 ? -1.0e-6 : 1.0e-6),
            abs(viewDir.y) > 1.0e-6 ? viewDir.y : (viewDir.y < 0.0 ? -1.0e-6 : 1.0e-6),
            abs(viewDir.z) > 1.0e-6 ? viewDir.z : (viewDir.z < 0.0 ? -1.0e-6 : 1.0e-6));
    vec3 inverseDirection = 1.0 / safeDirection;
    vec3 firstBoxHit = (vec3(-box) - cameraPosition) * inverseDirection;
    vec3 secondBoxHit = (vec3(box) - cameraPosition) * inverseDirection;
    vec3 nearBoxHit = min(firstBoxHit, secondBoxHit);
    float entryDistance = max(max(nearBoxHit.x, nearBoxHit.y), nearBoxHit.z);
    float rayStart = max(entryDistance, 0.0);
    vec3 entryPoint = cameraPosition + viewDir * rayStart;
    position = vec3(dot(entryPoint, axisA), dot(entryPoint, axisB),
            dot(entryPoint, diskNormal));
    viewDirection = vec3(dot(viewDir, axisA), dot(viewDir, axisB), dot(viewDir, diskNormal));
}

vec4 integrateFlow(vec3 position, float pathLength, float spin, float radialScale,
                   float diskInner, float diskOuter, float energy, float angularMomentum) {
    float flowHeight = position.z / radialScale;
    float flowRadius = sqrt(max(dot(position.xy, position.xy) - spin * spin, 0.0))
            / radialScale;
    if (flowRadius <= 1.05 || flowRadius >= diskInner * 3.2) return vec4(0.0);

    float flowKerrRadius = max(flowRadius * radialScale, 0.001);
    float angle = atan(position.y, position.x) - atan(spin, flowKerrRadius);
    float flowSpin = Time * 0.28 * pow(diskInner / max(flowRadius, diskInner * 0.65), 1.5);
    float flowMaterialAngle = angle - flowSpin;
    float flowProfile = diskDensityProfile(clamp(flowRadius, diskInner, diskOuter), diskInner, diskOuter);
    vec2 flowPoint = vec2(cos(flowMaterialAngle), sin(flowMaterialAngle)) * 3.4
            + vec2(log(flowRadius / diskInner), 0.0);
    float broadFlowNoise = diskTurbulence(flowPoint);
    float fineFlowNoise = diskTurbulence(flowPoint * 1.75 + vec2(4.7, 1.3));
    float turbulence = clamp(0.72 + (broadFlowNoise - 0.5) * 0.65
            + (fineFlowNoise - 0.5) * 0.28, 0.3, 1.2);
    float baseScaleHeight = max(0.08, flowRadius * mix(0.018, 0.055, flowProfile));
    float flowScaleHeight = baseScaleHeight * mix(0.72, 1.28, broadFlowNoise);
    float heightRatio = flowHeight / flowScaleHeight;
    float verticalMix = max(0.0, 1.0 - abs(heightRatio));
    float flowDensity = exp(-0.5 * heightRatio * heightRatio)
            * (0.25 + 0.75 * verticalMix) * turbulence;
    float flowEdge = smoothstep(1.05, max(1.06, diskInner * 0.9), flowRadius)
            * (1.0 - smoothstep(diskInner * 2.4, diskInner * 3.2, flowRadius));
    float flowStructure = clamp(0.75 + (broadFlowNoise - 0.5) * 0.58
            + (fineFlowNoise - 0.5) * 0.24, 0.0, 1.0);
    float flowOpacity = clamp(flowDensity * flowEdge * pathLength * 0.075, 0.0, 0.3);
    float flowShift = kerrDiskShift(flowRadius * radialScale, spin, energy, angularMomentum);
    float flowTemperature = diskTemperatureAt(max(flowRadius, diskInner), diskInner) * flowShift + 800.0;
    vec3 flowColor = blackbody(flowTemperature) * (0.35 + flowStructure * 1.15)
            * pow(flowShift, 2.0);
    return vec4(flowColor, flowOpacity);
}

float diskStreak(float materialAngle, float radius, float diskInner, float pixelFootprint) {
    float broadNoise = diskTurbulence(vec2(materialAngle * 3.8, log(radius / diskInner) * 1.8));
    float fineNoise = diskTurbulence(vec2(materialAngle * 8.5, log(radius / diskInner) * 4.14 + 4.7));
    float phaseFootprint = pixelFootprint / max(radius, diskInner);
    float broadFade = 1.0 - smoothstep(0.6, 1.5, phaseFootprint * 4.0);
    float fineFade = 1.0 - smoothstep(0.25, 0.65, phaseFootprint * 8.5);
    float brightPatch = smoothstep(0.62, 0.84, broadNoise);
    float streak = 0.82;
    streak += (broadNoise - 0.5) * 0.58 * broadFade;
    streak += brightPatch * 0.28 * broadFade;
    streak += (fineNoise - 0.5) * 0.20 * fineFade;
    return streak;
}

vec4 integrateDiskCrossing(vec3 segmentStart, vec3 segmentEnd, vec4 rayState,
                           vec3 diskBounds) {
    float spin = rayState.x;
    float radialScale = rayState.y;
    float diskInner = rayState.z;
    float diskOuter = rayState.w;
    float pixelFootprint = diskBounds.x;
    float energy = diskBounds.y;
    float angularMomentum = diskBounds.z;
    if (segmentStart.z * segmentEnd.z > 0.0 || segmentStart.z == segmentEnd.z) return vec4(0.0);
    float crossingFraction = segmentStart.z / (segmentStart.z - segmentEnd.z);
    vec3 crossing = mix(segmentStart, segmentEnd, crossingFraction);
    float crossingRadiusM = sqrt(max(dot(crossing.xy, crossing.xy) - spin * spin, 0.0));
    float radius = crossingRadiusM / radialScale;
    if (radius <= diskInner || radius >= diskOuter) return vec4(0.0);

    float diskAngle = atan(crossing.y, crossing.x) - atan(spin, max(crossingRadiusM, 0.001));
    float materialAngle = diskAngle - Time * 0.35 * pow(diskInner / radius, 1.5);
    vec2 edgeDirection = vec2(cos(materialAngle), sin(materialAngle));
    float edgeNoise = diskTurbulence(edgeDirection * 4.0 + vec2(Time * 0.018, -Time * 0.012));
    float fineEdgeNoise = diskTurbulence(edgeDirection * 11.0 + vec2(-Time * 0.031, Time * 0.024));
    float innerEdge = diskInner * (0.98 + edgeNoise * 0.035);
    float outerEdge = diskOuter * (0.87 + edgeNoise * 0.11 + fineEdgeNoise * 0.02);
    float edge = smoothstep(innerEdge, innerEdge + diskInner * 0.08, radius)
            * (1.0 - smoothstep(outerEdge * 0.88, outerEdge, radius));
    float radialDensity = diskDensityProfile(radius, diskInner, diskOuter);
    float streak = diskStreak(materialAngle, radius, diskInner, pixelFootprint);
    float shift = kerrDiskShift(crossingRadiusM, spin, energy, angularMomentum);
    float profile = pow(diskInner / radius, 0.75)
            * pow(max(1.0 - sqrt(diskInner / radius), 0.0), 0.25) * 2.2;
    vec3 diskColor = blackbody(diskTemperatureAt(radius, diskInner) * shift + 800.0);
    float brightness = profile * pow(shift, 2.0) * streak;
    vec4 crossingSample;
    crossingSample.rgb = diskColor * brightness;
    crossingSample.a = clamp(edge * radialDensity * 2.2, 0.0, 0.97);
    return crossingSample;
}

void main() {
    float box = DiskOuter * 1.15;
    float unit = max(HorizonRadius, 0.0001);
    float diskInner = DiskInner / unit;
    float diskOuter = DiskOuter / unit;
    float spin = clamp(Spin, -0.999, 0.999);
    float radialScale = 1.0 + sqrt(max(1.0 - spin * spin, 0.0));
    float coordinateScale = unit / radialScale;
    float pixelFootprint;
    bool cameraInside = all(lessThan(abs(CameraLocalPos), vec3(box)));
    float transmit = 1.0;
    float limit = diskOuter * radialScale * 2.0;
    float radius;
    float positionRateLength;
    float radialDistance;
    float stepLength;
    float radialStep;
    float affineStep;
    float nextRadius;
    float alpha;
    bool rayFinished;
    int stepBudget;
    vec3 glow = vec3(0.0);
    vec3 positionRate;
    vec3 momentumRate;
    vec3 nextQ;
    vec3 nextMomentum;
    vec4 diskSample;
    vec4 flowContribution;
    vec3 position;
    vec3 viewDirection;
    vec3 momentum;
    vec4 photonState;
    vec4 result;

    if (ShadowPass > 0.5) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    if (cameraInside == gl_FrontFacing) discard;
    initializeRay(fragLocalPos, CameraLocalPos, box, DiskTilt, position, viewDirection);
    position /= coordinateScale;
    initializePhoton(position, viewDirection, spin, radialScale, momentum, photonState);
    pixelFootprint = max(length(dFdx(fragLocalPos)), length(dFdy(fragLocalPos))) / unit;
    rayFinished = photonState.w > 0.5;
    stepBudget = int(mix(110.0, 128.0, smoothstep(0.9, 0.999, abs(spin))));
    for (int i = 0; i < MAX_STEPS; i++) {
        if (i < stepBudget && !rayFinished) {
            radius = kerrRadius(position, spin);
            if (radius <= radialScale) {
                photonState.w = 1.0;
                rayFinished = true;
            } else {
                geodesic(position, momentum, photonState.x, positionRate, momentumRate);
                if (radius > limit && dot(position, positionRate) < 0.0) {
                    rayFinished = true;
                } else {
                    positionRateLength = max(length(positionRate), 1.0e-5);
                    radialDistance = max(radius - radialScale, 0.0);
                    stepLength = 0.3 * radialDistance + 0.001;
                    radialStep = 0.06 * radius;
                    if (radialStep < stepLength) stepLength = radialStep;
                    if (stepLength < 0.004) stepLength = 0.004;
                    if (stepLength > 0.45) stepLength = 0.45;

                    affineStep = -stepLength / positionRateLength;
                    kerrRungeKuttaStep(position, momentum, photonState.x, affineStep,
                            nextQ, nextMomentum);
                    flowContribution = integrateFlow(0.5 * (position + nextQ),
                            stepLength / radialScale, spin, radialScale, diskInner, diskOuter,
                            photonState.y, photonState.z);
                    glow += flowContribution.rgb * flowContribution.a * transmit;
                    transmit *= 1.0 - flowContribution.a * 0.6;

                    diskSample = integrateDiskCrossing(position, nextQ,
                            vec4(spin, radialScale, diskInner, diskOuter),
                            vec3(pixelFootprint, photonState.y, photonState.z));
                    if (diskSample.a > 0.0) {
                        glow += diskSample.rgb * diskSample.a * transmit;
                        transmit *= 1.0 - diskSample.a;
                    }

                    nextRadius = kerrRadius(nextQ, spin);
                    if (nextRadius <= radialScale) {
                        photonState.w = 1.0;
                        rayFinished = true;
                    } else if (transmit < 0.01) {
                        rayFinished = true;
                    } else {
                        position = nextQ;
                        momentum = nextMomentum;
                    }
                }
            }
        }
    }

    alpha = 1.0 - transmit;
    result = vec4(glow, clamp(alpha, 0.0, 1.0));
    if (result.a < 0.002) discard;
    fragColor = vec4(toneMap(result.rgb * SunTint), result.a);
}
