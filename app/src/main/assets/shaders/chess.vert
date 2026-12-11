// The chess set and table: position and normal, plus the position in the piece's own space for
// the wood grain and marble veins.
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec3 vNormal;
out vec3 vWorld;
out vec3 vLocal;
void main() {
    vNormal = mat3(uModel) * aNormal;
    vWorld = (uModel * vec4(aPos, 1.0)).xyz;
    vLocal = aPos;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
