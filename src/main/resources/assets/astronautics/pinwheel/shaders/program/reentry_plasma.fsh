in vec2 texCoord;
in vec4 vertexColor;
flat in int kind;
flat in float plasma;
out vec4 fragColor;

uniform sampler2D Sampler0;
uniform float Time;

const int SHELL = 0;
const int BOW = 1;
const int FIRE = 2;

float hash(vec2 cell) {
    uvec2 q = uvec2(ivec2(cell)) * uvec2(1597334677u, 3812015801u);
    uint n = (q.x ^ q.y) * 1597334677u;
    n = (n ^ (n >> 15)) * 2246822519u;
    return float((n ^ (n >> 13)) & 0xFFFFFFu) / 16777215.0;
}

float noise(vec2 point) {
    vec2 cell = floor(point);
    vec2 blend = fract(point);
    blend = blend * blend * (3.0 - 2.0 * blend);
    return mix(mix(hash(cell), hash(cell + vec2(1.0, 0.0)), blend.x),
            mix(hash(cell + vec2(0.0, 1.0)), hash(cell + vec2(1.0, 1.0)), blend.x), blend.y);
}

vec3 firePalette(float heat) {
    if (heat > 0.86) return vec3(1.0, 0.99, 0.88);
    if (heat > 0.70) return vec3(1.0, 0.90, 0.45);
    if (heat > 0.54) return vec3(1.0, 0.70, 0.16);
    if (heat > 0.38) return vec3(0.97, 0.45, 0.07);
    if (heat > 0.24) return vec3(0.82, 0.22, 0.05);
    if (heat > 0.12) return vec3(0.52, 0.09, 0.05);
    return vec3(0.22, 0.10, 0.10);
}

vec3 plasmaPalette(float heat) {
    if (heat > 0.86) return vec3(1.0, 0.94, 1.0);
    if (heat > 0.70) return vec3(1.0, 0.70, 0.84);
    if (heat > 0.54) return vec3(0.96, 0.42, 0.72);
    if (heat > 0.38) return vec3(0.78, 0.22, 0.66);
    if (heat > 0.24) return vec3(0.52, 0.12, 0.58);
    return vec3(0.30, 0.07, 0.40);
}

vec3 burnColor(float heat, float purple) {
    if (purple > 0.12) return plasmaPalette(heat);
    if (purple > 0.0) return mix(firePalette(heat), plasmaPalette(heat), 0.5);
    return firePalette(heat);
}

vec2 pixelate(vec2 uv, float density) {
    vec2 width = fwidth(uv) * density;
    density /= exp2(ceil(log2(max(max(width.x, width.y) * 0.75, 1.0))));
    return (floor(uv * density) + 0.5) / density;
}

vec4 shell(float strength) {
    vec2 pixel = pixelate(texCoord, 8.0);
    float progress = vertexColor.r;
    float layer = vertexColor.b;
    float flow = pixel.x - Time * mix(26.0, 58.0, strength);
    float ribbons = noise(vec2(flow * 0.16, pixel.y * 1.4));
    float licks = noise(vec2(flow * 0.42 + 31.0, pixel.y * 3.7));
    float tongue = noise(vec2(pixel.y * 1.9, Time * 9.0));
    float body = ribbons * 0.58 + licks * 0.42 + (tongue - 0.5) * 0.35;
    float cut = mix(0.35, 0.78, pow(progress, 0.85)) + (1.0 - strength) * 0.30;
    float over = (body - cut) / max(1.0 - cut, 0.2);
    if (over < 0.0) discard;
    float heat = 0.10 + over * 1.15 + (1.0 - progress) * 0.22 + layer * 0.14 - (1.0 - strength) * 0.34;
    heat *= 1.0 - 0.45 * progress;
    if (heat < 0.12) discard;
    float strand = noise(vec2(flow * 0.09 + 57.0, pixel.y * 1.1 + 13.0));
    float purple = plasma * (0.12 + progress * 0.95 + (1.0 - layer) * 0.16);
    return vec4(burnColor(heat, purple - 0.02 - strand), 1.0);
}

vec4 bow(float strength) {
    vec2 pixel = pixelate(texCoord, 8.0);
    float tick = floor(Time * 20.0);
    float boil = noise(pixel * 1.7 + vec2(0.0, tick * 0.31)) * 0.6
            + noise(pixel * 4.3 + vec2(tick * 0.47, 0.0)) * 0.4;
    float core = vertexColor.r;
    boil = smoothstep(0.22, 0.78, boil);
    float wave = noise(vec2(core * 5.0 + Time * 9.0, 7.0));
    float outer = vertexColor.b;
    float heat = 0.16 + core * 0.34 + boil * 0.48 + wave * 0.16 - (1.0 - strength) * 0.4 - outer * 0.1;
    if (heat < 0.24 + outer * 0.26) discard;
    return vec4(burnColor(heat, plasma * (0.35 - core * 0.25 + outer * 0.35) - boil), 1.0);
}

vec4 blockFire(float strength) {
    vec2 block = floor(texCoord);
    vec2 inside = fract(texCoord);
    float seed = hash(block);
    float row = vertexColor.r * 6.0;
    if (seed > 0.25 + strength * 0.9 - row * 0.3) discard;
    int size = textureSize(Sampler0, 0).x;
    int frames = max(textureSize(Sampler0, 0).y / size, 1);
    int frame = (int(Time * 20.0) + int(seed * 97.0)) % frames;
    if (hash(block + 19.0) > 0.5) inside.x = 1.0 - inside.x;
    ivec2 texel = min(ivec2(vec2(inside.x, 1.0 - inside.y) * float(size)), ivec2(size - 1));
    vec4 color = texelFetch(Sampler0, texel + ivec2(0, frame * size), 0);
    if (color.a < 0.1) discard;
    return vec4(color.rgb, 1.0);
}

void main() {
    float strength = vertexColor.a;
    if (kind == SHELL) {
        fragColor = shell(strength);
    } else if (kind == BOW) {
        fragColor = bow(strength);
    } else if (kind == FIRE) {
        fragColor = blockFire(strength);
    } else {
        fragColor = vec4(firePalette(1.05 - vertexColor.r * 0.95 - vertexColor.b * 0.15), 1.0);
    }
}
