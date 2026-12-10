in vec3 vDir;
uniform samplerCube uSky;
uniform float uDim;
out vec4 fragColor;
void main() { fragColor = vec4(texture(uSky, vDir).rgb * uDim, 1.0); }
