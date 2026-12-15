layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in float aFade;
uniform mat4 uViewProj;
out vec3 vNormal;
out vec3 vWorld;
out float vFade;
void main() {
    // The hand shape is built in world space every frame.
    vNormal = aNormal;
    vWorld = aPos;
    vFade = aFade;
    gl_Position = uViewProj * vec4(aPos, 1.0);
}
