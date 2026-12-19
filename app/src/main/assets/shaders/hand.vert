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
uniform vec3 uJ[21];
void main() {
    ivec3 bone = ivec3(aBone + vec3(0.5));
    mat4 m = uBones[bone.x] * aWeight.x
           + uBones[bone.y] * aWeight.y
           + uBones[bone.z] * aWeight.z;
    vec4 w = m * vec4(aPos, 1.0);
    mat3 basis = mat3(m);
    // An affine blend of two rotations loses volume around a bent hinge.
    // Restore part of the lost radius near that joint only. Never bridge digits.
    int child = max(bone.x, bone.y);
    int joint = max(child - 5, 0) % 3;
    if (child >= 6 && joint > 0 && abs(bone.x-bone.y) == 1 && aWeight.y > 0.02) {
        vec3 arm = aPos - uJ[1 + ((child - 5) / 3) * 4 + joint];
        vec3 blended = basis * arm;
        float radius = length(arm);
        float loss = max(0.0, radius / max(0.001, length(blended)) - 1.0);
        float strength = (1.0 - smoothstep(0.011, 0.018, radius)) * min(1.0, 4.0*aWeight.y);
        w.xyz += blended * (min(0.32, loss) * 0.80 * strength);
    }
    vWorld = w.xyz;
    // Inverse transpose up to scale. No inverse and no undefined normalization.
    mat3 cof = mat3(cross(basis[1], basis[2]), cross(basis[2], basis[0]), cross(basis[0], basis[1]));
    vec3 n = cof * aNormal;
    vNormal = dot(n,n) > 0.00001 ? normalize(n) : normalize(mat3(uBones[bone.x]) * aNormal);
    vFade = smoothstep(0.0, 1.0, aShade.y);
    vCrease = aShade.x;
    gl_Position = uViewProj * w;
}
