uniform sampler2D DiffuseSampler0;
uniform sampler2D HistorySampler;
uniform mat4 CometInvViewProj;
uniform mat4 CometPrevViewProj;
uniform float CometHistory;
in vec2 texCoord;
out vec4 fragColor;

void main() {
    ivec2 size = textureSize(DiffuseSampler0, 0);
    ivec2 pixel = clamp(ivec2(texCoord * vec2(size)), ivec2(0), size - 1);
    vec4 current = texelFetch(DiffuseSampler0, pixel, 0);
    bool solid = current.a > 0.5;
    vec3 low = current.rgb;
    vec3 high = current.rgb;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec4 neighbour = texelFetch(DiffuseSampler0, clamp(pixel + ivec2(x, y), ivec2(0), size - 1), 0);
            if ((neighbour.a > 0.5) != solid) continue;
            low = min(low, neighbour.rgb);
            high = max(high, neighbour.rgb);
        }
    }
    vec4 probe = CometInvViewProj * vec4(texCoord * 2.0 - 1.0, 0.0, 1.0);
    vec3 direction = normalize(probe.xyz / probe.w);
    vec4 previous = CometPrevViewProj * vec4(direction, 0.0);
    float weight = CometHistory;
    vec2 uv = previous.xy / max(previous.w, 1.0e-6) * 0.5 + 0.5;
    if (previous.w <= 0.0 || uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) weight = 0.0;
    vec4 history = texture(HistorySampler, uv);
    if ((history.a > 0.5) != solid) weight = 0.0;
    vec3 spread = (high - low) * 0.1 + 0.004;
    vec3 kept = clamp(history.rgb, low - spread, high + spread);
    fragColor = vec4(mix(current.rgb, kept, weight), current.a);
}
