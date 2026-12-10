vec3 sky(vec3 d) {
    float h = d.y;
    vec3 sunDir = normalize(vec3(0.0, 0.07, -1.0));
    vec3 zen = vec3(0.10, 0.14, 0.34), mid = vec3(0.86, 0.46, 0.42), hor = vec3(1.0, 0.70, 0.40);
    float t = clamp(h, 0.0, 1.0);
    vec3 col = mix(hor, mid, smoothstep(0.0, 0.16, t));
    col = mix(col, zen, smoothstep(0.14, 0.75, t));
    float sd = dot(d, sunDir);
    col += vec3(1.0, 0.55, 0.25) * pow(max(sd, 0.0), 8.0) * 0.45;
    col += vec3(1.0, 0.78, 0.48) * pow(max(sd, 0.0), 80.0) * 0.7;
    col = mix(col, vec3(1.0, 0.94, 0.78) * 1.3, smoothstep(0.99925, 0.99955, sd));
    if (h > 0.0) {
        vec2 p = d.xz / (h + 0.22);
        float c = fbm2(p * vec2(1.1, 3.2) + 3.0);
        float cl = smoothstep(0.52, 0.78, c) * smoothstep(0.0, 0.07, h) * (1.0 - smoothstep(0.25, 0.55, h));
        vec3 ccol = mix(vec3(0.52, 0.30, 0.44), vec3(1.0, 0.66, 0.46), pow(max(sd, 0.0), 2.5));
        col = mix(col, ccol, cl * 0.75);
    }
    float az = atan(d.x, -d.z);
    vec2 ring = vec2(cos(az), sin(az));
    float farH = 0.030 + 0.050 * fbm2(ring * 1.6 + 2.0);
    float nearH = 0.006 + 0.060 * smoothstep(0.35, 0.75, fbm2(ring * 2.3 + 9.0));
    if (h < farH) col = mix(col, vec3(0.62, 0.40, 0.48), 0.78);
    if (h < nearH) col = vec3(0.16, 0.09, 0.15);
    if (h < 0.0) col = vec3(0.10, 0.06, 0.09);
    return col;
}
