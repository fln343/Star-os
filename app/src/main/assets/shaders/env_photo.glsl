// 360-degree photo (equirectangular, image row 0 = top) sampled by direction.
uniform sampler2D uPano;
uniform float uYaw;
vec3 sky(vec3 d) {
    float az = atan(d.x, -d.z) + uYaw;
    float el = asin(clamp(d.y, -1.0, 1.0));
    vec2 uv = vec2(fract(0.5 + az / 6.2831853), 0.5 - el / 3.14159265);
    return textureLod(uPano, uv, 0.0).rgb;
}
