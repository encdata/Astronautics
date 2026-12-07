#veil:buffer veil:camera VeilCamera

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in vec3 Normal;

out vec4 vertexColor;
out vec3 localDirection;
out vec2 sphereParams;

void main() {
    vec3 viewPosition = (VeilCamera.ViewMat * vec4(Position, 1.0)).xyz;
    vertexColor = Color;
    localDirection = Normal;
    sphereParams = UV0;
    gl_Position = VeilCamera.ProjMat * vec4(viewPosition, 1.0);
}
