#veil:buffer veil:camera VeilCamera

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in vec3 Normal;
layout(location = 4) in vec3 InstancePosition;
layout(location = 5) in vec4 InstanceRotation;
layout(location = 6) in float InstanceSize;
layout(location = 7) in vec2 InstanceRingUv;
layout(location = 8) in float InstanceDensityThreshold;
layout(location = 9) in float InstanceOpacityThreshold;
layout(location = 10) in float InstanceLodThreshold;
layout(location = 11) in float InstanceAngularSpeed;

uniform vec3 BodyRenderPosition;
uniform vec4 RingRotation;
uniform float RingScale;
uniform float CubeSize;
uniform vec3 PatchCenterLocal;
uniform float PatchRadius;
uniform float RingDensity;
uniform float SimulationTimeSeconds;
uniform float ReferenceAngularSpeed;

out vec2 texCoord0;
out vec4 vertexColor;
out vec3 surfaceNormal;
out vec3 renderPosition;
flat out float patchDistance;
flat out vec2 ringUv;
flat out float densityThreshold;
flat out float opacityThreshold;

vec3 rotateByQuaternion(vec4 rotation, vec3 value) {
    return value + 2.0 * cross(rotation.xyz, cross(rotation.xyz, value) + rotation.w * value);
}

void main() {
    texCoord0 = UV0;
    vertexColor = Color;
    ringUv = InstanceRingUv;
    densityThreshold = InstanceDensityThreshold;
    opacityThreshold = InstanceOpacityThreshold;
    float orbitalAngle = mod((InstanceAngularSpeed - ReferenceAngularSpeed) * SimulationTimeSeconds,
            6.28318530718);
    vec3 instancePosition = InstancePosition;
    float orbitalCos = cos(orbitalAngle);
    float orbitalSin = sin(orbitalAngle);
    instancePosition.xz = vec2(orbitalCos * instancePosition.x + orbitalSin * instancePosition.z,
            -orbitalSin * instancePosition.x + orbitalCos * instancePosition.z);
    patchDistance = length(instancePosition.xz - PatchCenterLocal.xz);
    if (InstanceLodThreshold > RingDensity
            || patchDistance > PatchRadius + CubeSize * InstanceSize) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec3 ringPosition = rotateByQuaternion(RingRotation, instancePosition * RingScale);
    vec3 cubeCenter = BodyRenderPosition + ringPosition;
    vec3 cubeOffset = rotateByQuaternion(InstanceRotation,
            Position * InstanceSize * CubeSize * RingScale);
    cubeOffset = rotateByQuaternion(RingRotation, cubeOffset);
    renderPosition = cubeCenter + cubeOffset;
    vec3 rotatedNormal = rotateByQuaternion(InstanceRotation, Normal);
    surfaceNormal = normalize(rotateByQuaternion(RingRotation, rotatedNormal));
    gl_Position = VeilCamera.ProjMat * VeilCamera.ViewMat * vec4(renderPosition, 1.0);
}
