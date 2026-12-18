in vec3 vNormal;
in vec3 vWorld;
in float vFade;
in float vCrease;
// rgb: the hand's grey; a: how solid it is.
uniform vec4 uColor;
uniform vec3 uEye;
// The place's light: it tints the hand only a little.
uniform vec3 uLight;
uniform float uBright;
// 1: solid grey; 0: see-through (more solid at its outline).
uniform float uSolid;
// xyz: the fingertip (world, metres); w: how much it lights up (near a screen, touching, pinching).
uniform vec4 uGlow;
out vec4 fragColor;

// Smooth pearl surface with a cool silhouette and soft highlights.
void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    if (dot(n, v) < 0.0) n = -n;
    float edge = 1.0 - clamp(dot(n, v), 0.0, 1.0);
    vec3 key = normalize(vec3(-0.5, 0.72, 0.44));
    float wrap = smoothstep(-0.53, 0.96, dot(n, key));
    float ao = mix(0.36, 1.0, vCrease);
    float sheen = max(dot(n, normalize(key + v)), 0.0);
    float rim = edge * edge;
    vec3 tint = mix(vec3(0.35, 0.42, 0.56), vec3(1.10, 1.06, 1.02), wrap);
    vec3 c = uColor.rgb * tint;
    c += vec3(0.12, 0.09, 0.085) * max(0.0, -n.y);
    c += vec3(0.98, 0.99, 1.0) * (0.13 * pow(sheen, 19.0));
    c += vec3(0.23, 0.45, 0.61) * rim * (0.56 + 0.4 * n.y);
    c *= ao * mix(vec3(1.0), uLight, 0.32);
    // The fingertip lights up softly as it nears a screen, and fully when it touches.
    float g = uGlow.w * (1.0 - smoothstep(0.004, 0.024, distance(vWorld, uGlow.xyz)));
    c = mix(c, vec3(0.78, 0.92, 1.0), g * 0.85);
    float see = clamp(uColor.a * (0.8 + 0.5 * edge * edge), 0.0, 1.0);
    float a = clamp(max(mix(see, uColor.a, uSolid), g), 0.0, 1.0) * vFade;
    fragColor = vec4(c * a * uBright, a);
}
