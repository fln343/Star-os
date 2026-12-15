in vec2 vUv;
in vec2 vLocal;
uniform sampler2D uTex;
uniform sampler2D uBlur;     // the place behind, blurred (frosted glass), or nothing
uniform vec2 uSize;
uniform float uRadius;
uniform float uOpacity;
uniform float uHover;
uniform float uDim;
uniform float uBgDim;        // this window's own dimming (focus mode), for the glass
uniform vec3 uLight;
uniform vec2 uPx;            // the window's size in its own pixels
uniform vec2 uInvEye;        // 1 / eye picture size
uniform int uFrostN;         // how many glass areas (0 = no frosted glass)
uniform vec4 uFrostRect[6];  // left, top, right, bottom in the window's pixels
uniform float uFrostRad[6];  // corner radius of each, in pixels
out vec4 fragColor;
float sdRound(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
void main() {
    float d = sdRound(vLocal, uSize * 0.5, uRadius);
    float aa = max(fwidth(d), 1e-5);
    float cov = 1.0 - smoothstep(-aa, aa, d);
    vec4 c = texture(uTex, vUv);
    c.rgb *= uDim * uLight;
    // Frosted glass: inside a glass area, the blurred place takes the place of the sharp one.
    float frost = 0.0;
    vec2 p = vec2(vUv.x, 1.0 - vUv.y) * uPx;
    for (int i = 0; i < 6; i++) {
        if (i >= uFrostN) break;
        vec4 r = uFrostRect[i];
        float fd = sdRound(p - (r.xy + r.zw) * 0.5, (r.zw - r.xy) * 0.5, uFrostRad[i]);
        float fa = max(fwidth(fd), 1e-3);
        frost = max(frost, 1.0 - smoothstep(-fa, fa, fd));
    }
    vec3 bg = texture(uBlur, gl_FragCoord.xy * uInvEye).rgb;
    // A little more colour, like frosted glass in daylight (the approved look: saturate 170%).
    float l = dot(bg, vec3(0.299, 0.587, 0.114));
    bg = clamp(mix(vec3(l), bg, 1.7), 0.0, 1.0) * uBgDim;
    c = mix(c, vec4(c.rgb + bg * (1.0 - c.a), 1.0), frost);
    float rim = (1.0 - smoothstep(0.0, 2.5 * aa + 0.004, -d)) * uHover;
    c += vec4(vec3(0.75, 0.88, 1.0), 1.0) * rim * 0.45;
    fragColor = c * cov * uOpacity;
}
