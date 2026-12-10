layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aInst;   // x, z, width, depth
layout(location = 3) in vec2 aInst2;  // height, seed
uniform mat4 uViewProj;
uniform float uMirror;
uniform float uFloorY;
out vec3 vWorld;
out vec3 vLocal;
out vec3 vNormal;
out vec3 vSize;
flat out float vSeed;
void main() {
    vec3 size = vec3(aInst.z, aInst2.x, aInst.w);
    vec3 local = aPos * size;
    vec3 w = vec3(aInst.x, 0.0, aInst.y) + local;
    w.y = uFloorY + w.y * uMirror;
    vLocal = local; vSize = size; vNormal = aNormal; vSeed = aInst2.y; vWorld = w;
    gl_Position = uViewProj * vec4(w, 1.0);
}
