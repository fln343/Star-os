vec3 sky(vec3 d) {
    float h = d.y;
    vec3 zenith = vec3(0.004, 0.007, 0.022);
    vec3 horizon = vec3(0.055, 0.055, 0.12);
    vec3 col = mix(horizon, zenith, pow(clamp(h, 0.0, 1.0), 0.45));
    col += vec3(0.22, 0.12, 0.07) * exp(-max(h, 0.0) * 16.0) * 0.55;   // city glow
    col += stars(d, 0.10, 1.0) * smoothstep(0.03, 0.3, h);
    vec3 md = normalize(vec3(-0.45, 0.42, -0.75));
    float c = dot(d, md);
    col += vec3(0.22, 0.25, 0.32) * pow(max(c, 0.0), 300.0) * 0.7;
    col = mix(col, vec3(0.94, 0.94, 0.86), smoothstep(0.99950, 0.99962, c));
    if (h < 0.0) col = mix(horizon * 0.5, vec3(0.008, 0.008, 0.016), clamp(-h * 5.0, 0.0, 1.0));
    return col;
}
