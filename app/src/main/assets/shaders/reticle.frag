in vec2 vUv;
uniform float uProgress;
uniform float uActive;
uniform float uPressed;
uniform vec3 uColor;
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
    fragColor = vec4(col, outA);
}
