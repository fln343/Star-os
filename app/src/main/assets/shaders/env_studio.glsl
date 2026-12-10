// A bright minimal room seen from the eye position (baked, the floor is drawn live).
vec3 sky(vec3 d) {
    vec3 o = vec3(0.0, 1.6, 0.0);
    vec3 bmin = vec3(-7.0, 0.0, -7.0), bmax = vec3(7.0, 4.6, 7.0);
    vec3 inv = 1.0 / max(abs(d), vec3(1e-5)) * sign(d + 1e-7);
    vec3 t1 = (bmin - o) * inv, t2 = (bmax - o) * inv;
    vec3 tf = max(t1, t2);
    float t = min(min(tf.x, tf.y), tf.z);
    vec3 p = o + d * t;
    vec3 wall = vec3(0.90, 0.91, 0.93);
    vec3 col;
    float edge = min(min(abs(p.x - bmin.x), abs(p.x - bmax.x)), min(abs(p.z - bmin.z), abs(p.z - bmax.z)));
    if (tf.y <= tf.x && tf.y <= tf.z && d.y > 0.0) {
        col = vec3(0.95, 0.95, 0.96);
        vec2 g = fract(p.xz / 4.0 + 0.5) - 0.5;
        vec2 q = abs(g) - vec2(0.12);
        float sd = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - 0.03;
        col = mix(col, vec3(1.0), 1.0 - smoothstep(0.0, 0.01, sd));
        col += vec3(0.04, 0.04, 0.035) * exp(-max(sd, 0.0) * 18.0);
        col *= 0.88 + 0.12 * smoothstep(0.0, 2.0, edge);
    } else if (d.y <= 0.0 && tf.y <= tf.x && tf.y <= tf.z) {
        col = vec3(0.82, 0.80, 0.77);
    } else {
        float vy = p.y / 4.6;
        col = wall * (0.82 + 0.18 * smoothstep(0.0, 0.7, vy));
        col *= 0.90 + 0.10 * smoothstep(0.0, 1.2, edge);
        col = mix(col, vec3(0.75, 0.75, 0.77), 1.0 - smoothstep(0.10, 0.12, p.y));   // baseboard
        float strip = (1.0 - smoothstep(0.025, 0.04, abs(p.y - 1.05)));
        col = mix(col, vec3(0.62, 0.50, 0.38), strip * 0.85);                     // wood accent line
        col *= 0.92 + 0.08 * smoothstep(0.0, 0.6, 4.6 - p.y);
    }
    return col;
}
