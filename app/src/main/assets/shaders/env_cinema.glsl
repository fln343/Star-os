// A cinema hall, seen from a seat in the middle rows (baked once; nothing here is drawn live).
// Stadium rows go down towards a big screen; red velvet seats, fabric walls with warm sconces,
// small ceiling lights, amber step lights along the aisles. All our own, made from shapes.

const float EYE = 1.15;          // seated eye height above our row
const float SLOPE = 0.25;        // the floor rises 25 cm per metre away from the screen
const float FRONT_Z = -13.2;     // the flat area in front of the screen starts here
const float SCREEN_Z = -14.5;
const float BACK_Z = 9.0;
const float HALF_W = 9.0;
const float CEIL = 8.0;
const float ROW_W = 6.9;         // seats span |x| < ROW_W; the aisles are beside them

float floorAt(float z) { return max(SLOPE * min(z, BACK_Z), SLOPE * FRONT_Z); }

// Distance along the ray to a plane z = zp (or a big number).
float hitZ(vec3 o, vec3 d, float zp) {
    if (abs(d.z) < 1e-5) return 1e9;
    float t = (zp - o.z) / d.z;
    return t > 1e-4 ? t : 1e9;
}

vec3 velvet(float x, float yIn, float h) {
    // One seat every 0.62 m: dark gaps between them, a lighter rounded top edge.
    float u = fract(x / 0.62 + 0.5);
    float gap = smoothstep(0.0, 0.08, u) * smoothstep(1.0, 0.92, u);
    float top = smoothstep(h - 0.18, h - 0.02, yIn);
    vec3 c = vec3(0.30, 0.035, 0.05) * (0.55 + 0.45 * gap);
    c += vec3(0.16, 0.03, 0.04) * top * gap;
    c *= 0.7 + 0.3 * smoothstep(0.0, h, yIn);
    return c;
}

vec3 screenLight(vec3 p) {
    // Soft cool light from the idle screen, stronger near the front.
    float dz = max(p.z - SCREEN_Z, 0.0);
    return vec3(0.55, 0.62, 0.78) * (0.10 + 0.9 * exp(-dz / 5.0));
}

vec3 sconces(vec3 p) {
    // Warm wall lights every 3 m, a little above head height.
    float z = p.z - 3.0 * floor(p.z / 3.0 + 0.5);
    float y = p.y - (floorAt(p.z) + 2.7);
    float r2 = z * z * 3.0 + y * y * 6.0;
    return vec3(1.0, 0.62, 0.30) * (0.9 * exp(-r2 * 2.5) + 0.12 * exp(-r2 * 0.25));
}

vec3 sky(vec3 d) {
    vec3 o = vec3(0.0, EYE, 0.0);
    float best = 1e9;
    vec3 col = vec3(0.0);

    // Walls, ceiling and back wall: the inside of a box.
    vec3 bmin = vec3(-HALF_W, -10.0, SCREEN_Z), bmax = vec3(HALF_W, CEIL, BACK_Z);
    vec3 inv = 1.0 / max(abs(d), vec3(1e-5)) * sign(d + 1e-7);
    vec3 t1 = (bmin - o) * inv, t2 = (bmax - o) * inv;
    vec3 tf = max(t1, t2);
    float tb = min(min(tf.x, tf.y), tf.z);
    vec3 pb = o + d * tb;
    best = tb;
    if (tf.z <= tf.x && tf.z <= tf.y && d.z < 0.0) {
        // Front wall: the screen in a black frame, red curtains beside it.
        float sx = abs(pb.x), sy = pb.y - (-1.6);
        float inScreen = step(sx, 7.0) * step(0.0, sy) * step(sy, 7.9);
        float frame = step(sx, 7.35) * step(-0.35, sy) * step(sy, 8.25);
        vec3 curtain = vec3(0.34, 0.03, 0.05) * (0.45 + 0.55 * pow(abs(sin(pb.x * 7.0)), 0.6));
        curtain *= 0.55 + 0.45 * smoothstep(-3.5, 6.0, pb.y);
        col = mix(curtain, vec3(0.015), frame);
        vec2 q = vec2(sx / 7.0, (sy - 3.95) / 3.95);
        float vig = 1.0 - 0.35 * dot(q, q);
        // The screen itself is dark: your own screen is put right over it (one screen, the one you use).
        col = mix(col, vec3(0.025, 0.027, 0.035) * vig, inScreen);
    } else if (tf.z <= tf.x && tf.z <= tf.y) {
        // Back wall with the projector window.
        col = vec3(0.045, 0.035, 0.05);
        vec2 w = vec2(pb.x, pb.y - 6.2);
        col += vec3(0.9, 0.9, 1.0) * exp(-dot(w, w) * 18.0);
    } else if (tf.y <= tf.x && d.y > 0.0) {
        // Ceiling: dark, with a grid of small soft downlights.
        col = vec3(0.025, 0.028, 0.045);
        vec2 g = pb.xz / vec2(3.0, 2.5);
        vec2 f = fract(g) - 0.5;
        float dot2 = dot(f, f);
        col += vec3(0.95, 0.85, 0.7) * (exp(-dot2 * 900.0) * 1.4 + exp(-dot2 * 40.0) * 0.05);
        col += screenLight(pb) * 0.08;
    } else {
        // Side walls: velvet fabric in deep folds, lit by the sconces.
        col = vec3(0.13, 0.02, 0.035) * (0.55 + 0.45 * pow(abs(sin(pb.z * 5.0)), 0.7));
        col *= 0.6 + 0.4 * smoothstep(floorAt(pb.z), floorAt(pb.z) + 4.0, pb.y);
        col += sconces(pb) * 0.85;
        col += screenLight(pb) * 0.10;
    }

    // The stepped floor: a slope, then a flat area in front of the screen.
    float den = d.y - SLOPE * d.z;
    float ts = abs(den) > 1e-5 ? (SLOPE * o.z - o.y) / den : 1e9;
    if (ts > 1e-4 && ts < best) {
        vec3 p = o + d * ts;
        if (p.z >= FRONT_Z && p.z <= BACK_Z && abs(p.x) <= HALF_W) {
            best = ts;
            col = vec3(0.035, 0.03, 0.045) * (0.8 + 0.4 * noise2(p.xz * 6.0));
            // Amber step lights along both aisles, one per row.
            float az = fract(p.z) - 0.5;
            float ax = abs(p.x) - 7.6;
            col += vec3(1.0, 0.6, 0.25) * exp(-(ax * ax * 40.0 + az * az * 300.0)) * 1.2;
            col += screenLight(p) * 0.12;
        }
    }
    float tflat = (SLOPE * FRONT_Z - o.y) / min(d.y, -1e-5);
    if (d.y < 0.0 && tflat > 1e-4 && tflat < best) {
        vec3 p = o + d * tflat;
        if (p.z < FRONT_Z && p.z >= SCREEN_Z) {
            best = tflat;
            col = vec3(0.03, 0.03, 0.04) + screenLight(p) * 0.18;
        }
    }

    // Rows of seats: a seat back stands on each row, in front of us and behind us.
    for (int k = -8; k <= 13; k++) {
        if (k == 0) continue;               // our own row: we sit in it
        float zr = 0.45 - float(k);         // the back of row k
        if (zr < FRONT_Z || zr > BACK_Z - 0.5) continue;
        float t = hitZ(o, d, zr);
        if (t >= best) continue;
        vec3 p = o + d * t;
        float base = floorAt(zr);
        float h = 1.02;
        if (abs(p.x) < ROW_W && p.y > base && p.y < base + h) {
            best = t;
            col = velvet(p.x, p.y - base, h);
            col += screenLight(p) * 0.08 * smoothstep(base, base + h, p.y);
        }
    }
    return col;
}
