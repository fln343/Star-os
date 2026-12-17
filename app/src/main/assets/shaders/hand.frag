in vec3 vNormal;
in vec3 vWorld;
in float vFade;
in float vCrease;
in vec3 vRest;
// The resting hand's 21 points (this side's: the left hand is the right one mirrored).
uniform vec3 uJ[21];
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

// Fine detail drawn from where a point sits on the resting hand (so it bends with the fingers): x = nail, y = the
// nail's free edge, z = fine wrinkles across the back of the finger joints. All 0..1.
vec3 detail(vec3 p) {
    float nail = 0.0; float edge2 = 0.0; float crease = 0.0;
    float side = sign(uJ[4].x - uJ[0].x);
    for (int f = 0; f < 5; f++) {
        int tip = 4 + f * 4;
        vec3 a = uJ[tip - 1];
        vec3 ab = uJ[tip] - a; float len = length(ab); vec3 u = ab / len;
        // The back of the finger; the thumb's nail faces out and back.
        vec3 ref = f == 0 ? vec3(0.7071 * side, 0.0, 0.7071) : vec3(0.0, 0.0, 1.0);
        vec3 back = normalize(ref - u * dot(ref, u));
        vec3 d = p - a; float s = dot(d, u); vec3 r = d - u * s; float rl = length(r);
        float near = 1.0 - smoothstep(0.012, 0.016, rl);
        float c = dot(r, back) / max(rl, 1e-4);
        float t = s / len;
        // A nail: rounded at its base (it curves down the finger's sides), its free edge at the tip.
        float base = 0.34 + 0.22 * (1.0 - c);
        float m = near * smoothstep(0.50, 0.64, c) * smoothstep(base, base + 0.06, t) * (1.0 - smoothstep(1.00, 1.07, t));
        nail = max(nail, m);
        edge2 = max(edge2, m * smoothstep(0.88, 0.97, t));
        // Fine wrinkles across the back of the two joints below the tip (the thumb's last two), fading to the sides.
        for (int k = 0; k < 2; k++) {
            int j = tip - 1 - k;
            vec3 uj = normalize(uJ[j + 1] - uJ[j - 1]);
            vec3 bj = normalize(ref - uj * dot(ref, uj));
            vec3 dj = p - uJ[j]; float sj = dot(dj, uj); vec3 rv = dj - uj * sj; float rj = length(rv);
            float nj = (1.0 - smoothstep(0.012, 0.016, rj)) * smoothstep(0.15, 0.6, dot(rv, bj) / max(rj, 1e-4));
            float e1 = (sj - 0.0012) / 0.0007; float e2 = (sj + 0.0012) / 0.0007;
            float lines = exp(-e1 * e1) + 0.7 * exp(-e2 * e2);
            crease = max(crease, nj * lines * (k == 0 ? 0.6 : 1.0));
        }
    }
    return vec3(nail, edge2, crease);
}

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
    // Nails a touch lighter and glossier, with a soft line round them and a paler free edge; faint joint wrinkles.
    vec3 dt = detail(vRest);
    c *= 1.0 - 0.10 * dt.z;
    float nailEdge = dt.x * (1.0 - dt.x) * 4.0;
    c = mix(c, c * 1.06 + vec3(0.015), dt.x) * (1.0 - 0.14 * nailEdge);
    c += vec3(0.035 * dt.y);
    c += lit * pow(max(dot(n, normalize(l + v)), 0.0), 40.0) * 0.14 * dt.x * vec3(0.9, 0.95, 1.0);
    // The fingertip lights up softly as it nears a screen, and fully when it touches.
    float g = uGlow.w * smoothstep(0.024, 0.004, distance(vWorld, uGlow.xyz));
    c = mix(c, vec3(0.78, 0.92, 1.0), g * 0.85);
    float see = clamp(uColor.a * (0.8 + 0.5 * edge * edge), 0.0, 1.0);
    float a = clamp(max(mix(see, uColor.a, uSolid), g), 0.0, 1.0) * vFade;
    fragColor = vec4(c * a * uBright, a);
}
