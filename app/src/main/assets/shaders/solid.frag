in vec3 vNormal;
in vec3 vWorld;
uniform vec4 uColor;
uniform vec3 uEye;
uniform float uRim;
uniform float uHandLoss;
out vec4 fragColor;
void main() {
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    float lam = 0.55 + 0.45 * max(dot(n, normalize(vec3(0.3, 1.0, 0.4))), 0.0);
    float rim = pow(1.0 - max(dot(n, v), 0.0), 2.0) * uRim;
    vec3 c = uColor.rgb * lam + vec3(0.6, 0.85, 1.0) * rim;
    float a = clamp(uColor.a + rim * 0.5, 0.0, 1.0) * (1.0 - uHandLoss);
    fragColor = vec4(c * a, a);
}
