layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUv;
uniform float uFlipV;
out vec2 vUv;
// The stream picture fills the whole eye view (it is already rendered for this eye's field of view).
void main() {
    vUv = vec2(aUv.x, mix(aUv.y, 1.0 - aUv.y, uFlipV));
    gl_Position = vec4(aPos.xy * 2.0, 0.0, 1.0);
}
