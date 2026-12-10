layout(location = 0) in vec3 aPos;
uniform mat4 uViewProj;
uniform float uSize;
uniform float uFloorY;
out vec3 vWorld;
void main() {
    vec3 w = vec3(aPos.x * uSize, uFloorY, -aPos.y * uSize);
    vWorld = w;
    gl_Position = uViewProj * vec4(w, 1.0);
}
