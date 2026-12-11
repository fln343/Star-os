// The board's top: the made texture (squares, frame, letters) with the move marks drawn over it.
in vec2 vUv;
uniform sampler2D uTex;
uniform sampler2D uMarks;   // 8x8, r = kind (see ChessScene)
uniform float uHalf;        // half the board's width in squares (with the frame)
uniform vec3 uLight;
uniform float uFade;
uniform float uFlip;        // 1: black near
uniform vec2 uHover;        // hovered square (file, rank), or -1
out vec4 fragColor;

void main() {
    vec3 c = texture(uTex, vUv).rgb;
    vec2 b = (vUv - 0.5) * 2.0 * uHalf;     // board-local x, -z in squares
    vec2 sq = vec2(b.x + 4.0, b.y + 4.0);   // 0..8 from the near-left corner
    if (sq.x >= 0.0 && sq.x < 8.0 && sq.y >= 0.0 && sq.y < 8.0) {
        vec2 cell = floor(sq);
        vec2 f = fract(sq) - 0.5;
        vec2 fr = uFlip > 0.5 ? vec2(7.0) - cell : cell; // file, rank
        float kind = texture(uMarks, (fr + 0.5) / 8.0).r * 255.0;
        float d = length(f);
        if (kind > 0.5 && kind < 1.5) c = mix(c, vec3(0.95, 0.85, 0.35), 0.40);          // last move
        else if (kind > 1.5 && kind < 2.5) c = mix(c, vec3(0.35, 0.85, 0.55), 0.55);     // selected
        else if (kind > 2.5 && kind < 3.5) c = mix(c, vec3(0.20, 0.55, 0.35), smoothstep(0.17, 0.14, d) * 0.85); // free square
        else if (kind > 3.5 && kind < 4.5) c = mix(c, vec3(0.20, 0.55, 0.35), smoothstep(0.38, 0.41, d) * 0.85 * (1.0 - smoothstep(0.5, 0.52, max(abs(f.x), abs(f.y))))); // capture
        else if (kind > 4.5 && kind < 5.5) c = mix(c, vec3(0.95, 0.15, 0.10), (1.0 - smoothstep(0.1, 0.55, d)) * 0.85); // king in check
        if (fr == uHover) c = mix(c, vec3(1.0), 0.18);
    }
    fragColor = vec4(c * uLight * uFade, 1.0);
}
