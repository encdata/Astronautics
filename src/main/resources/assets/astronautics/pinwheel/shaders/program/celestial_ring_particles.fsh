uniform sampler2D Sampler0;
uniform vec3 SunDirection;
uniform vec3 SunColor;
uniform float SunIrradiance;
uniform vec3 BodyRenderPosition;
uniform float BodyRadius;
uniform float RingAmbient;
uniform float RingDiffuse;
uniform float RingOpacity;
uniform float RingFade;
uniform float PatchRadius;
in vec2 texCoord0;
in vec4 vertexColor;
in vec3 surfaceNormal;
in vec3 renderPosition;
flat in float patchDistance;
flat in vec2 ringUv;
flat in float densityThreshold;
flat in float opacityThreshold;
out vec4 fragColor;

float parentShadow(vec3 origin, vec3 direction) {
    vec3 toCenter = -origin;
    float along = dot(toCenter, direction);
    if (along <= 0.0) return 1.0;
    float miss = length(toCenter - direction * along);
    return smoothstep(BodyRadius * 0.93, BodyRadius * 1.07, miss);
}

void main() {
    vec4 ring = texture(Sampler0, ringUv);
    float patchEdge = 1.0 - smoothstep(PatchRadius * 0.8, PatchRadius, patchDistance);
    if (ring.a <= densityThreshold || opacityThreshold > RingOpacity * RingFade * patchEdge) discard;
    vec3 lightDirection = normalize(SunDirection);
    float diffuse = max(dot(normalize(surfaceNormal), lightDirection), 0.0);
    float directLight = sqrt(clamp(SunIrradiance, 0.0, 1.0)) * diffuse * max(RingDiffuse, 0.0);
    float parentOcclusion = parentShadow(renderPosition - BodyRenderPosition, lightDirection);
    vec3 illumination = SunColor * directLight * parentOcclusion + vec3(max(RingAmbient, 0.0));
    fragColor = vec4(ring.rgb * illumination * vertexColor.rgb, 1.0);
}
