in vec2 vUv;
uniform float uProgress;
uniform float uActive;
uniform float uPressed;
uniform vec3 uColor;
// 1: a hand's soft light (no ring): a small glow, brighter while pressing.
uniform float uSoft;
out vec4 fragColor;
void main() {
    float r = length(vUv);
    float aa = max(fwidth(r) * 1.5, 0.02);
    float inner = mix(0.50, 0.38, uActive);
    float ring = smoothstep(inner - aa, inner, r) * (1.0 - smoothstep(0.74, 0.74 + aa, r));
    float shade = smoothstep(inner - 0.16 - aa, inner - 0.16, r) * (1.0 - smoothstep(0.92, 0.92 + aa, r));
    float dotC = (1.0 - smoothstep(0.16, 0.16 + aa, r)) * uPressed;
    float ang = atan(vUv.x, vUv.y) / 6.2831853 + 0.5;
    float arc = step(1.0 - uProgress, ang) * smoothstep(0.78 - aa, 0.78, r) * (1.0 - smoothstep(0.96, 0.96 + aa, r)) * step(0.001, uProgress);
    vec3 col = uColor * max(ring, dotC) + vec3(1.0) * arc;
    float a = max(max(ring, dotC), arc);
    float base = shade * 0.45;
    float outA = a + base * (1.0 - a);
    // A hand's light: soft all the way out, a little brighter and tighter while pressing.
    float glow = (1.0 - smoothstep(0.0, mix(0.62, 0.45, uPressed), r)) * mix(0.55, 0.95, max(uActive, uPressed));
    vec3 soft = mix(vec3(0.75, 0.9, 1.0), vec3(1.0), uPressed) * glow;
    fragColor = mix(vec4(col, outA), vec4(soft, glow), uSoft);
}
