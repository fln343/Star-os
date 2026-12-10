layout(location = 0) in vec2 aCorner;
uniform mat4 uViewProj;
uniform vec3 uEye;
uniform float uTime;
out float vAlpha;
out vec2 vC;
void main() {
    float id = float(gl_InstanceID);
    vec3 h = hash33(vec3(id * 0.731, id * 0.137 + 3.0, id * 1.913 + 7.0));
    float r = 0.7 + 11.0 * sqrt(h.x);
    float a = h.y * 6.2831853;
    float speed = 7.5 + 3.0 * h.z;
    float span = 14.0;
    float y = uEye.y + 9.0 - mod(uTime * speed + h.z * span, span);
    vec3 base = vec3(uEye.x + cos(a) * r, y, uEye.z + sin(a) * r);
    vec3 vel = normalize(vec3(0.12, -1.0, 0.05));
    vec3 toEye = normalize(uEye - base);
    vec3 side = normalize(cross(vel, toEye)) * 0.007;
    vec3 p = base + side * aCorner.x * 2.0 - vel * 0.45 * aCorner.y;
    vC = aCorner;
    vAlpha = 0.42 * (1.0 - smoothstep(7.0, 11.5, r)) * smoothstep(0.6, 1.4, r);
    gl_Position = uViewProj * vec4(p, 1.0);
}
