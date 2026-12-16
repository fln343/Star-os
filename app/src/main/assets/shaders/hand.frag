in vec3 vNormal;
in vec3 vWorld;
in float vFade;
uniform vec4 uColor;
uniform vec3 uEye;
uniform vec3 uLight;
uniform float uBright;
// 0: the grey shadow hand (see-through); 1: the real-hand look (solid).
uniform float uSolid;
out vec4 fragColor;
void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    float edge = 1.0 - abs(dot(n, v));
    vec3 l = normalize(vec3(0.3, 1.0, 0.4));
    // Shadow: soft light from above, darker toward its outline, a little more solid at the outline.
    float key = max(dot(n, l), 0.0);
    float shade = (0.62 + 0.38 * key) * (1.0 - 0.45 * edge * edge);
    vec3 shadowC = uColor.rgb * uLight * shade;
    float shadowA = clamp(uColor.a * (0.85 + 0.4 * edge * edge) * vFade, 0.0, 1.0);
    // Real: soft wrapped light (no hard black side), light from the sky, a faint sheen, warm toward the outline.
    float wrap = clamp((dot(n, l) + 0.4) / 1.4, 0.0, 1.0);
    float sky = 0.5 + 0.5 * n.y;
    float sheen = pow(max(dot(n, normalize(l + v)), 0.0), 28.0) * 0.16;
    // Mostly its own colour: the place's light only tints it a little (a coloured night must not turn it lilac).
    vec3 lit = mix(vec3(1.0), uLight, 0.35);
    vec3 solidC = uColor.rgb * lit * (0.32 + 0.52 * wrap + 0.16 * sky)
        + lit * sheen + vec3(0.10, 0.05, 0.03) * edge * edge;
    vec3 c = mix(shadowC, solidC, uSolid);
    float a = mix(shadowA, clamp(uColor.a * vFade, 0.0, 1.0), uSolid);
    fragColor = vec4(c * a * uBright, a);
}
