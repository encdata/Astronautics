uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
#include astronautics:celestial_lighting
#include astronautics:celestial_detail
uniform vec3 SunDirection;
uniform vec3 SunCenter;
uniform float SunRadius;
uniform vec3 LightingParams;
uniform float LightingEnabled;
uniform vec3 BlockerCenter;
uniform float BlockerRadius;
uniform vec3 RingNormal;
uniform vec4 RingData;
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
    vec4 albedo = celestialSharpen(Sampler0, texCoord0);
    float haze = celestialHazeCoverage(HazeParams, celestialToSpace(SkyRotation, renderPosition) + HazeOrigin);
    if (LightingEnabled < 0.5) {
        fragColor = albedo * vertexColor * (1.0 - haze);
        return;
    }
    vec3 normal = normalize(surfaceNormal);
    float diffuse = max(dot(normal, normalize(SunDirection)), 0.0);
    vec3 surface = normal * LightingParams.x;
    float bodyShadow = celestialEclipseTransmission(surface, SunCenter, SunRadius, BlockerCenter, BlockerRadius);
    float ringShadow = celestialRingShadow(surface, normalize(SunDirection), RingNormal, RingData, Sampler1);
    float shadow = bodyShadow * ringShadow;
    float light = LightingParams.y + LightingParams.z * diffuse * shadow;
    if (LightingEnabled > 1.5) {
        float night = clamp(1.0 - light, 0.0, 1.0);
        fragColor = vec4(albedo.rgb * vertexColor.rgb * night,
                albedo.a * vertexColor.a * night) * (1.0 - haze);
        return;
    }
    fragColor = vec4(mix(albedo.rgb * light, HazeColor, haze), albedo.a * vertexColor.a);
}
