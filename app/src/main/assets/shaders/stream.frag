in vec2 vUv;
uniform sampler2D uTex;
uniform float uFade;
out vec4 fragColor;
void main() { fragColor = vec4(texture(uTex, vUv).rgb * uFade, 1.0); }
