in vec3 vNormal;
in vec3 vWorld;
in float vFade;
in float vCrease;
in vec3 vRest;
in vec4 vFinger;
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

// Soft pearl finish. The joint folds, nail bed and palm lines stay attached during flexion.
float line(float d, float width) {
    return 1.0 - smoothstep(0.0, width + fwidth(d), abs(d));
}

void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    if (dot(n, v) < 0.0) n = -n;
    float edge = 1.0 - clamp(dot(n, v), 0.0, 1.0);
    float finger = smoothstep(0.65, 1.0, vFinger.w);
    float dorsal = smoothstep(0.24, 0.60, vFinger.z) * finger;
    vec2 nailUV = vec2(vFinger.x / 0.59, (vFinger.y - 0.725) / 0.35);
    vec2 corner = abs(nailUV) - vec2(0.42, 0.48);
    float dist = length(max(corner, 0.0)) + min(max(corner.x, corner.y), 0.0) - 0.52;
    float aa = max(fwidth(dist), 0.045);
    float nail = dorsal * (1.0 - smoothstep(-aa, aa, dist));
    float cuticle = dorsal * line(dist, 0.08);
    float fold = vFinger.y + 0.075 * vFinger.x * vFinger.x;
    float joint = min(abs(fold), abs(fold + 1.12));
    float wrinkle = (line(joint - 0.067, 0.033) + 0.65 * line(joint, 0.04))
        * finger * (1.0 - smoothstep(0.45, 0.95, abs(vFinger.x)));
    vec2 p = vRest.xy * 1000.0;
    float palm = (1.0 - smoothstep(-0.013, -0.004, vRest.z)) * (1.0 - finger);
    float arc = line(length(p - vec2(-45.0, 19.0)) - 47.0, 0.9);
    float crease = line(p.y - 66.0 + 0.28 * p.x + 0.006 * p.x * p.x, 0.95);
    float palmLines = palm * (arc + crease) * smoothstep(8.0, 30.0, p.y)
        * (1.0 - smoothstep(20.0, 34.0, abs(p.x)));

    vec3 key = normalize(vec3(-0.42, 0.78, 0.56));
    vec3 halfDir = normalize(key + v);
    float highlight = max(dot(n, halfDir), 0.0);
    float wrap = smoothstep(-0.75, 1.0, dot(n, key));
    float ao = mix(0.46, 1.0, vCrease);
    vec3 light = mix(vec3(1.0), uLight, 0.35);
    vec3 tint = mix(vec3(0.34, 0.42, 0.56), vec3(1.03, 1.01, 0.98), wrap);
    vec3 c = uColor.rgb * tint * ao;
    c *= 1.0 - 0.13 * wrinkle - 0.115 * palmLines - 0.18 * cuticle;
    c += vec3(0.10, 0.085, 0.075) * nail + vec3(0.075) * nail * smoothstep(0.64, 0.79, nailUV.y);
    c += vec3(0.98, 0.99, 1.0) * (0.105 * pow(highlight, 15.0) + nail * 0.22 * pow(highlight, 48.0));
    c += vec3(0.23, 0.43, 0.59) * edge * edge * ao * (0.62 + 0.38 * n.y);
    c *= light;
    // The fingertip lights up softly as it nears a screen, and fully when it touches.
    float g = uGlow.w * (1.0 - smoothstep(0.004, 0.024, distance(vWorld, uGlow.xyz)));
    c = mix(c, vec3(0.78, 0.92, 1.0), g * 0.85);
    float see = clamp(uColor.a * (0.8 + 0.5 * edge * edge), 0.0, 1.0);
    float a = clamp(max(mix(see, uColor.a, uSolid), g), 0.0, 1.0) * vFade;
    fragColor = vec4(c * a * uBright, a);
}
