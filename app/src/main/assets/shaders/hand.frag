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
void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    if (dot(n, v) < 0.0) n = -n;
    float edge = 1.0 - abs(dot(n, v));
    vec3 l = normalize(vec3(0.35, 0.85, 0.45));
    // Soft wrapped light (no hard black side), light from the sky, a faint sheen and a cool rim.
    float wrap = clamp((dot(n, l) + 0.45) / 1.45, 0.0, 1.0);
    float sky = 0.5 + 0.5 * n.y;
    float sheen = pow(max(dot(n, normalize(l + v)), 0.0), 24.0) * 0.12;
    float rim = edge * edge * edge * 0.35;
    vec3 lit = mix(vec3(1.0), uLight, 0.3);
    vec3 c = uColor.rgb * lit * (0.30 + 0.55 * wrap + 0.18 * sky) * (0.55 + 0.45 * vCrease)
        + lit * (sheen + rim * (0.6 + 0.4 * vCrease)) * vec3(0.85, 0.9, 1.0);
    // The fingertip lights up softly as it nears a screen, and fully when it touches.
    float g = uGlow.w * smoothstep(0.024, 0.004, distance(vWorld, uGlow.xyz));
    c = mix(c, vec3(0.78, 0.92, 1.0), g * 0.85);
    float see = clamp(uColor.a * (0.8 + 0.5 * edge * edge), 0.0, 1.0);
    float a = clamp(max(mix(see, uColor.a, uSolid), g), 0.0, 1.0) * vFade;
    fragColor = vec4(c * a * uBright, a);
}
