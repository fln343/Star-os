in vec2 vUv;
in vec2 vLocal;
uniform sampler2D uTex;
uniform vec2 uSize;
uniform float uRadius;
uniform float uOpacity;
uniform float uHover;
uniform float uDim;
uniform vec3 uLight;
out vec4 fragColor;
float sdRound(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
void main() {
    float d = sdRound(vLocal, uSize * 0.5, uRadius);
    float aa = max(fwidth(d), 1e-5);
    float cov = 1.0 - smoothstep(-aa, aa, d);
    vec4 c = texture(uTex, vUv);
    c.rgb *= uDim * uLight;
    float rim = (1.0 - smoothstep(0.0, 2.5 * aa + 0.004, -d)) * uHover;
    c += vec4(vec3(0.75, 0.88, 1.0), 1.0) * rim * 0.45;
    fragColor = c * cov * uOpacity;
}
