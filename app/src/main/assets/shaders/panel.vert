layout(location = 0) in vec3 aPos;   // x, y in -0.5..0.5
layout(location = 1) in vec2 aUv;
uniform mat4 uMvp;
uniform vec2 uSize;   // window size in metres
uniform float uArc;   // bend angle across the window, 0 = flat
out vec2 vUv;
out vec2 vLocal;
void main() {
    vec3 p;
    if (uArc > 0.0001) {
        float r = uSize.x / uArc;
        float a = aPos.x * uArc;
        p = vec3(sin(a) * r, aPos.y * uSize.y, r - cos(a) * r);
    } else {
        p = vec3(aPos.x * uSize.x, aPos.y * uSize.y, 0.0);
    }
    vUv = aUv;
    vLocal = aPos.xy * uSize;
    gl_Position = uMvp * vec4(p, 1.0);
}
