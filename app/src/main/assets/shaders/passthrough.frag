uniform samplerExternalOES uTex;
uniform float uFade;
uniform float uAlpha;
varying vec2 vTex;
varying vec2 vUv;
void main() {
    // Soft edge so the end of the camera's view fades instead of cutting off hard.
    vec2 e = min(vUv, 1.0 - vUv);
    float edge = smoothstep(0.0, 0.035, min(e.x, e.y));
    float a = uAlpha * edge;
    // Premultiplied: full view when uAlpha = 1, a see-through blend (boundary warning) below.
    gl_FragColor = vec4(texture2D(uTex, vTex).rgb * uFade * a, a);
}
