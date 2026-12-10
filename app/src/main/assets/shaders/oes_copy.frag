uniform samplerExternalOES uTex;
varying vec2 vTex;
void main() { gl_FragColor = texture2D(uTex, vTex); }
