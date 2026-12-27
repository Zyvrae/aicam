#version 300 es
// The Look, then the edges. The same steps as Finish.look in Kotlin, which does the saved photo: change both or none.
// PASS 0 looks every colour up in the table. PASS 1 makes edges crisper and adds a trace of grain against bands.
precision highp float;
precision highp int;
precision highp sampler3D;
uniform sampler2D photo;
uniform sampler3D cube;
uniform float side;
uniform float much;
uniform float sharp;
uniform float core;
out vec4 to;

#if PASS == 0
void main() {
    vec3 c = texelFetch(photo, ivec2(gl_FragCoord.xy), 0).rgb;
    if (much > 0.) c = mix(c, texture(cube, (c * (side - 1.) + .5) / side).rgb, much);
    to = vec4(c, 1.);
}
#else
float y(ivec2 p) { return dot(texelFetch(photo, p, 0).rgb, vec3(77., 150., 29.) / 256.); }

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy), size = textureSize(photo, 0);
    vec3 c = texelFetch(photo, p, 0).rgb;
    float more = 0.;
    if (sharp > .01 && p.x >= 2 && p.y >= 2 && p.x < size.x - 2 && p.y < size.y - 2) {
        float v = y(p);
        float u = y(p + ivec2(0, -1)), d = y(p + ivec2(0, 1)), l = y(p + ivec2(-1, 0)), r = y(p + ivec2(1, 0));
        float a = y(p + ivec2(-1, -1)), b = y(p + ivec2(1, -1)), e = y(p + ivec2(-1, 1)), f = y(p + ivec2(1, 1));
        float far = y(p + ivec2(-2, 0)) + y(p + ivec2(2, 0)) + y(p + ivec2(0, -2)) + y(p + ivec2(0, 2));
        float m = v - (4. * v + 2. * (u + d + l + r) + a + b + e + f + .5 * far) / 18.;
        m = sign(m) * max(abs(m) - core, 0.);
        if (m != 0.) {
            float hi = max(max(max(u, d), max(l, r)), max(max(a, b), max(e, f)));
            float lo = min(min(min(u, d), min(l, r)), min(min(a, b), min(e, f)));
            more = clamp(v + m * sharp * 2.4, min(v, lo) - .012, max(v, hi) + .012) - v;
        }
    }
    uint h = uint(p.x) * 374761393u + uint(p.y) * 668265263u;
    h = (h ^ (h >> 13)) * 1274126177u;
    h = h ^ (h >> 16);
    float dither = .5 + (float(h & 1023u) - float((h >> 10) & 1023u)) / 1023. * .5;
    to = vec4(clamp(floor((c + more) * 255. + dither), 0., 255.) / 255., 1.);
}
#endif
