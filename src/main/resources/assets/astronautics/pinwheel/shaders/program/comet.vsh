#veil:buffer veil:camera VeilCamera

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;

out vec4 vertexColor;

void main() {
    vertexColor = Color;
    gl_Position = VeilCamera.ProjMat * VeilCamera.ViewMat * vec4(Position, 1.0);
}
