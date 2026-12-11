// Polished wood or marble under a soft key light, a fill from the room and a little rim.
in vec3 vNormal;
in vec3 vWorld;
in vec3 vLocal;
uniform vec3 uEye;
uniform vec3 uBase;      // main colour
uniform vec3 uBase2;     // grain / vein colour
uniform int uPattern;    // 0 plain, 1 wood, 2 marble
uniform float uSpec;     // highlight strength
uniform float uShine;    // highlight tightness
uniform float uSeed;     // each piece its own grain
uniform vec3 uLight;     // the place's light tint
uniform float uFade;
uniform float uAlpha;
uniform vec3 uGlow;      // selection / hover glow colour (0 = none)
out vec4 fragColor;

vec3 material() {
    vec3 p = vLocal * 2.5 + vec3(uSeed * 7.13, uSeed * 3.71, uSeed * 1.37);
    if (uPattern == 1) {
        // Growth rings around a tilted axis, wobbled by noise.
        float r = length(p.xz + vec2(0.4 * p.y, 0.0)) * 5.0 + noise3(p * 1.7) * 2.2;
        float ring = smoothstep(0.15, 0.85, abs(fract(r) * 2.0 - 1.0));
        float fleck = noise3(p * 9.0);
        return mix(uBase2, uBase, 0.55 + 0.45 * ring) * (0.93 + 0.12 * fleck);
    }
    if (uPattern == 2) {
        float n = noise3(p * 1.3) * 0.6 + noise3(p * 3.1) * 0.3 + noise3(p * 7.0) * 0.1;
        float vein = 1.0 - smoothstep(0.0, 0.08, abs(sin(p.x * 2.1 + p.y * 1.3 + n * 6.0)));
        return mix(uBase, uBase2, vein * 0.75) * (0.96 + 0.06 * n);
    }
    return uBase;
}

void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    if (dot(n, v) < 0.0) n = -n; // inner faces seen through a gap
    vec3 key = normalize(vec3(-0.35, 1.0, 0.45));
    vec3 h = normalize(key + v);
    float diff = max(dot(n, key), 0.0);
    float hemi = 0.5 + 0.5 * n.y;
    vec3 base = material();
    vec3 c = base * (0.30 + 0.22 * hemi + 0.62 * diff);
    c += vec3(1.0) * uSpec * pow(max(dot(n, h), 0.0), uShine) * (0.4 + 0.6 * diff);
    float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0);
    c += base * rim * 0.25;
    c *= uLight;
    c += uGlow * (0.35 + 0.65 * rim);
    c *= uFade;
    fragColor = vec4(c * uAlpha, uAlpha);
}
