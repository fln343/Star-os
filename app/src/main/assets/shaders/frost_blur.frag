in vec2 vUv;
uniform sampler2D uTex;
uniform vec2 uStep;   // one texel, along x or y
out vec4 fragColor;
// 9-tap Gaussian in 5 fetches (the in-between taps come from linear filtering).
void main() {
    vec3 c = texture(uTex, vUv).rgb * 0.2270270270;
    vec2 o1 = uStep * 1.3846153846;
    vec2 o2 = uStep * 3.2307692308;
    c += (texture(uTex, vUv + o1).rgb + texture(uTex, vUv - o1).rgb) * 0.3162162162;
    c += (texture(uTex, vUv + o2).rgb + texture(uTex, vUv - o2).rgb) * 0.0702702703;
    fragColor = vec4(c, 1.0);
}
