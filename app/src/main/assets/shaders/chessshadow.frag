// A soft round (or, for the board, rounded-square) shadow.
in vec2 vUv;
uniform float uStrength;
uniform float uSquare;   // 1: rounded square
out vec4 fragColor;
void main() {
    vec2 p = vUv * 2.0 - 1.0;
    float d = uSquare > 0.5 ? length(max(abs(p) - 0.72, 0.0)) / 0.28 : length(p);
    float a = (1.0 - smoothstep(0.0, 1.0, d));
    a = a * a * uStrength;
    fragColor = vec4(0.0, 0.0, 0.0, a);
}
