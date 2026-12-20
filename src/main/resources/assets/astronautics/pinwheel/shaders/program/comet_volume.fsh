uniform sampler2D SceneDepthSampler;
uniform mat4 CometInvViewProj;
uniform float CometTime;
uniform float CometFrame;
uniform vec4 CometCenter0; uniform vec4 CometSun0; uniform vec4 CometTrail0; uniform vec4 CometBend0; uniform vec4 CometSpin0; uniform vec4 CometInfo0;
uniform vec4 CometCenter1; uniform vec4 CometSun1; uniform vec4 CometTrail1; uniform vec4 CometBend1; uniform vec4 CometSpin1; uniform vec4 CometInfo1;
uniform vec4 CometCenter2; uniform vec4 CometSun2; uniform vec4 CometTrail2; uniform vec4 CometBend2; uniform vec4 CometSpin2; uniform vec4 CometInfo2;
uniform vec4 CometCenter3; uniform vec4 CometSun3; uniform vec4 CometTrail3; uniform vec4 CometBend3; uniform vec4 CometSpin3; uniform vec4 CometInfo3;

in vec2 texCoord;
out vec4 fragColor;

const int COMA_STEPS = 16;
const int TAIL_STEPS = 21;
const int JETS = 6;

float hash13(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}

float noise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = mix(hash13(i), hash13(i + vec3(1.0, 0.0, 0.0)), f.x);
    float b = mix(hash13(i + vec3(0.0, 1.0, 0.0)), hash13(i + vec3(1.0, 1.0, 0.0)), f.x);
    float c = mix(hash13(i + vec3(0.0, 0.0, 1.0)), hash13(i + vec3(1.0, 0.0, 1.0)), f.x);
    float d = mix(hash13(i + vec3(0.0, 1.0, 1.0)), hash13(i + vec3(1.0, 1.0, 1.0)), f.x);
    return mix(mix(a, b, f.y), mix(c, d, f.y), f.z);
}

vec3 comaLight(vec3 rd, float tScene, vec4 center, vec4 sun, vec4 info, vec4 spin, float spinRate, float jitter) {
    vec3 c = center.xyz;
    float rn = center.w;
    vec3 axis = sun.xyz;
    float rc = sun.w;
    float bound = rc * 3.0;
    float tc = dot(c, rd);
    vec3 perp = rd * tc - c;
    float b2 = dot(perp, perp);
    if (b2 >= bound * bound) return vec3(0.0);
    float halfChord = sqrt(bound * bound - b2);
    float t0 = max(tc - halfChord, 0.0);
    float t1 = min(tc + halfChord, tScene);
    if (t1 <= t0) return vec3(0.0);
    float inv = 1.0 / rn;
    float big = sqrt(b2) * inv;
    float bb = sqrt(big * big + 1.0);
    float u0 = atan((t0 - tc) * inv / bb);
    float u1 = atan((t1 - tc) * inv / bb);
    float du = (u1 - u0) / float(COMA_STEPS);
    float radius = rc * inv;
    float seed = info.y;
    float exposure = clamp(length(c) * inv / radius, 0.02, 1.0);
    vec3 jetDir[JETS];
    vec3 jetLag[JETS];
    float jetDotAxis[JETS];
    float jetLagAxis[JETS];
    float jetLagLength[JETS];
    float jetAmp[JETS];
    float jetSharp[JETS];
    vec2 jetPhase[JETS];
    float spinCos = cos(spin.w);
    float spinSin = sin(spin.w);
    float lagScale = spinRate / 0.6;
    for (int j = 0; j < JETS; j++) {
        float fj = float(j);
        vec3 h = vec3(hash13(vec3(seed, fj, 1.7)), hash13(vec3(fj, seed, 4.1)), hash13(vec3(seed + fj, 2.3, fj)));
        vec3 source = normalize(h * 2.0 - 1.0 + 1.0e-4);
        vec3 turned = source * spinCos + cross(spin.xyz, source) * spinSin
                + spin.xyz * (dot(spin.xyz, source) * (1.0 - spinCos));
        jetDir[j] = turned;
        jetLag[j] = cross(spin.xyz, turned);
        jetDotAxis[j] = dot(turned, axis);
        jetLagAxis[j] = dot(jetLag[j], axis);
        jetLagLength[j] = dot(jetLag[j], jetLag[j]);
        float k = hash13(vec3(fj, 9.1, seed));
        jetAmp[j] = (0.8 + 0.4 * k) * (0.55 + 0.45 * sin(CometTime * (0.25 + 0.35 * k) + k * 6.3))
                * smoothstep(-0.25, 0.4, -jetDotAxis[j]);
        float width = 0.05 + 0.06 * hash13(vec3(seed, 3.3, fj));
        jetSharp[j] = 1.0 / (width * width);
        jetPhase[j] = vec2(cos(fj * 1.7), sin(fj * 1.7));
    }
    float phase = 0.3 + 1.6 * pow(max(0.0, -dot(rd, axis)), 6.0);
    vec3 halo = vec3(0.0);
    float jets = 0.0;
    vec3 outer = vec3(0.0);
    for (int i = 0; i < COMA_STEPS; i++) {
        float u = u0 + (float(i) + jitter) * du;
        vec3 p = perp * inv + rd * (bb * tan(u));
        float r = length(p);
        vec3 n = p / max(r, 1.0e-4);
        float cosAxis = dot(n, axis);
        float along = r * cosAxis;
        float shadow = 1.0;
        if (along > 0.0 && along < 120.0) {
            float off = r * sqrt(max(0.0, 1.0 - cosAxis * cosAxis));
            shadow = mix(1.0, smoothstep(0.6, 2.5 + along * 0.25, off), 0.5 * exp(-along / 6.0));
        }
        if (r < 12.0) {
            halo += exp(-max(r - 1.0, 0.0) / 1.3) * (0.35 + 0.65 * smoothstep(-0.4, 1.0, -cosAxis)) * shadow
                    * vec3(0.75, 0.93, 1.0);
        }
        if (r < 80.0) {
            float bend = r / 40.0;
            float lag = lagScale * r;
            float wave = r * 0.8 - CometTime * 1.5;
            vec2 waveSinCos = vec2(sin(wave), cos(wave));
            float sum = 0.0;
            for (int j = 0; j < JETS; j++) {
                float aim = dot(n, jetDir[j]) - lag * dot(n, jetLag[j]) + bend * cosAxis;
                float span2 = 1.0 + lag * lag * jetLagLength[j] + bend * bend + 2.0 * bend * jetDotAxis[j]
                        - 2.0 * lag * bend * jetLagAxis[j];
                float cosJet = aim * inversesqrt(max(span2, 1.0e-4));
                float pulse = 0.6 + 0.4 * (waveSinCos.x * jetPhase[j].x + waveSinCos.y * jetPhase[j].y);
                sum += jetAmp[j] * pulse * exp(-2.0 * (1.0 - cosJet) * jetSharp[j]);
            }
            jets += sum * exp(-r / 14.0) * shadow;
        }
        outer += exp(-r / radius) * (r * r + 1.0) / (r * r + 0.0625 * radius * radius) * shadow
                * vec3(0.42, 0.95, 0.7);
    }
    return (halo * 0.9 * phase + jets * 20.0 * vec3(0.86, 0.96, 1.0) + outer * exposure * 3.0) * du / bb;
}

vec2 lineFocus(vec3 rd, vec3 c, vec3 dir, float tail, float rc, float widen) {
    float nc = dot(c, rd);
    float ad = dot(rd, dir);
    float ac = (nc - ad * dot(c, dir)) / max(1.0 - ad * ad, 1.0e-4);
    float ax = clamp(dot(rd * ac - c, dir), 0.0, tail);
    vec3 aperp = rd * ac - (c + dir * ax);
    float aw = rc * (0.4 + widen * ax / tail);
    return vec2(ac, sqrt(dot(aperp, aperp) + aw * aw));
}

vec3 tailLight(vec3 rd, float tScene, vec4 center, vec4 sun, vec4 trail, vec4 bend, vec4 info, float jitter) {
    float tail = trail.w;
    if (tail <= center.w * 4.0) return vec3(0.0);
    vec3 c = center.xyz;
    vec3 axis = sun.xyz;
    vec3 dustAxis = trail.xyz;
    vec3 dustSide = bend.xyz;
    vec3 dustNormal = cross(dustAxis, dustSide);
    vec3 ionSide = dustSide - axis * dot(dustSide, axis);
    ionSide = dot(ionSide, ionSide) > 1.0e-6 ? normalize(ionSide) : normalize(cross(axis, vec3(0.31, 0.83, 0.47)));
    vec3 ionNormal = cross(axis, ionSide);
    float rc = sun.w;
    vec3 bc = c + (axis + dustAxis) * (tail * 0.25);
    float br = tail * 1.05 + rc;
    float tc = dot(bc, rd);
    vec3 perp = rd * tc - bc;
    float b2 = dot(perp, perp);
    if (b2 >= br * br) return vec3(0.0);
    float halfChord = sqrt(br * br - b2);
    float t0 = max(tc - halfChord, 0.0);
    float t1 = min(tc + halfChord, tScene);
    if (t1 <= t0) return vec3(0.0);
    float inv = 1.0 / rc;
    float head = center.w * inv;
    float viewDistance = length(c) * inv;
    float strandMix = smoothstep(1.5, 5.0, viewDistance);
    float span = tail * inv;
    vec2 focus0 = vec2(dot(c, rd), 0.0);
    vec3 nperp = rd * focus0.x - c;
    focus0.y = sqrt(dot(nperp, nperp) + rc * rc);
    vec2 focus1 = lineFocus(rd, c, axis, tail, rc, span * 0.05);
    vec2 focus2 = lineFocus(rd, c, dustAxis, tail, rc, span * 0.11);
    vec2 range0 = vec2(atan((t0 - focus0.x) / focus0.y), atan((t1 - focus0.x) / focus0.y));
    vec2 range1 = vec2(atan((t0 - focus1.x) / focus1.y), atan((t1 - focus1.x) / focus1.y));
    vec2 range2 = vec2(atan((t0 - focus2.x) / focus2.y), atan((t1 - focus2.x) / focus2.y));
    float w0 = max(range0.y - range0.x, 1.0e-6);
    float w1 = max(range1.y - range1.x, 1.0e-6);
    float w2 = max(range2.y - range2.x, 1.0e-6);
    float phase = 0.5 + 1.5 * pow(max(0.0, -dot(rd, axis)), 6.0);
    float along = dot(rd, axis);
    float across = sqrt(max(1.0 - along * along, 0.0));
    float remote = smoothstep(1.0, 3.0, viewDistance);
    float analytic = smoothstep(0.15, 0.35, across) * remote;
    vec3 ionLight = vec3(0.0);
    if (analytic > 0.0) {
        float axisT = (dot(c, rd) - along * dot(c, axis)) / max(across * across, 1.0e-4);
        float axisX = clamp(dot(rd * axisT - c, axis), 0.0, tail * 1.4);
        vec3 axisPoint = c + axis * axisX;
        float rayT = dot(axisPoint, rd);
        if (rayT > 0.0 && rayT < tScene) {
            vec3 offset = (rd * rayT - axisPoint) * inv;
            float xn = axisX / tail;
            float wave = sin(xn * 7.0 - CometTime * 0.35 + info.y) * (0.1 + span * 0.005 * xn);
            vec2 radial = vec2(dot(offset, ionSide) + wave, dot(offset, ionNormal));
            float wi = mix(max(head * 1.5, 0.06), 0.14 + span * 0.02 * xn, smoothstep(0.0, 0.08, xn));
            float rr = length(radial) / wi;
            vec3 crossing = cross(axis, rd);
            vec3 lateralAxis = dot(crossing, crossing) > 1.0e-8 ? normalize(crossing) : ionSide;
            float lateral = dot(offset + ionSide * wave, lateralAxis) / wi;
            float strand = 0.5 + 0.5 * cos(lateral * 3.2 + info.y);
            strand = mix(1.0, 0.35 + 1.1 * strand * strand, strandMix);
            ionLight = vec3(0.3, 0.52, 1.0) * 3.0 * 1.7725 * exp(-rr * rr) * exp(-1.6 * xn) * strand
                    * smoothstep(head * 0.8, head * 4.0, axisX * inv) * (1.0 - smoothstep(0.35, 1.15, xn)) * analytic
                    / max(across, 0.05);
        }
    }
    float facing = abs(dot(rd, dustNormal));
    float sheet = smoothstep(0.12, 0.3, facing) * remote;
    vec3 dustLight = vec3(0.0);
    if (sheet > 0.0) {
        float planeT = dot(c, dustNormal) / dot(rd, dustNormal);
        if (planeT > 0.0 && planeT < tScene) {
            vec3 q = (rd * planeT - c) * inv / span;
            vec3 control = (axis + dustAxis) * 0.15;
            vec3 curl = dustAxis - control * 2.0;
            float dn = clamp(dot(q, dustAxis), 0.0, 1.05);
            for (int k = 0; k < 3; k++) {
                vec3 delta = control * (2.0 * dn) + curl * (dn * dn) - q;
                vec3 slope = control * 2.0 + curl * (2.0 * dn);
                dn = clamp(dn - dot(delta, slope) / max(dot(slope, slope), 1.0e-3), 0.0, 1.05);
            }
            if (dn < 1.05) {
                vec3 offset = (q - (control * (2.0 * dn) + curl * (dn * dn))) * span;
                float wy = mix(max(head * 1.5, 0.12), 0.4 + span * 0.06 * dn, smoothstep(0.0, 0.08, dn));
                float dy = length(offset - dustNormal * dot(offset, dustNormal)) / wy;
                float striae = 0.88 + 0.12 * sin(dn * 16.0 + dy * 1.5 + info.y);
                dustLight = vec3(1.0, 0.85, 0.62) * 1.4 * phase * 1.7725 * exp(-dy * dy) * exp(-1.0 * dn) * striae
                        / sqrt(wy) * smoothstep(head * 0.8, head * 4.0, dn * span) * (1.0 - smoothstep(0.35, 1.05, dn))
                        * sheet / max(facing, 0.05);
            }
        }
    }
    vec3 sum = vec3(0.0);
    for (int i = 0; i < TAIL_STEPS; i++) {
        int strategy = i % 3;
        float f = (float(i / 3) + jitter) / float(TAIL_STEPS / 3);
        float t;
        if (strategy == 0) t = focus0.x + focus0.y * tan(range0.x + f * w0);
        else if (strategy == 1) t = focus1.x + focus1.y * tan(range1.x + f * w1);
        else t = focus2.x + focus2.y * tan(range2.x + f * w2);
        float d0 = t - focus0.x;
        float d1 = t - focus1.x;
        float d2 = t - focus2.x;
        float pdf = (focus0.y / (w0 * (d0 * d0 + focus0.y * focus0.y))
                + focus1.y / (w1 * (d1 * d1 + focus1.y * focus1.y))
                + focus2.y / (w2 * (d2 * d2 + focus2.y * focus2.y))) / 3.0;
        float weight = 1.0 / (pdf * float(TAIL_STEPS));
        vec3 p = (rd * t - c) * inv;
        vec3 light = vec3(0.0);
        vec3 q = p / span;
        vec3 control = (axis + dustAxis) * 0.15;
        vec3 curl = dustAxis - control * 2.0;
        float dn = clamp(dot(q, dustAxis), 0.0, 1.05);
        for (int k = 0; k < 3; k++) {
            vec3 delta = control * (2.0 * dn) + curl * (dn * dn) - q;
            vec3 slope = control * 2.0 + curl * (2.0 * dn);
            dn = clamp(dn - dot(delta, slope) / max(dot(slope, slope), 1.0e-3), 0.0, 1.05);
        }
        vec3 offset = p - (control * (2.0 * dn) + curl * (dn * dn)) * span;
        if (sheet < 1.0 && dn < 1.05) {
            float wz = mix(max(head * 1.2, 0.1), 0.3 + span * 0.025 * dn, smoothstep(0.0, 0.08, dn));
            float wy = mix(max(head * 1.5, 0.12), 0.4 + span * 0.06 * dn, smoothstep(0.0, 0.08, dn));
            float oz = dot(offset, dustNormal);
            float dz = oz / wz;
            float dy = length(offset - dustNormal * oz) / wy;
            float striae = 0.88 + 0.12 * sin(dn * 16.0 + dy * 1.5 + info.y);
            float dust = exp(-dy * dy - dz * dz) * exp(-1.0 * dn) * striae / (wz * sqrt(wy));
            light += dust * vec3(1.0, 0.85, 0.62) * 1.4 * phase * smoothstep(head * 0.8, head * 4.0, dn * span)
                    * (1.0 - smoothstep(0.35, 1.05, dn)) * (1.0 - sheet);
        }
        float xi = dot(p, axis);
        float xn = xi / span;
        if (analytic < 1.0 && xi > 0.0 && xn < 1.4) {
            float wave = sin(xn * 7.0 - CometTime * 0.35 + info.y) * (0.1 + span * 0.005 * xn);
            vec2 radial = vec2(dot(p, ionSide) + wave, dot(p, ionNormal));
            float wi = mix(max(head * 1.5, 0.06), 0.14 + span * 0.02 * xn, smoothstep(0.0, 0.08, xn));
            float rr = length(radial) / wi;
            float ion = exp(-rr * rr) * exp(-1.6 * xn) / wi;
            light += ion * vec3(0.3, 0.52, 1.0) * 3.0 * smoothstep(head * 0.8, head * 4.0, xi) * (1.0 - smoothstep(0.35, 1.15, xn))
                    * (1.0 - analytic);
        }
        sum += light * weight;
    }
    float exposure = mix(0.05, 1.0, smoothstep(0.3, 3.0, viewDistance));
    return (sum * inv + ionLight + dustLight) * exposure;
}

vec3 comet(vec3 rd, float sceneBlocks, vec4 center, vec4 sun, vec4 trail, vec4 bend, vec4 spin, vec4 info,
           float jitter) {
    if (info.w <= 0.0) return vec3(0.0);
    float tScene = sceneBlocks * info.z;
    vec3 light = comaLight(rd, tScene, center, sun, info, spin, bend.w, jitter)
            + tailLight(rd, tScene, center, sun, trail, bend, info, jitter);
    return light * info.x * info.w;
}

void main() {
    float depth = texture(SceneDepthSampler, texCoord).r;
    vec2 ndc = texCoord * 2.0 - 1.0;
    vec4 probe = CometInvViewProj * vec4(ndc, 0.0, 1.0);
    vec3 rd = normalize(probe.xyz / probe.w);
    float sceneBlocks = 1.0e30;
    if (depth < 1.0) {
        vec4 hit = CometInvViewProj * vec4(ndc, depth * 2.0 - 1.0, 1.0);
        sceneBlocks = length(hit.xyz / hit.w);
    }
    float jitter = fract(0.5 + dot(gl_FragCoord.xy, vec2(0.75487766, 0.56984029)) + CometFrame * 0.6180339887);
    vec3 light = comet(rd, sceneBlocks, CometCenter0, CometSun0, CometTrail0, CometBend0, CometSpin0, CometInfo0, jitter)
            + comet(rd, sceneBlocks, CometCenter1, CometSun1, CometTrail1, CometBend1, CometSpin1, CometInfo1, jitter)
            + comet(rd, sceneBlocks, CometCenter2, CometSun2, CometTrail2, CometBend2, CometSpin2, CometInfo2, jitter)
            + comet(rd, sceneBlocks, CometCenter3, CometSun3, CometTrail3, CometBend3, CometSpin3, CometInfo3, jitter);
    fragColor = vec4(1.0 - exp(-light), depth < 1.0 ? 1.0 : 0.0);
}
