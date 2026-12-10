in vec2 vUv;
uniform sampler2D uEye;
uniform float uBright;
uniform float uWarm;
uniform float uVignette;
out vec4 fragColor;
void main() {
    vec2 e = min(vUv, 1.0 - vUv);
    float inside = smoothstep(0.0, 0.008, min(e.x, e.y));
    vec3 c = texture(uEye, clamp(vUv, 0.0, 1.0)).rgb * inside;
    c *= uBright;
    c *= mix(vec3(1.0), vec3(1.0, 0.80, 0.58), uWarm);
    float v = length(vUv - 0.5) * 2.0;
    c *= 1.0 - uVignette * smoothstep(0.30, 0.85, v);
    fragColor = vec4(c, 1.0);
}
