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
uniform vec3 uContact[6];

// Occlusion comes from a pad on the facing side of a surface only.
// Evaluate on the mesh, independent of viewing angle and eye separation.
float shadeFrom(vec3 toPad, vec3 n, float inverseRadius2) {
    float proximity = max(0.0, 1.0 - dot(toPad,toPad) * inverseRadius2);
    return proximity * proximity * clamp(dot(n,toPad)*110.0, 0.0, 1.0);
}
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
        // Average the three transformed radii, preserving the actual
        // palm scale. Recover the outside arc and let the inner pad compress.
        vec3 lengths = vec3(length(mat3(uBones[bone.x])*arm),
                            length(mat3(uBones[bone.y])*arm),
                            length(mat3(uBones[bone.z])*arm));
        float target = dot(lengths, aWeight);
        float loss = clamp(target/max(0.001, length(blended)) - 1.0, 0.0, 0.63);
        float support = 1.0 - smoothstep(0.010, 0.020, radius);
        float dorsal = smoothstep(-0.006, 0.006, arm.z);
        float gain = loss * (0.55 + 0.42*dorsal) * support * smoothstep(0.02,0.29,aWeight.y);
        w.xyz += blended * gain;
    }
    vWorld = w.xyz;
    // Inverse transpose up to scale. No inverse and no undefined normalization.
    mat3 cof = mat3(cross(basis[1], basis[2]), cross(basis[2], basis[0]), cross(basis[0], basis[1]));
    vec3 n = cof * aNormal;
    vNormal = dot(n,n) > 0.00001 ? normalize(n) : normalize(mat3(uBones[bone.x]) * aNormal);
    vFade = smoothstep(0.0, 1.0, aShade.y);
    float shade = 0.0;
    for (int i=0; i<5; ++i) {
        shade = max(shade, shadeFrom(uContact[i]-w.xyz, vNormal, 1111.11));
    }
    float palm = shadeFrom(uContact[5]-w.xyz, vNormal, 330.58);
    vCrease = aShade.x * (1.0 - min(0.32, 0.32*shade + 0.21*palm));
    gl_Position = uViewProj * w;
}
