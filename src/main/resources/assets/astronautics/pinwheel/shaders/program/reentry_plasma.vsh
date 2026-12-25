#veil:buffer veil:camera VeilCamera
layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
out vec2 texCoord;
out vec4 vertexColor;
flat out int kind;
flat out float plasma;
void main() {
    texCoord = UV0;
    vertexColor = Color;
    int bits = int(Color.g * 255.0 + 0.5);
    kind = bits & 3;
    plasma = float(bits >> 2) / 63.0;
    gl_Position = VeilCamera.ProjMat * VeilCamera.ViewMat * vec4(Position, 1.0);
}
