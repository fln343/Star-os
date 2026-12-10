in vec3 vWorld;
in vec3 vLocal;
in vec3 vNormal;
in vec3 vSize;
flat in float vSeed;
uniform vec3 uEye;
uniform vec3 uFog;
uniform float uFogDensity;
uniform float uTime;
uniform float uDim;
uniform float uFade;
out vec4 fragColor;
void main() {
    vec3 n = normalize(vNormal);
    vec3 col = vec3(0.030, 0.034, 0.060) + vec3(0.015, 0.02, 0.04) * (0.5 + 0.5 * n.x);
    if (abs(n.y) < 0.5) {
        bool sideX = abs(n.x) > 0.5;
        float u = sideX ? vLocal.z : vLocal.x;
        vec2 cell = vec2(u / 2.4, vLocal.y / 3.3);
        vec2 id = floor(cell);
        vec2 f = fract(cell);
        float faceId = sideX ? (n.x > 0.0 ? 1.0 : 2.0) : (n.z > 0.0 ? 3.0 : 4.0);
        float h = hash13(vec3(id, vSeed * 13.0 + faceId * 7.0));
        float rowOn = step(0.25, hash13(vec3(id.y, vSeed, faceId)));
        float lit = step(0.60, h) * rowOn;
        vec3 warm = vec3(1.0, 0.76, 0.42);
        vec3 cool = vec3(0.62, 0.78, 1.0);
        vec3 wcol = mix(warm, cool, step(0.82, hash13(vec3(id.yx, vSeed + 3.0)))) * (0.55 + 0.7 * h);
        vec2 fw = fwidth(cell);
        float wx = smoothstep(0.16 - fw.x, 0.16 + fw.x, f.x) * (1.0 - smoothstep(0.84 - fw.x, 0.84 + fw.x, f.x));
        float wy = smoothstep(0.22 - fw.y, 0.22 + fw.y, f.y) * (1.0 - smoothstep(0.82 - fw.y, 0.82 + fw.y, f.y));
        float farAway = clamp(max(fw.x, fw.y) * 2.0 - 0.4, 0.0, 1.0);
        float glow = mix(wx * wy * lit, 0.40 * lit, farAway);
        float nearGround = smoothstep(2.5, 3.5, vLocal.y);
        col += wcol * glow * 1.35 * nearGround;
        col += vec3(0.10, 0.12, 0.2) * (1.0 - nearGround) * 0.4;
    } else if (vSize.y > 110.0) {
        float d = length(vLocal.xz);
        float blink = step(0.55, fract(uTime * 0.45 + vSeed));
        col += vec3(1.0, 0.12, 0.05) * blink * (1.0 - smoothstep(0.4, 1.6, d)) * 3.0;
    }
    float dist = length(vWorld - uEye);
    col = mix(col, uFog, 1.0 - exp(-dist * uFogDensity));
    fragColor = vec4(col * uDim * uFade, 1.0);
}
