vec3 sky(vec3 d) {
    vec3 col = vec3(0.002, 0.003, 0.010);
    float band = exp(-pow(dot(d, normalize(vec3(0.3, 1.0, 0.2))), 2.0) * 9.0);
    float n1 = fbm3(d * 2.2 + 4.0);
    float n2 = fbm3(d * 4.6 - 2.0);
    vec3 neb = vec3(0.34, 0.11, 0.44) * smoothstep(0.42, 0.85, n1) + vec3(0.04, 0.28, 0.36) * smoothstep(0.48, 0.9, n2) * 0.8;
    col += neb * (0.35 + 0.9 * band);
    col += stars(d, 0.16, 1.2) * (0.8 + band);
    vec3 pc = normalize(vec3(0.55, 0.16, -0.82)) * 10.0;
    float pr = 3.0;
    float b = dot(d, pc);
    float c = dot(pc, pc) - pr * pr;
    float disc = b * b - c;
    vec3 L = normalize(vec3(-0.65, 0.35, 0.65));
    if (disc > 0.0 && b > 0.0) {
        float t = b - sqrt(disc);
        vec3 n = normalize(d * t - pc);
        float lam = max(dot(n, L), 0.0);
        float bands = fbm3(vec3(n.y * 9.0, n.x * 0.7, n.z * 0.7));
        vec3 pcol = mix(vec3(0.70, 0.42, 0.30), vec3(0.96, 0.82, 0.62), bands);
        col = pcol * (0.025 + 0.95 * lam);
        float rim = pow(1.0 - max(dot(n, -d), 0.0), 3.0);
        col += vec3(0.35, 0.55, 1.0) * rim * 0.55 * (0.25 + lam);
    } else if (b > 0.0) {
        float dd = sqrt(max(dot(pc, pc) - b * b, 0.0));
        col += vec3(0.30, 0.50, 1.0) * exp(-(dd - pr) * 4.0) * 0.35;
    }
    return col;
}
