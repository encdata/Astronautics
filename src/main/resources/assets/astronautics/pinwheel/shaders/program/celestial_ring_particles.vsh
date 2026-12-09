#version 430 core
#veil:buffer veil:camera VeilCamera

layout(std430, binding = 0) readonly buffer CandidateParticles {
    float particleData[];
};

layout(std430, binding = 1) readonly buffer VisibleParticles {
    uint visibleParticles[];
};

uniform vec3 BodyRenderPosition;
uniform vec4 RingRotation;
uniform float RingScale;
uniform float CubeSize;
uniform vec3 PatchCenterLocal;
uniform float SimulationTimeSeconds;
uniform float ReferenceAngularSpeed;

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in vec3 Normal;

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
    uint particleIndex = visibleParticles[gl_InstanceID];
    int offset = int(particleIndex) * 14;
    vec3 instancePosition = vec3(particleData[offset], particleData[offset + 1], particleData[offset + 2]);
    vec4 instanceRotation = vec4(particleData[offset + 3], particleData[offset + 4],
            particleData[offset + 5], particleData[offset + 6]);
    float instanceSize = particleData[offset + 7];
    ringUv = vec2(particleData[offset + 8], particleData[offset + 9]);
    densityThreshold = particleData[offset + 10];
    opacityThreshold = particleData[offset + 11];
    float angularSpeed = particleData[offset + 13];

    texCoord0 = UV0;
    vertexColor = Color;
    float orbitalAngle = mod((angularSpeed - ReferenceAngularSpeed) * SimulationTimeSeconds,
            6.28318530718);
    float orbitalCos = cos(orbitalAngle);
    float orbitalSin = sin(orbitalAngle);
    instancePosition.xz = vec2(orbitalCos * instancePosition.x + orbitalSin * instancePosition.z,
            -orbitalSin * instancePosition.x + orbitalCos * instancePosition.z);
    patchDistance = length(instancePosition.xz - PatchCenterLocal.xz);
    vec3 cubeOffset = rotateByQuaternion(instanceRotation, Position * instanceSize * CubeSize * RingScale);
    cubeOffset = rotateByQuaternion(RingRotation, cubeOffset);
    vec3 ringPosition = rotateByQuaternion(RingRotation, instancePosition * RingScale);
    renderPosition = BodyRenderPosition + ringPosition + cubeOffset;
    vec3 rotatedNormal = rotateByQuaternion(instanceRotation, Normal);
    surfaceNormal = normalize(rotateByQuaternion(RingRotation, rotatedNormal));
    gl_Position = VeilCamera.ProjMat * VeilCamera.ViewMat * vec4(renderPosition, 1.0);
}
