// Our own hand (HandModel): one fixed shape, bent to the tracked hand by its bones here on the GPU.
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
// x: crease shade (darker between fingers), y: fade (the forearm fades out).
layout(location = 2) in vec2 aShade;
layout(location = 3) in vec3 aBone;
layout(location = 4) in vec3 aWeight;
uniform mat4 uViewProj;
uniform mat4 uBones[20];
out vec3 vNormal;
out vec3 vWorld;
out float vFade;
out float vCrease;
// Where this point sits on the resting hand: the nails and creases are drawn from it, so they stay on the fingers.
out vec3 vRest;
void main() {
    mat4 m = uBones[int(aBone.x + 0.5)] * aWeight.x
           + uBones[int(aBone.y + 0.5)] * aWeight.y
           + uBones[int(aBone.z + 0.5)] * aWeight.z;
    vec4 w = m * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vNormal = mat3(m) * aNormal;
    vFade = aShade.y;
    vCrease = aShade.x;
    vRest = aPos;
    gl_Position = uViewProj * w;
}
