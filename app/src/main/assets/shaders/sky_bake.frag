in vec2 vUv;
uniform vec3 uFaceX;
uniform vec3 uFaceY;
uniform vec3 uFaceZ;
out vec4 fragColor;
void main() {
    vec3 d = normalize(uFaceZ + vUv.x * uFaceX + vUv.y * uFaceY);
    fragColor = vec4(sky(d), 1.0);
}
