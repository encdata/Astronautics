vec3 celestialToSpace(vec4 rotation, vec3 value) {
    if (dot(rotation, rotation) < 0.5) return value;
    vec3 axis = -rotation.xyz;
    vec3 twice = 2.0 * cross(axis, value);
    return value + rotation.w * twice + cross(axis, twice);
}

vec4 celestialSharpen(sampler2D source, vec2 uv) {
    vec2 dx = dFdx(uv);
    vec2 dy = dFdy(uv);
    vec4 center = textureGrad(source, uv, dx, dy);
    float footprint = max(length(dx), length(dy));
    if (footprint >= 0.20) return center;
    vec3 left = textureGrad(source, uv - dx, dx, dy).rgb;
    vec3 right = textureGrad(source, uv + dx, dx, dy).rgb;
    vec3 up = textureGrad(source, uv - dy, dx, dy).rgb;
    vec3 down = textureGrad(source, uv + dy, dx, dy).rgb;
    vec3 average = (left + right + up + down) * 0.25;
    vec4 neighborLuminance = vec4(dot(left, vec3(0.2126, 0.7152, 0.0722)),
            dot(right, vec3(0.2126, 0.7152, 0.0722)),
            dot(up, vec3(0.2126, 0.7152, 0.0722)),
            dot(down, vec3(0.2126, 0.7152, 0.0722)));
    float centerLuma = dot(center.rgb, vec3(0.2126, 0.7152, 0.0722));
    float minimumLuma = min(centerLuma, min(min(neighborLuminance.x, neighborLuminance.y),
            min(neighborLuminance.z, neighborLuminance.w)));
    float maximumLuma = max(centerLuma, max(max(neighborLuminance.x, neighborLuminance.y),
            max(neighborLuminance.z, neighborLuminance.w)));
    float contrast = maximumLuma - minimumLuma;
    float strength = 0.35 * (1.0 - smoothstep(0.08, 0.35, contrast))
            * (1.0 - smoothstep(0.025, 0.20, footprint));
    return vec4(clamp(center.rgb + (center.rgb - average) * strength, 0.0, 1.0), center.a);
}

vec3 celestialSphereDirection(vec2 uv) {
    float longitude = uv.x * 6.28318530718;
    float latitude = (0.5 - uv.y) * 3.14159265359;
    float ring = cos(latitude);
    return vec3(ring * cos(longitude), sin(latitude), ring * sin(longitude));
}

float celestialHash(vec3 point) {
    point = fract(point * vec3(0.1031, 0.1030, 0.0973));
    point += dot(point, point.yxz + 33.33);
    return fract((point.x + point.y) * point.z);
}

float celestialValueNoise(vec3 point) {
    vec3 cell = floor(point);
    vec3 local = fract(point);
    vec3 fade = local * local * local * (local * (local * 6.0 - 15.0) + 10.0);
    float n000 = celestialHash(cell);
    float n100 = celestialHash(cell + vec3(1.0, 0.0, 0.0));
    float n010 = celestialHash(cell + vec3(0.0, 1.0, 0.0));
    float n110 = celestialHash(cell + vec3(1.0, 1.0, 0.0));
    float n001 = celestialHash(cell + vec3(0.0, 0.0, 1.0));
    float n101 = celestialHash(cell + vec3(1.0, 0.0, 1.0));
    float n011 = celestialHash(cell + vec3(0.0, 1.0, 1.0));
    float n111 = celestialHash(cell + vec3(1.0, 1.0, 1.0));
    float bottom = mix(mix(n000, n100, fade.x), mix(n010, n110, fade.x), fade.y);
    float top = mix(mix(n001, n101, fade.x), mix(n011, n111, fade.x), fade.y);
    return mix(bottom, top, fade.z) * 2.0 - 1.0;
}

float celestialFbm(vec3 point, float footprint, int octaves, float gain) {
    float sum = 0.0;
    float amplitude = 1.0;
    float total = 0.0;
    for (int i = 0; i < octaves; i++) {
        float fade = 1.0 - smoothstep(0.2, 0.6, footprint);
        if (fade > 0.0) sum += celestialValueNoise(point) * amplitude * fade;
        total += amplitude;
        point = point * 2.03 + vec3(17.1, 9.7, 3.3);
        footprint *= 2.03;
        amplitude *= gain;
    }
    return sum / total;
}

float celestialRidges(vec3 point, float footprint, int octaves, float gain) {
    float sum = 0.0;
    float amplitude = 1.0;
    float total = 0.0;
    for (int i = 0; i < octaves; i++) {
        float fade = 1.0 - smoothstep(0.2, 0.6, footprint);
        if (fade > 0.0) {
            float ridge = 1.0 - abs(celestialValueNoise(point));
            sum += (ridge * ridge - 0.45) * amplitude * fade;
        }
        total += amplitude;
        point = point * 2.07 + vec3(5.3, 21.7, 11.9);
        footprint *= 2.07;
        amplitude *= gain;
    }
    return sum / total;
}

vec3 celestialBump(vec3 normal, vec3 dpdx, vec3 dpdy, float height) {
    float dhdx = dFdx(height);
    float dhdy = dFdy(height);
    vec3 r1 = cross(dpdy, normal);
    vec3 r2 = cross(normal, dpdx);
    float det = dot(dpdx, r1);
    if (abs(det) < 1.0e-20) return normal;
    vec3 gradient = sign(det) * (dhdx * r1 + dhdy * r2);
    return normalize(abs(det) * normal - gradient);
}

float celestialHazeCoverage(vec4 params, vec3 bodyPoint) {
    if (params.x <= 0.0) return 0.0;
    float patches = celestialValueNoise(bodyPoint * 0.045) * 0.6
            + celestialValueNoise(bodyPoint * 0.11 + 7.0) * 0.3
            + celestialValueNoise(bodyPoint * 0.29 + 3.0) * 0.1;
    float breakup = clamp(params.y, 0.0, 1.0) * 0.45;
    return clamp(params.x * (1.0 + 2.0 * breakup) - breakup + breakup * patches, 0.0, 1.0);
}
