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
uniform float uSmoothEdge;
// xyz: the fingertip (world, metres); w: how much it lights up (near a screen, touching, pinching).
uniform vec4 uGlow;
out vec4 fragColor;

// Neutral satin, broad overhead light and a restrained cool sky reflection.
void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    if (dot(n, v) < 0.0) n = -n;
    float facing = clamp(dot(n, v), 0.0, 1.0);
    float edge = 1.0 - facing;
    // On low power profiles without multisampling, soften one pixel at
    // grazing angles. The hand alone pays this cost.
    float coverage = mix(1.0, smoothstep(0.0, clamp(0.75 * fwidth(facing), 0.08, 0.32), facing), uSmoothEdge * 0.68);
    vec3 key = normalize(vec3(-0.48, 0.82, 0.43));
    float diffuse = smoothstep(-0.72, 1.0, dot(n,key));
    vec3 bounce = mix(vec3(0.435, 0.455, 0.49), vec3(0.995, 0.995, 0.99), diffuse);
    bounce += vec3(0.105, 0.09, 0.082)*max(-n.y, 0.0);
    float halfDot = clamp(dot(n, normalize(key + v)), 0.0, 1.0);
    vec3 c = uColor.rgb * bounce + vec3(0.068) * pow(halfDot, 10.0);
    float rim = edge * edge;
    c += vec3(0.09, 0.115, 0.15) * rim * (0.78 + 0.22*n.y);
    c *= mix(0.28, 1.0, vCrease) * mix(vec3(1.0), clamp(uLight, 0.7, 1.16), 0.24);
    float g = uGlow.w * (1.0 - smoothstep(0.004, 0.022, distance(vWorld, uGlow.xyz)));
    c = mix(c, vec3(0.64, 0.89, 1.0), 0.72*g);
    // Feedback never raises opacity. The whole hand fades together on loss.
    float opacity = mix(0.83 + 0.48 * rim, 1.0, uSolid);
    float a = clamp(uColor.a * opacity, 0.0, 1.0) * vFade * coverage;
    fragColor = vec4(c * a * uBright, a);
}
