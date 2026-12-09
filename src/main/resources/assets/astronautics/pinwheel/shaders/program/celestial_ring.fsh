uniform sampler2D Sampler0;
uniform vec3 SunDirection;
uniform vec3 SunColor;
uniform float SunIrradiance;
uniform vec3 BodyRenderPosition;
uniform float BodyRadius;
uniform float RingTransmission;
uniform float RingAmbient;
uniform float RingDiffuse;
uniform vec3 RingNormal;
uniform vec3 NearPatchCenter;
uniform float NearPatchRadius;
uniform float NearPatchFade;
#include astronautics:celestial_detail
in vec2 texCoord0;
in vec4 vertexColor;
in vec3 surfaceNormal;
in vec3 renderPosition;
out vec4 fragColor;

float parentShadow(vec3 origin, vec3 direction) {
    vec3 toCenter = -origin;
    float along = dot(toCenter, direction);
    if (along <= 0.0) return 1.0;
    float miss = length(toCenter - direction * along);
    return smoothstep(BodyRadius * 0.93, BodyRadius * 1.07, miss);
}

void main() {
    vec4 ring = celestialSharpen(Sampler0, texCoord0);
    vec3 patchOffset = renderPosition - NearPatchCenter;
    float patchDistance = length(patchOffset - RingNormal * dot(patchOffset, RingNormal));
    float patchCoverage = NearPatchRadius > 0.0
            ? 1.0 - smoothstep(NearPatchRadius * 0.65, NearPatchRadius, patchDistance)
            : 0.0;
    float alpha = ring.a * vertexColor.a * (1.0 - patchCoverage * NearPatchFade);
    if (alpha < 0.03) discard;
    vec3 lightDirection = normalize(SunDirection);
    float faceToSun = dot(normalize(surfaceNormal), lightDirection);
    float incidence = abs(faceToSun);
    float opticalDepth = -log(clamp(RingTransmission, 0.001, 1.0)) * ring.a;
    float transmission = exp(-opticalDepth / max(incidence, 0.04));
    float scattering = faceToSun >= 0.0 ? 1.0 - transmission
            : max(transmission, 0.12) * (1.0 - transmission);
    float solarExposure = sqrt(clamp(SunIrradiance, 0.0, 1.0));
    float directLight = sqrt(incidence) * scattering * solarExposure * max(RingDiffuse, 0.0);
    float parentOcclusion = parentShadow(renderPosition - BodyRenderPosition, lightDirection);
    vec3 illumination = SunColor * directLight * parentOcclusion + vec3(max(RingAmbient, 0.0));
    fragColor = vec4(ring.rgb * illumination, alpha);
}
