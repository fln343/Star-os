attribute vec3 aPos;
attribute vec2 aUv;
uniform mat4 uMvp;
// Maps the quad's corners to the camera texture, upright (rotation and crop included).
uniform mat4 uTexMatrix;
varying vec2 vTex;
varying vec2 vUv;
void main() {
    vTex = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
