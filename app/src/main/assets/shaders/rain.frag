in float vAlpha;
in vec2 vC;
uniform float uDim;
out vec4 fragColor;
void main() {
    float edge = 1.0 - abs(vC.x) * 2.0;
    float a = vAlpha * edge * (0.35 + 0.65 * vC.y);
    vec3 c = vec3(0.78, 0.84, 0.92) * uDim;
    fragColor = vec4(c * a, a);
}
