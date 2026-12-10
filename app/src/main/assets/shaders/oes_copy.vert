attribute vec2 aPos;
uniform mat4 uTexMatrix;
varying vec2 vTex;
void main() {
    vec2 uv = aPos * 0.5 + 0.5;
    vTex = (uTexMatrix * vec4(uv, 0.0, 1.0)).xy;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
