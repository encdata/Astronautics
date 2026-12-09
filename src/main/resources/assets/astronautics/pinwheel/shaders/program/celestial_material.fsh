uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D Sampler3;
#include astronautics:celestial_lighting
#include astronautics:celestial_detail
uniform vec3 SunDirection;
uniform vec3 SunCenter;
uniform float SunRadius;
uniform vec3 LightingParams;
uniform vec3 BlockerCenter;
uniform float BlockerRadius;
uniform vec3 RingNormal;
uniform vec4 RingData;
uniform float MaterialSpecular;
uniform float MaterialRoughness;
uniform vec4 SkyRotation;
uniform vec4 HazeParams;
uniform vec3 HazeColor;
uniform vec3 HazeOrigin;

in vec2 texCoord0;
in vec4 vertexColor;
in vec3 surfaceNormal;
in vec3 renderPosition;

out vec4 fragColor;

const float RELIEF_STRENGTH = 6.0;
const float LAND_DETAIL_HEIGHT = 0.0009;
const float WAVE_DETAIL_HEIGHT = 0.00002;

void main() {
    vec3 albedo = celestialSharpen(Sampler0, texCoord0).rgb;
    float ocean = texture(Sampler2, texCoord0).r;
    float land = 1.0 - ocean;
    vec3 geometricNormal = normalize(surfaceNormal);
    vec3 position = celestialToSpace(SkyRotation, renderPosition);
    vec3 dpdx = dFdx(position);
    vec3 dpdy = dFdy(position);
    vec2 duvx = dFdx(texCoord0);
    vec2 duvy = dFdy(texCoord0);
    vec3 r1 = cross(dpdy, geometricNormal);
    vec3 r2 = cross(geometricNormal, dpdx);
    vec3 tangent = r1 * duvx.x + r2 * duvy.x;
    vec3 bitangent = r1 * duvx.y + r2 * duvy.y;
    float frameScale = inversesqrt(max(max(dot(tangent, tangent), dot(bitangent, bitangent)), 1.0e-36));
    vec3 normalDetail = texture(Sampler1, texCoord0).xyz * 2.0 - 1.0;
    normalDetail.xy *= RELIEF_STRENGTH;
    vec3 normal = normalize(mat3(tangent * frameScale, bitangent * frameScale, geometricNormal) * normalDetail);

    vec3 direction = celestialSphereDirection(texCoord0);
    float footprint = length(fwidth(direction));
    float texelFrequency = float(textureSize(Sampler0, 0).x) / 6.28318530718;
    float landFrequency = texelFrequency * 0.5;
    float waveFrequency = texelFrequency * 3.0;
    float plains = celestialFbm(direction * landFrequency, footprint * landFrequency, 6, 0.55);
    float ridges = celestialRidges(direction * landFrequency * 0.7 + 11.0, footprint * landFrequency * 0.7, 6, 0.5);
    float waves = celestialFbm(direction * waveFrequency + 41.0, footprint * waveFrequency, 4, 0.6);
    float roughTerrain = smoothstep(0.55, 0.85, dot(albedo, vec3(0.333)));
    float landDetail = mix(plains, ridges, 0.35 + 0.4 * roughTerrain);
    albedo *= 1.0 + 0.55 * landDetail * land;
    float height = LightingParams.x * (LAND_DETAIL_HEIGHT * landDetail * land + WAVE_DETAIL_HEIGHT * waves * ocean);
    normal = celestialBump(normal, dpdx, dpdy, height);

    vec3 sun = normalize(SunDirection);
    float geometricLight = dot(geometricNormal, sun);
    float terminator = smoothstep(-0.08, 0.12, geometricLight);
    float diffuse = max(dot(normal, sun), 0.0) * terminator;
    vec3 surface = geometricNormal * LightingParams.x;
    float bodyShadow = celestialEclipseTransmission(surface, SunCenter, SunRadius, BlockerCenter, BlockerRadius);
    float ringShadow = celestialRingShadow(surface, sun, RingNormal, RingData, Sampler3);
    float direct = LightingParams.z * bodyShadow * ringShadow;
    float light = LightingParams.y + direct * diffuse;
    vec3 viewDirection = normalize(-position);
    vec3 halfVector = normalize(sun + viewDirection);
    float roughness = clamp(mix(MaterialRoughness, min(MaterialRoughness, 0.32), ocean), 0.04, 1.0);
    float roughnessSquared = roughness * roughness;
    float normalHalf = max(dot(normal, halfVector), 0.0);
    float normalView = max(dot(normal, viewDirection), 0.0);
    float normalLight = max(dot(normal, sun), 0.0);
    float viewHalf = max(dot(viewDirection, halfVector), 0.0);
    float distributionDenominator = normalHalf * normalHalf * (roughnessSquared - 1.0) + 1.0;
    float distribution = roughnessSquared / max(CELESTIAL_PI * distributionDenominator * distributionDenominator, 1.0e-5);
    float k = (roughness + 1.0) * (roughness + 1.0) * 0.125;
    float geometry = normalView / mix(normalView, 1.0, k) * normalLight / mix(normalLight, 1.0, k);
    float fresnel = MaterialSpecular + (1.0 - MaterialSpecular) * pow(1.0 - viewHalf, 5.0);
    float specular = ocean * distribution * geometry * fresnel / max(4.0 * normalView * normalLight, 1.0e-4);
    vec3 lit = albedo * light;
    lit += vec3(specular * normalLight * direct * terminator);
    float haze = celestialHazeCoverage(HazeParams, position + HazeOrigin);
    fragColor = vec4(mix(lit, HazeColor, haze), 1.0);
}
