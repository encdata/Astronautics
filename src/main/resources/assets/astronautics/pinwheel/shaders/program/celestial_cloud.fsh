uniform sampler2D Sampler0;
#include astronautics:celestial_detail
uniform vec3 SunDirection;
uniform float SunIrradiance;
uniform vec4 SkyRotation;
uniform vec4 HazeParams;
uniform vec3 HazeColor;
uniform vec3 HazeOrigin;

in vec2 texCoord0;
in vec4 vertexColor;
in vec3 surfaceNormal;
in vec3 renderPosition;

out vec4 fragColor;

void main() {
    vec3 direction = celestialSphereDirection(texCoord0);
    float frequency = float(textureSize(Sampler0, 0).x) / 6.28318530718 * 0.75;
    float footprint = length(fwidth(direction)) * frequency;
    float wisps = celestialFbm(direction * frequency, footprint, 5, 0.55);
    vec4 cloud = texture(Sampler0, texCoord0);
    float luminance = dot(cloud.rgb, vec3(0.299, 0.587, 0.114));
    luminance += wisps * 0.3 * smoothstep(0.08, 0.5, luminance);
    if (luminance < 0.20) discard;
    float density = smoothstep(0.28, 0.72, luminance);
    float alpha = density * vertexColor.a * 0.72;
    if (alpha < 0.01) discard;



    gl_FragDepth = max(gl_FragCoord.z - 0.00001, 0.0);
    vec3 normal = normalize(surfaceNormal);
    vec3 sun = normalize(SunDirection);
    vec3 position = celestialToSpace(SkyRotation, renderPosition);
    vec3 view = normalize(-position);
    float direct = max(dot(normal, sun), 0.0);
    float forwardScatter = pow(max(dot(view, sun), 0.0), 8.0) * density * 0.25;
    float shade = 0.82 + 0.18 * wisps;
    vec3 radiance = vec3(0.92, 0.95, 1.0) * (direct * shade + forwardScatter) * SunIrradiance;
    float haze = celestialHazeCoverage(HazeParams, position + HazeOrigin);
    fragColor = vec4(mix(radiance, HazeColor, haze), alpha);
}
