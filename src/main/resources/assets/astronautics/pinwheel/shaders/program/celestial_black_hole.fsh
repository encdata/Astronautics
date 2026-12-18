#veil:buffer veil:camera VeilCamera

in vec3 fragLocalPos;
out vec4 fragColor;

uniform float HorizonRadius;
uniform float DiskInner;
uniform float DiskOuter;
uniform float DiskTilt;
uniform float DiskTemperature;
uniform float Time;
uniform vec3 SunTint;
uniform vec3 CameraLocalPos;

const int MAX_STEPS = 220;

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

float segmentRadiusSquared(vec3 start, vec3 end) {
    vec3 segment = end - start;
    float segmentLengthSquared = dot(segment, segment);
    float t = segmentLengthSquared > 1.0e-8
            ? clamp(-dot(start, segment) / segmentLengthSquared, 0.0, 1.0)
            : 0.0;
    vec3 closest = start + segment * t;
    return dot(closest, closest);
}

void main() {
    float box = DiskOuter * 1.15;
    bool cameraInside = all(lessThan(abs(CameraLocalPos), vec3(box)));
    if (cameraInside == gl_FrontFacing) discard;

    float unit = max(HorizonRadius, 0.0001);
    float inner = DiskInner / unit;
    float outer = DiskOuter / unit;
    vec3 diskNormal = normalize(vec3(0.0, cos(DiskTilt), sin(DiskTilt)));
    vec3 axisA = normalize(cross(diskNormal, vec3(1.0, 0.0, 0.0)));
    vec3 axisB = cross(diskNormal, axisA);

    vec3 rayVector = fragLocalPos - CameraLocalPos;
    float rayLengthSquared = dot(rayVector, rayVector);
    vec3 fallbackDirection = length(CameraLocalPos) > 1.0e-6
            ? normalize(-CameraLocalPos) : vec3(0.0, 0.0, -1.0);
    vec3 viewDir = rayLengthSquared > 1.0e-12
            ? rayVector * inversesqrt(rayLengthSquared) : fallbackDirection;
    vec3 safeDirection = vec3(
            abs(viewDir.x) > 1.0e-6 ? viewDir.x : (viewDir.x < 0.0 ? -1.0e-6 : 1.0e-6),
            abs(viewDir.y) > 1.0e-6 ? viewDir.y : (viewDir.y < 0.0 ? -1.0e-6 : 1.0e-6),
            abs(viewDir.z) > 1.0e-6 ? viewDir.z : (viewDir.z < 0.0 ? -1.0e-6 : 1.0e-6));
    vec3 inverseDirection = 1.0 / safeDirection;
    vec3 firstBoxHit = (vec3(-box) - CameraLocalPos) * inverseDirection;
    vec3 secondBoxHit = (vec3(box) - CameraLocalPos) * inverseDirection;
    vec3 nearBoxHit = min(firstBoxHit, secondBoxHit);
    float entryDistance = max(max(nearBoxHit.x, nearBoxHit.y), nearBoxHit.z);
    float rayStart = max(entryDistance, 0.0);
    vec3 pos = (CameraLocalPos + viewDir * rayStart) / unit;
    vec3 dir = viewDir;
    float h2 = dot(cross(pos, dir), cross(pos, dir));
    float pixelFootprint = max(length(dFdx(fragLocalPos)), length(dFdy(fragLocalPos))) / unit;

    vec3 glow = vec3(0.0);
    float transmit = 1.0;
    bool absorbed = length(CameraLocalPos) <= unit;
    float limit = outer * 1.25;

    for (int i = 0; i < MAX_STEPS; i++) {
        float r = length(pos);
        if (r < 1.0) {
            absorbed = true;
            break;
        }
        if (r > limit && dot(pos, dir) > 0.0) break;

        float dt = clamp(0.03 + 0.06 * (r - 1.0), 0.025, 1.1);
        float curvature = 1.5 * h2 / (r * r * r * r);
        dt = min(dt, sqrt(0.005 / max(curvature, 1.0e-5)));
        float side0 = dot(pos, diskNormal);
        float planeSpeed = abs(dot(dir, diskNormal));
        float radialPosition = length(pos - diskNormal * side0);
        float diskThickness = max(0.02, radialPosition * 0.025);
        if (radialPosition > inner && radialPosition < outer
                && abs(side0) < diskThickness * 3.0 + dt * planeSpeed) {
            dt = min(dt, max(0.005, diskThickness * 0.5 / max(planeSpeed, 0.05)));
        }
        vec3 accel = -1.5 * h2 * pos / (r * r * r * r * r);
        vec3 newDir = normalize(dir + accel * dt);
        vec3 newPos = pos + newDir * dt;
        bool hitsHorizon = segmentRadiusSquared(pos, newPos) < 1.0;

        vec3 hit = (pos + newPos) * 0.5;
        float diskHeight = dot(hit, diskNormal);
        hit -= diskNormal * diskHeight;
        float rq = length(hit);
        float sampleThickness = max(0.02, rq * 0.025);
        if (rq > inner && rq < outer && abs(diskHeight) < sampleThickness * 3.0) {
            float edge = smoothstep(inner, inner * 1.12, rq)
                    * (1.0 - smoothstep(outer * 0.72, outer, rq));
            float profile = pow(inner / rq, 0.75)
                    * pow(max(1.0 - sqrt(inner / rq), 0.0), 0.25) * 2.2;
            vec3 orbit = normalize(cross(diskNormal, hit));
            float beta = min(sqrt(0.5 / rq), 0.6);
            float cosTheta = dot(orbit, -newDir);
            float gamma = inversesqrt(1.0 - beta * beta);
            float doppler = 1.0 / (gamma * (1.0 - beta * cosTheta));
            float gravRed = sqrt(max(1.0 - 1.0 / rq, 0.02));
            float shift = doppler * gravRed;
            float angle = atan(dot(hit, axisB), dot(hit, axisA));
            float spin = Time * 0.35 * pow(inner / rq, 1.5);
            float phaseFootprint = pixelFootprint / max(rq, inner);
            float broadStreakFade = 1.0 - smoothstep(2.0, 6.0,
                    phaseFootprint * sqrt(106.0));
            float fineStreakFade = 1.0 - smoothstep(2.0, 6.0,
                    phaseFootprint * sqrt(562.0));
            float streak = 0.72
                    + 0.18 * sin(angle * 5.0 - spin * 6.0 + log(rq) * 9.0) * broadStreakFade
                    + 0.10 * sin(angle * 11.0 + spin * 9.0 - log(rq) * 21.0) * fineStreakFade;
            vec3 tint = blackbody(DiskTemperature * pow(profile / 2.2, 0.5) * shift + 800.0);
            float brightness = profile * pow(shift, 3.0) * streak;
            float density = exp(-0.5 * pow(diskHeight / sampleThickness, 2.0));
            float opacity = clamp(edge * (1.0 - exp(-density * dt / sampleThickness)), 0.0, 1.0);
            glow += tint * brightness * opacity * transmit;
            transmit *= 1.0 - opacity;
            if (transmit < 0.01) break;
        }
        if (hitsHorizon) {
            absorbed = true;
            break;
        }
        pos = newPos;
        dir = newDir;
    }

    float alpha = absorbed ? 1.0 : 1.0 - transmit;
    if (alpha < 0.002) discard;
    fragColor = vec4(toneMap(glow * SunTint), clamp(alpha, 0.0, 1.0));
}
