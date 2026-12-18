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
// Build fingertip coordinates once per vertex, in the undeformed finger's local frame.
uniform vec3 uJ[21];
out vec4 vFinger;
out vec3 vRest;
void main() {
    int bone = int(aBone.x + 0.5);
    int finger = clamp((bone - 5) / 3, 0, 4);
    int tip = 4 + finger * 4;
    vec3 axis = uJ[tip] - uJ[tip - 1];
    float len = length(axis);
    axis /= len;
    float side = sign(uJ[4].x);
    vec3 back = finger == 0 ? vec3(0.7071 * side, 0.0, 0.7071) : vec3(0.0, 0.0, 1.0);
    vec3 across = normalize(cross(axis, back));
    back = cross(across, axis);
    vec3 delta = aPos - uJ[tip - 1];
    float along = dot(delta, axis);
    float width = finger == 0 ? 0.0104 : (finger == 4 ? 0.0076 : 0.0088);
    vFinger = vec4(dot(delta, across) / width, along / len, dot(delta, back) / width,
        bone >= 5 ? 1.0 : 0.0);

    // Taper the pads and flatten the nail bed. The knuckles retain their full width.
    vec3 rest = aPos;
    float pad = smoothstep(-0.3, 0.85, vFinger.y) * vFinger.w;
    rest -= across * dot(delta, across) * (0.11 * pad);
    rest -= back * max(dot(delta, back) - width * 0.48, 0.0) * (0.46 * pad);
    rest -= axis * max(along - len, 0.0) * 0.38 * pad;
    // A narrower wrist and a shallow arch across the palm.
    float wrist = 1.0 - smoothstep(0.0, 0.048, abs(rest.y));
    rest.x *= 1.0 - 0.085 * wrist;
    float palm = smoothstep(0.0, 0.04, rest.y) * (1.0 - smoothstep(0.065, 0.10, rest.y));
    rest.z += palm * 0.003 * (1.0 - smoothstep(0.0, 0.035, abs(rest.x)));
    mat4 m = uBones[int(aBone.x + 0.5)] * aWeight.x
           + uBones[int(aBone.y + 0.5)] * aWeight.y
           + uBones[int(aBone.z + 0.5)] * aWeight.z;
    vec4 w = m * vec4(rest, 1.0);
    vWorld = w.xyz;
    vNormal = mat3(m) * aNormal;
    vFade = aShade.y;
    vCrease = aShade.x;
    vRest = vec3(-side * aPos.x, aPos.yz);
    gl_Position = uViewProj * w;
}
