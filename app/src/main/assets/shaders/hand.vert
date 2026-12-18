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
    // Keep a rounded pad, with a little more volume on the palm side.
    vec3 rest = aPos;
    float reach = along / len;
    float pad = bone >= 5 ? smoothstep(-0.6, 0.95, reach) : 0.0;
    float scale = finger == 0 ? 0.055 : 0.095;
    rest -= across * dot(delta, across) * (scale * pad);
    rest -= back * pad * (0.00065 + 0.11 * dot(delta, back));
    rest -= axis * max(along - len, 0.0) * 0.18 * pad;
    // Relax the straight sides of the fingers around each joint.
    vec3 normal = aNormal;
    if (bone >= 5) {
        float d = min(distance(aPos, uJ[tip - 2]), distance(aPos, uJ[tip - 1]));
        float joint = 1.0 - smoothstep(0.009, 0.019, d);
        rest += normal * (0.00065 * joint);
    }

    // Recess the soft web at the knuckles so it doesn't stretch up the
    // upright finger as the adjacent finger bends down.
    vec3 webDist = abs(vec3(aPos.x * side) - vec3(0.019, -0.005, -0.025));
    vec3 channel = 1.0 - smoothstep(vec3(0.0), vec3(0.012), webDist);
    vec3 root = smoothstep(vec3(0.087, 0.085, 0.075), vec3(0.128, 0.124, 0.106), vec3(aPos.y));
    vec3 end = 1.0 - smoothstep(vec3(0.128, 0.124, 0.106), vec3(0.157, 0.154, 0.134), vec3(aPos.y));
    rest.y -= dot(channel * root * end, vec3(0.022, 0.018, 0.011));

    // A cupped palm, with soft masses at the thumb base and outside heel.
    // Evaluate the slope with the height so highlights follow the new contour.
    float sideX = aPos.x * side;
    float wrist = 1.0 - smoothstep(0.0, 0.052, abs(aPos.y));
    rest.x *= 1.0 - 0.035 * wrist;
    vec2 xy = vec2(sideX, aPos.y);
    vec2 arch = (xy - vec2(0.0, 0.052)) / vec2(0.030, 0.036);
    vec2 thumb = (xy - vec2(0.021, 0.037)) / vec2(0.016, 0.027);
    vec2 heel = (xy - vec2(-0.019, 0.032)) / vec2(0.014, 0.026);
    float inner = 1.0 - smoothstep(-0.014, 0.006, aPos.z);
    float cup = 0.0048 * exp(-dot(arch, arch));
    float ball = -0.005 * inner * exp(-dot(thumb, thumb));
    float outer = -0.003 * inner * exp(-dot(heel, heel));
    rest.z += cup + ball + outer;
    vec2 slope = -2.0 * (cup * arch / vec2(0.030, 0.036) +
        ball * thumb / vec2(0.016, 0.027) + outer * heel / vec2(0.014, 0.026));
    normal.xy -= normal.z * slope * vec2(side, 1.0);
    mat4 m = uBones[int(aBone.x + 0.5)] * aWeight.x
           + uBones[int(aBone.y + 0.5)] * aWeight.y
           + uBones[int(aBone.z + 0.5)] * aWeight.z;
    vec4 w = m * vec4(rest, 1.0);
    vWorld = w.xyz;
    // Cofactors handle nonuniformly stretched bones without a matrix inverse.
    mat3 basis = mat3(m);
    mat3 normals = mat3(cross(basis[1], basis[2]), cross(basis[2], basis[0]), cross(basis[0], basis[1]));
    vec3 n = normals * normal;
    vNormal = dot(n, n) > 0.00001 ? normalize(n) : normal;
    vFade = smoothstep(0.0, 1.0, aShade.y) * smoothstep(-0.093, -0.008, aPos.y);
    vCrease = aShade.x;
    gl_Position = uViewProj * w;
}
