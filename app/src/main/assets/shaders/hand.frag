in vec3 vNormal;
in vec3 vWorld;
in float vFade;
uniform vec4 uColor;
uniform vec3 uEye;
uniform vec3 uLight;
uniform float uBright;
out vec4 fragColor;
// The grey shadow hand: soft light from above, darker toward its outline so the fingers and palm
// read as rounded, and a little more solid at the outline than in the middle (see-through, but clear).
void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    float edge = 1.0 - abs(dot(n, v));
    float key = max(dot(n, normalize(vec3(0.3, 1.0, 0.4))), 0.0);
    float shade = (0.62 + 0.38 * key) * (1.0 - 0.45 * edge * edge);
    vec3 c = uColor.rgb * uLight * shade;
    float a = clamp(uColor.a * (0.85 + 0.4 * edge * edge) * vFade, 0.0, 1.0);
    fragColor = vec4(c * a * uBright, a);
}
