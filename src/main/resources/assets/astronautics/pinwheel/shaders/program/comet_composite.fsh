uniform sampler2D DiffuseSampler0;
uniform sampler2D SceneSampler;
uniform sampler2D SceneDepthSampler;
in vec2 texCoord;
out vec4 fragColor;

void main() {
    ivec2 size = textureSize(DiffuseSampler0, 0);
    vec2 position = texCoord * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(position));
    vec2 fraction = position - vec2(base);
    bool solid = texture(SceneDepthSampler, texCoord).r < 1.0;
    vec3 matched = vec3(0.0);
    vec3 any = vec3(0.0);
    float matchedWeight = 0.0;
    float anyWeight = 0.0;
    for (int y = -1; y <= 2; y++) {
        for (int x = -1; x <= 2; x++) {
            vec4 sampleLight = texelFetch(DiffuseSampler0, clamp(base + ivec2(x, y), ivec2(0), size - 1), 0);
            vec2 delta = vec2(float(x), float(y)) - fraction;
            float weight = exp(-dot(delta, delta) * 0.7);
            any += sampleLight.rgb * weight;
            anyWeight += weight;
            if ((sampleLight.a > 0.5) == solid) {
                matched += sampleLight.rgb * weight;
                matchedWeight += weight;
            }
        }
    }
    vec3 light = matchedWeight > 0.05 ? matched / matchedWeight : any / anyWeight;
    vec4 scene = texture(SceneSampler, texCoord);
    fragColor = vec4(scene.rgb + light, scene.a);
}
