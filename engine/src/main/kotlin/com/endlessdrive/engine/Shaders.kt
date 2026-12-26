package com.endlessdrive.engine

/**
 * GLSL ES 3.00. Shared per-frame constants travel in one vec4 array (uF); see [Env.pack] for the layout.
 * Lighting is linear; every material tone-maps on output (so MSAA resolves clean edges) and stores how far it
 * exceeded white in alpha, which is all the bloom pass needs.
 */
internal object Shaders {
    private const val HEAD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2DShadow;
uniform vec4 uF[24];
#define SUN uF[0].xyz
#define NIGHT uF[0].w
#define SUNCOL uF[1].rgb
#define WET uF[1].w
#define SKYAMB uF[2].rgb
#define TIME uF[2].w
#define GNDAMB uF[3].rgb
#define FOG uF[4].rgb
#define DENS uF[4].w
#define FOGSUN uF[5].rgb
#define FOGH uF[5].w
#define ZEN uF[6].rgb
#define CLOUD uF[6].w
#define HEADPOS uF[7].xyz
#define HEADK uF[7].w
#define HEADDIR uF[8].xyz
#define EXPOSURE uF[8].w
#define CAM uF[9].xyz
#define SHK uF[10]
#define ORB uF[11].xyz
#define MOON uF[11].w
#define CLOUDLIT uF[12].rgb
#define CLOUDDARK uF[13].rgb
#define DISC uF[14].rgb
#define SCREEN uF[15]
#define LAMP0 16
#define CLIP uF[22]
"""

    private const val LIB = """
vec3 lin(vec3 c) { return c * c * (c * 0.2 + 0.8); }
float ign(vec2 p) { return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))); }
vec3 horizon(vec3 v) {
  vec2 h = normalize(v.xz + 1e-5); vec2 s = normalize(SUN.xz + 1e-5);
  float m = dot(h, s) * 0.5 + 0.5;
  return mix(FOG, FOGSUN, m * m * m * m * (0.55 + 0.45 * m * m));
}
vec3 fogged(vec3 c, vec3 p) {
  float d = length(p);
  float x = d * DENS;
  float f = 1.0 - exp(-x * sqrt(x));
  float wy = max(p.y + CAM.y - 14.0, 0.0);
  f *= 0.30 + 0.70 * exp(-wy * FOGH);
  return mix(c, horizon(p), f);
}
vec4 finish(vec3 c) {
  c *= EXPOSURE;
  float over = max(max(c.r, c.g), c.b);
  vec3 t = (c * (2.51 * c + 0.03)) / (c * (2.43 * c + 0.59) + 0.14);
  // half-way to a hue-preserving curve: bright paint and leaves stay orange and green instead of turning yellow
  float tm = (over * (2.51 * over + 0.03)) / (over * (2.43 * over + 0.59) + 0.14);
  t = mix(t, c * (tm / max(over, 1e-4)), 0.55);
  t = pow(clamp(t, 0.0, 1.0), vec3(0.4545));
  t += (ign(gl_FragCoord.xy) - 0.5) / 255.0;
  return vec4(t, 1.0 - exp(-max(over - 1.1, 0.0) * 0.55));
}
"""

    private const val LIGHT = """
uniform sampler2DShadow uShadow;
uniform mat4 uShadowM[2];
float tap(vec2 uv, float z) { return texture(uShadow, vec3(uv, z)); }
// Arrays are only ever indexed with constants: SwiftShader also executes reads for pixels that skip them.
float cascade(vec3 c, float i, float k) {
  float m = max(abs(c.x), abs(c.y));
  if (m > 0.99) return 1.0;
  vec2 uv = vec2((c.x * 0.5 + 0.5 + i) * 0.5, c.y * 0.5 + 0.5);
  vec2 t = vec2(SHK.x * 0.5, SHK.x) * k;
  float z = c.z * 0.5 + 0.5 - 0.0006;
  float s = tap(uv + t * vec2(-0.35, -1.0), z) + tap(uv + t * vec2(1.0, -0.35), z) + tap(uv + t * vec2(0.35, 1.0), z) + tap(uv + t * vec2(-1.0, 0.35), z);
  s *= 0.25;
  return i > 0.5 ? mix(s, 1.0, smoothstep(0.55, 0.98, m)) : s;     // the far edge fades to full light, it never shows as a line
}
float shadow(vec3 p, vec3 n) {
  if (SHK.w <= 0.0) return 1.0;
  vec3 q = p + n * (0.03 + 0.0006 * length(p));
  vec3 c = (uShadowM[0] * vec4(q, 1.0)).xyz;
  float w = smoothstep(0.78, 0.97, max(abs(c.x), abs(c.y)));
  float s = 0.0;
  if (w < 1.0) s = cascade(c, 0.0, 0.75) * (1.0 - w);
  if (w > 0.0) s += cascade((uShadowM[1] * vec4(p + n * 0.22, 1.0)).xyz, 1.0, 0.7) * w;
  return mix(1.0, s, SHK.w);
}
float lamp(vec4 q, vec3 p, vec3 n) {
  vec3 d = q.xyz - p; float r2 = max(dot(d, d), 1e-3);
  return max(q.w, 0.0) / (1.0 + r2 * 0.030) * smoothstep(900.0, 200.0, r2) * (0.15 + 0.85 * max(dot(n, d * inversesqrt(r2)), 0.0));
}
vec3 locals(vec3 p, vec3 n) {
  vec3 l = vec3(0.0);
  if (HEADK > 0.01) {
    vec3 d = p - HEADPOS;
    float along = dot(d, HEADDIR);
    if (along > 0.2) {
      vec3 side = d - HEADDIR * along;
      float w = 0.55 + along * 0.17;
      float x = length(side.xz) / w;
      float cut = smoothstep(0.55 + along * 0.022, -0.25, side.y);
      float beam = exp(-x * x * 1.5) * smoothstep(0.2, 5.0, along) * (0.18 + 0.82 * cut);
      beam *= 26.0 / (26.0 + along * along * 0.075) * smoothstep(120.0, 60.0, along);
      vec3 toL = normalize(-d);
      l += vec3(1.0, 0.93, 0.80) * HEADK * beam * (0.35 + 0.65 * max(dot(n, toL), 0.0));
    }
  }
  if (NIGHT > 0.02) l += vec3(1.0, 0.70, 0.40) * (lamp(uF[LAMP0], p, n) + lamp(uF[LAMP0 + 1], p, n) + lamp(uF[LAMP0 + 2], p, n)
    + lamp(uF[LAMP0 + 3], p, n) + lamp(uF[LAMP0 + 4], p, n) + lamp(uF[LAMP0 + 5], p, n));
  return l;
}
vec3 ambient(vec3 n) { return mix(GNDAMB, SKYAMB, n.y * 0.5 + 0.5); }
"""

    /** Sky colour as seen in glossy reflections: gradient, soft clouds, a dark treeline and ground. */
    private const val MIRROR = """
uniform sampler2D uNoise;
vec3 mirrorSky(vec3 r, float soft) {
  float y = r.y;
  vec3 hz = horizon(r);
  vec3 c = mix(hz, ZEN, smoothstep(0.0, 0.9, sqrt(max(y, 0.0))));
  vec2 q = r.xz / (abs(y) + 0.25);
  float cl = texture(uNoise, q * 0.11 + 0.3).r;
  c = mix(c, CLOUDLIT, smoothstep(0.75 - CLOUD * 0.6, 1.05 - CLOUD * 0.5, cl) * smoothstep(0.02, 0.3, y) * 0.45);
  float tl = texture(uNoise, vec2(atan(r.x, r.z) * 0.32, 0.37)).r;
  float edge = 0.02 + 0.10 * tl;
  vec3 gnd = mix(GNDAMB * 0.55, hz * 0.45, 0.25);
  c = mix(gnd, c, smoothstep(edge - 0.03 - soft, edge + 0.03 + soft, y));
  float s = max(dot(r, SUN), 0.0);
  return c + SUNCOL * (pow(s, 6.0) * 0.05);
}
"""

    // ------------------------------------------------------------------ solid objects

    const val SOLID_VS = HEAD + """
in vec3 aPos; in vec3 aNormal; in vec2 aUv; in vec4 aColor; in vec4 aSurf;
uniform mat4 uVP; uniform mat4 uModel; uniform vec4 uMode;   // uMode.y = how far the nose is stove in
out vec3 vP; out vec3 vN; out vec2 vUv; out vec4 vC; out vec4 vS; out vec3 vL;
void main() {
  vec3 p = aPos, m = aNormal;
  if (uMode.y > 0.0) {
    float k = uMode.y * smoothstep(-0.95, -2.0, p.z);
    float f = sin(p.x * 5.1 + 0.7) * 0.5 + sin(p.x * 11.0 + p.y * 9.0) * 0.3;
    p.z += k * (0.42 + 0.16 * f);
    p.y += k * 0.10 * sin(p.x * 7.0 + p.z * 13.0) + uMode.y * 0.17 * exp(-pow((aPos.z + 1.28) / 0.24, 2.0)) * smoothstep(0.60, 0.74, p.y) * (0.8 + 0.4 * f);
    p.x *= 1.0 + k * 0.05 * f;
    m += k * 0.75 * vec3(sin(p.z * 21.0 + p.y * 7.0), 0.6 * sin(p.x * 15.0 + p.z * 11.0), 0.5 * sin(p.x * 19.0));
  }
  vec4 w = uModel * vec4(p, 1.0);
  vP = w.xyz; vN = (uModel * vec4(m, 0.0)).xyz; vUv = aUv; vC = aColor; vS = aSurf; vL = aPos;
  gl_Position = uVP * w;
}
"""

    /** Beyond 2.4 km the land sinks below the horizon: new slabs rise slowly into view instead of appearing. Returns how far. */
    private const val SINK = "float sink(vec3 p) { return max(p.y + CAM.y + 18.0, 0.0) * smoothstep(2400.0, 3500.0, length(p.xz)); }\n"
    const val LAND_VS = HEAD + SINK + """
in vec3 aPos; in vec3 aNormal; in vec2 aUv; in vec4 aColor; in vec4 aSurf;
uniform mat4 uVP; uniform mat4 uModel;
out vec3 vP; out vec3 vN; out vec2 vUv; out vec4 vC; out vec4 vS; out vec3 vL;
void main() {
  vec4 w = uModel * vec4(aPos, 1.0);
  float k = sink(w.xyz); w.y -= k;
  vP = w.xyz; vN = (uModel * vec4(aNormal, 0.0)).xyz; vUv = vec2(k, 0.0); vC = aColor; vS = aSurf; vL = aPos;
  gl_Position = uVP * w;
}
"""

    const val SOLID_FS = HEAD + LIB + LIGHT + MIRROR + """
in vec3 vP; in vec3 vN; in vec2 vUv; in vec4 vC; in vec4 vS; in vec3 vL;
uniform sampler2D uDecal;
uniform vec4 uTint;   // rgb tint, a = emission gain
uniform vec4 uMode;   // x = screen-door opacity, z = simple (reflection pass), w = number plate shift
out vec4 o;
float wpY(vec3 p) { return p.y + CAM.y; }
void main() {
  if (uMode.x < 1.0 && ign(gl_FragCoord.xy) > uMode.x) discard;
  if (dot(vP, CLIP.xyz) < CLIP.w) discard;
  vec3 n = normalize(vN); if (!gl_FrontFacing) n = -n;
  vec3 v = normalize(vP);
  vec3 alb = vC.rgb;
  if (vUv.x >= 0.0) {
    vec2 uv = vUv;
    if (uMode.w > 0.0 && uv.x > 0.875 && uv.y > 0.2187 && uv.y < 0.375) uv.y = 0.21875 + mod(uv.y - 0.21875 + uMode.w * 0.03125, 0.15625);   // every car its own plate
    alb *= texture(uDecal, uv).rgb;
  }
  if (abs(vS.y - 0.0118) < 0.002) {                                    // painted weatherboard
    float by = fract(wpY(vP) / 0.17), bw = fwidth(wpY(vP) / 0.17);
    alb *= 1.0 - 0.30 * smoothstep(0.16 + bw, 0.0, by) * smoothstep(0.9, 0.25, bw) + 0.05 * (by - 0.5) * smoothstep(0.9, 0.25, bw);
  }
  alb = lin(alb) * mix(vec3(1.0), lin(uTint.rgb), vC.a);
  float ao = vS.w, gloss = vS.x, refl = vS.y;
  float em = vS.z < 0.5 ? vS.z * 2.0 * smoothstep(0.35, 0.8, NIGHT) : (vS.z - 0.5) * 2.0;
  float nl = max(dot(n, SUN), 0.0);
  float sh = nl > 0.0 && uMode.z < 0.5 ? shadow(vP, n) : 1.0;
  vec3 c = alb * (1.0 - refl * 0.35) * (SUNCOL * nl * sh + ambient(n) * ao + locals(vP, n));
  if (refl > 0.7 && refl < 0.9 && gloss > 0.9) c *= 0.18;               // house windows: dark rooms by day
  if (uMode.z < 0.5 && gloss > 0.3) {
    vec3 r = reflect(v, n);
    float fr = pow(1.0 - max(-dot(v, n), 0.0), 5.0);
    float k = refl * (0.17 + 0.83 * fr) + refl * refl * 0.12;
    if (refl > 0.9) {
      // behind the glass: a dark cabin with headrests, seen with parallax; clearer when looked at straight on
      vec3 q = vL + v * 0.55;
      float hr = smoothstep(0.16, 0.11, abs(abs(q.x) - 0.36)) * smoothstep(0.02, -0.03, q.y - 1.06) + smoothstep(0.62, 0.56, abs(q.x)) * smoothstep(0.02, -0.03, q.y - 0.88);
      c = mix(vec3(0.030, 0.033, 0.036), vec3(0.007), clamp(hr, 0.0, 1.0)) * (ambient(vec3(0.0, 1.0, 0.0)) * 1.2 + SUNCOL * sh * 0.25);
      k = 0.13 + 0.87 * fr;
    }
    float occ = mix(ao, 1.0, 0.25) * mix(0.55, 1.0, smoothstep(-0.2, 0.3, r.y));
    c = c * (1.0 - k * 0.6) + mirrorSky(r, (1.0 - gloss) * 0.5) * k * occ;
    vec3 h = normalize(SUN - v);
    float ndh = max(dot(n, h), 0.0);
    float p = mix(24.0, 900.0, gloss * gloss);
    c += SUNCOL * sh * step(0.0001, nl) * (pow(ndh, p) * p * 0.006 * refl + pow(ndh, 40.0) * 0.12 * refl) * (0.35 + fr);
  }
  c += alb * em * uTint.a;
  o = finish(fogged(c, vP));
}
"""

    /** Shield bubble: fresnel shell with a travelling hexagon-ish shimmer. Premultiplied, additive. */
    const val BUBBLE_FS = HEAD + LIB + """
in vec3 vP; in vec3 vN; in vec2 vUv; in vec4 vC; in vec4 vS; in vec3 vL;
uniform vec4 uTint; uniform vec4 uMode;
out vec4 o;
void main() {
  vec3 n = normalize(vN); vec3 v = normalize(vP);
  float f = 1.0 - abs(dot(n, v));
  float rim = pow(f, 3.2) * 0.85 + 0.035;
  vec2 g = vec2(atan(vL.x, vL.z) * 7.64, vL.y * 7.5);
  vec2 a = fract(g + vec2(step(1.0, mod(g.y, 2.0)) * 0.5, 0.0)) - 0.5;
  float cell = smoothstep(0.40, 0.48, max(abs(a.x), abs(a.y)));
  float sweep = pow(0.5 + 0.5 * sin(vL.y * 3.0 - TIME * 4.0), 6.0);
  rim += cell * (0.05 + 0.20 * sweep) * smoothstep(0.02, 0.5, f);
  if (vL.y < -0.55) discard;
  o = vec4(mix(vec3(0.16, 0.55, 1.0), vec3(0.75, 0.95, 1.0), rim) * rim * uTint.a, 0.0);
}
"""

    // ------------------------------------------------------------------ road

    const val ROAD_FS = HEAD + LIB + LIGHT + MIRROR + """
in vec3 vP; in vec3 vN; in vec2 vUv; in vec4 vC; in vec4 vS; in vec3 vL;
uniform sampler2D uRoadTex; uniform sampler2D uRefl;
uniform vec4 uMode;
out vec4 o;
float band(float x, float c, float hw, float w) { return smoothstep(hw + w, hw - w, abs(x - c)); }
float h1(float n) { return fract(sin(n * 127.1) * 43758.5453); }
void main() {
  float x = vUv.x, s = vUv.y, ax = abs(x);
  float w = fwidth(x) * 0.75 + 0.002, ws = fwidth(s) * 0.75 + 0.004;
  vec4 a = texture(uRoadTex, vec2(x, s) * 0.625);
  vec4 b = texture(uRoadTex, vec2(x, s) * 0.03125 + 0.13);
  vec4 b2 = texture(uRoadTex, vec2(x * 0.125, s * 0.0078125) + 0.4);
  float dist = length(vP);
  float grain = mix(a.r, 0.5, smoothstep(12.0, 60.0, dist));
  // asphalt: warm grey, darker binder patches, lane-long tone changes
  float tone = 0.80 + 0.30 * (b.g - 0.5) + 0.34 * (b2.g - 0.5);
  float alb = 0.105 * tone * (0.62 + 0.76 * grain);
  // polished wheel tracks and the oil line between them
  float lx = ax - 1.75;
  float tracks = exp(-pow((abs(lx) - 0.76) / 0.30, 2.0));
  alb *= 1.0 - 0.20 * tracks * (0.6 + 0.8 * b.r);
  alb *= 1.0 - 0.10 * exp(-lx * lx * 9.0) * (0.4 + b.g);
  // repaired trenches: a darker rectangle with a tar seam, one lane wide, every so often
  float cell = floor(s / 40.0); float r = h1(cell + floor(x * 0.2857 + 10.0) * 17.0);
  float p0 = cell * 40.0 + 6.0 + r * 14.0, len = 3.0 + 11.0 * h1(cell * 3.1 + 2.0);
  if (r > 0.60 && ax < 3.3) {
    float ds = min(s - p0, p0 + len - s), dx = min(ax - 0.22, 3.12 - ax);
    float in0 = smoothstep(-ws, ws, ds) * smoothstep(-w, w, dx);
    float seam = in0 * (1.0 - smoothstep(0.02, 0.05 + w, min(ds, dx)));
    alb = mix(alb, 0.070 * (0.7 + 0.6 * grain), in0 * 0.75);
    alb = mix(alb, 0.040, seam * 0.55);
  }
  alb = mix(alb, 0.022, clamp(b.b * 1.2, 0.0, 1.0) * 0.55 * step(ax, 3.6) * smoothstep(80.0, 20.0, dist));
  // tar-sealed cracks wander across the lanes
  float ck = abs(texture(uRoadTex, vec2(x * 0.045 + 0.2, s * 0.021)).g - 0.5 + (b.r - 0.5) * 0.25);
  alb = mix(alb, 0.030, smoothstep(0.012 + w * 0.12, 0.004, ck) * smoothstep(0.55, 0.66, b2.r) * 0.26 * step(ax, 3.3) * smoothstep(70.0, 15.0, dist));
  // construction joint along the centre
  alb *= 1.0 - 0.35 * band(x, 0.11, 0.012, w) * smoothstep(50.0, 10.0, dist);
  // shoulder: older, paler, gritty towards the rail
  float sh0 = smoothstep(3.62 - w, 3.62 + w, ax);
  alb = mix(alb, 0.125 * (0.60 + 0.80 * grain) * (0.85 + 0.35 * b.g), sh0);
  vec3 col = vec3(alb) * vec3(1.02, 1.0, 0.975);
  float grit = smoothstep(4.7, 5.8, ax + (b.r - 0.5) * 1.2 + (a.g - 0.5) * 0.5);
  col = mix(col, vec3(0.150, 0.132, 0.105) * (0.50 + 1.0 * grain), grit * 0.85);
  // rumble strip
  float rb = band(ax, 3.74, 0.12, w);
  float gv = fract(s / 0.32);
  float gw = fwidth(s / 0.32);
  col *= 1.0 - rb * mix(0.34 * smoothstep(0.0, 0.18 + gw, gv) * smoothstep(0.62 + gw, 0.44, gv), 0.12, smoothstep(0.25, 0.8, gw));
  // paint: edge lines and centre dashes, worn by tyres
  float wear = smoothstep(0.20, 0.62, a.r * 0.40 + b.g * 0.52 + 0.16);
  float edge = band(ax, 3.40, 0.065, w);
  float ph = mod(s, 10.0);
  float dash = band(x, 0.0, 0.062, w) * smoothstep(-ws, ws, 2.0 - abs(ph - 2.0));
  float mk = max(edge, dash) * mix(1.0, mix(0.45, 1.0, wear), smoothstep(90.0, 20.0, dist));
  col = mix(col, vec3(0.70, 0.69, 0.65), mk * 0.93);
  vec3 n = normalize(vN);
  vec3 v = normalize(vP);
  // ---- water film and puddles
  float pud = 0.0;
  if (WET > 0.01) {
    float hollow = b.a * 0.55 + b2.a * 0.45 + 0.13 * tracks + 0.16 * smoothstep(4.2, 5.4, ax) - 0.10 * smoothstep(0.7, 0.0, ax);
    pud = smoothstep(0.60, 0.72, hollow) * WET;
    col *= mix(1.0, 0.50, WET);
    col *= 1.0 - 0.35 * pud;
    n = normalize(n + vec3(a.r - 0.5, 0.0, a.g - 0.5) * 0.10 * (1.0 - pud) * smoothstep(60.0, 8.0, dist));
  }
  float nl = max(dot(n, SUN), 0.0);
  float sh = shadow(vP, n);
  vec3 L = SUNCOL * nl * sh + ambient(n) + locals(vP, n) * (1.0 + 2.2 * mk);
  vec3 c = col * L;
  // low sun skims the surface
  vec3 hv = normalize(SUN - v);
  float gl = pow(max(dot(n, hv), 0.0), 60.0) * pow(1.0 - max(-dot(v, n), 0.0), 3.0);
  c += SUNCOL * sh * gl * 0.55 * (0.6 + 0.8 * grain) * (1.0 - WET);
  if (WET > 0.01) {
    float fr = 0.03 + 0.97 * pow(1.0 - max(-dot(v, n), 0.0), 5.0);
    vec2 uv = gl_FragCoord.xy * SCREEN.xy;
    float rough = mix(0.55, 0.05, pud);
    vec3 m = mirrorSky(reflect(v, n), rough * 0.4);
    if (uMode.w > 0.5) {
      vec2 j = (vec2(a.r, a.g) - 0.5) * vec2(0.012, 0.05) * (0.3 + rough);
      vec3 q = textureLod(uRefl, uv + j, 0.6 + rough * 4.5).rgb;
      m = q * q * 1.15 / EXPOSURE;
    }
    c = mix(c, m, fr * WET * mix(0.55, 0.92, pud));
  }
  o = finish(fogged(c, vP));
}
"""

    // ------------------------------------------------------------------ land

    const val LAND_FS = HEAD + LIB + LIGHT + """
in vec3 vP; in vec3 vN; in vec2 vUv; in vec4 vC; in vec4 vS; in vec3 vL;
uniform sampler2D uGround; uniform sampler2D uMount; uniform sampler2D uNoise;
uniform vec4 uMode; uniform vec4 uTint;   // uTint.xy = shift of the mountain map
out vec4 o;
void main() {
  if (dot(vP, CLIP.xyz) < CLIP.w) discard;
  vec3 wp = vP + CAM; wp.y += vUv.x;          // colours belong to the true height
  float dist = length(vP);
  vec3 n = normalize(vN);
  vec4 t1 = texture(uGround, wp.xz * 0.3125);
  vec4 t2 = texture(uGround, wp.xz * 0.0703125);
  vec4 t3 = texture(uGround, wp.xz * 0.00390625);
  float near = smoothstep(70.0, 12.0, dist);
  float blade = mix(t2.r, t1.r, 0.35 + 0.45 * near);
  float macro = t3.a, macro2 = texture(uGround, wp.zx * 0.015625 + 0.37).a;
  // ---- grass, mown to meadow to hay
  vec3 gA = vec3(0.060, 0.115, 0.024), gB = vec3(0.112, 0.160, 0.034), gD = vec3(0.250, 0.215, 0.080);
  vec3 g = mix(gA, gB, clamp(macro * 0.9 + 0.5 * (macro2 - 0.35), 0.0, 1.0));
  g = mix(g, gD, clamp(vC.g * 0.95 + (macro2 - 0.5) * 0.45, 0.0, 1.0));
  // mown strips where the hay is ripe, thin worn patches elsewhere
  float mow = sin((wp.x * 0.86 + wp.z * 0.5) * 1.05 + (t3.g - 0.5) * 3.0);
  g *= 1.0 + 0.13 * smoothstep(-0.25, 0.25, mow) * smoothstep(0.25, 0.6, vC.g) * smoothstep(420.0, 120.0, dist);
  g = mix(g, vec3(0.135, 0.110, 0.062), smoothstep(0.60, 0.74, texture(uGround, wp.xz * 0.034 + 0.7).a) * 0.45);
  g *= 0.45 + 1.05 * mix(blade, texture(uGround, wp.zx * 0.0234375 + 0.2).r, 0.35);
  // ---- forest: litter close by, a dark canopy of its own far away
  vec3 litter = mix(vec3(0.052, 0.046, 0.024), vec3(0.050, 0.080, 0.022), clamp(macro2 * 1.5 - 0.3, 0.0, 1.0)) * (0.45 + 1.0 * t2.g);
  vec3 canopy = mix(vec3(0.020, 0.040, 0.017), vec3(0.040, 0.066, 0.022), macro2) * (0.45 + 1.1 * t2.r);
  float far = smoothstep(70.0, 260.0, dist);
  vec3 c = mix(g, mix(litter, canopy, far), smoothstep(0.15, 0.85, vC.r + (macro2 - 0.5) * 0.5) * mix(0.75, 0.96, far));
  // ---- gravel edge, sand by the water
  float gr = smoothstep(0.35, 0.65, vC.b + (t1.g - 0.5) * 0.7);
  c = mix(c, vec3(0.155, 0.140, 0.112) * (0.35 + 1.1 * mix(t2.g, t1.g, near)), gr);
  float sand = smoothstep(0.3, 0.7, vS.y + (t2.g - 0.5) * 0.6);
  c = mix(c, vec3(0.200, 0.175, 0.130) * (0.55 + 0.8 * t1.g), sand);
  // ---- rock: strata projected on the slope
  float k = clamp(vC.a * 1.5 + (t2.b - 0.62) * 1.0, 0.0, 1.0) * step(0.02, vC.a);
  float s1 = texture(uGround, vec2(wp.x + wp.z, wp.y * 1.9) * 0.0078125).b;
  float s2 = texture(uGround, vec2(wp.x - wp.z, wp.y * 1.7) * 0.03125).b;
  float strat = s1 * 0.6 + s2 * 0.4;
  vec3 rk = mix(vec3(0.085, 0.082, 0.083), vec3(0.235, 0.222, 0.205), strat);
  c = mix(c, rk, smoothstep(0.25, 0.75, k));
  // relief from the detail textures
  vec3 bump = vec3(s1 - texture(uGround, vec2(wp.x + wp.z + 2.5, wp.y * 1.9) * 0.0078125).b, 0.0, s2 - texture(uGround, vec2(wp.x - wp.z + 0.8, wp.y * 1.7) * 0.03125).b);
  n = normalize(n + bump * (1.6 * smoothstep(0.2, 0.7, k)));
  float bare = k, snowy = 0.0, cav = 1.0;
  // ---- the eroded range: per-pixel normals, forest below, scree and rock above, snow where it can lie
  float mt = vS.w;
  if (mt > 0.004) {
    vec4 q = texture(uMount, (wp.xz + uTint.xy) * (1.0 / 8192.0));
    vec2 sl = q.xy * 2.0 - 1.0;
    float ny = sqrt(max(1.0 - dot(sl, sl), 0.02));
    float kk = ${Terrain.HEIGHT} * mt;
    vec3 mn = normalize(vec3(sl.x * kk, ny, sl.y * kk));
    n = normalize(mix(n, mn, smoothstep(0.0, 0.35, mt)));
    float steep = 1.0 - mn.y;
    float n1 = texture(uGround, wp.xz * 0.001953125 + 0.21).a - 0.5;
    float rib = (q.z - 0.5);
    float line = wp.y + n1 * 110.0 + rib * 90.0;
    // forest climbs higher in the sheltered gullies
    float wood = smoothstep(300.0, 190.0, wp.y + n1 * 130.0 + rib * 80.0) * smoothstep(0.36, 0.22, steep + (macro2 - 0.5) * 0.10);
    float stones = texture(uGround, wp.xz * 0.0078125).b * 0.5 + strat * 0.5;
    vec3 heath = mix(vec3(0.085, 0.092, 0.042), vec3(0.135, 0.118, 0.066), macro);
    vec3 cliff = mix(vec3(0.080, 0.080, 0.086), vec3(0.205, 0.196, 0.188), stones);
    vec3 mc = mix(heath, cliff, smoothstep(0.13, 0.27, steep + (stones - 0.5) * 0.12 + smoothstep(300.0, 480.0, wp.y) * 0.10));
    // crowns: two octaves of speckle that survive at kilometres, lit from the sun side
    float cr = texture(uNoise, wp.xz * 0.0068359375, -1.0).g, cr2 = texture(uNoise, wp.zx * 0.0166015625, -1.0).g;
    float cs = texture(uNoise, (wp.xz + SUN.xz * 5.0) * 0.0068359375, -1.0).g;
    float crown = clamp(0.5 + (cr - 0.5) * 0.9 + (cr2 - 0.5) * 0.9, 0.0, 1.0);
    mc = mix(mc, mix(vec3(0.014, 0.027, 0.014), vec3(0.052, 0.080, 0.026), crown * crown) * (0.8 + 0.5 * macro2) * (1.0 + (cr - cs) * 2.2), wood);
    snowy = smoothstep(395.0, 450.0, line - steep * 210.0);
    mc = mix(mc, vec3(0.78, 0.82, 0.89), snowy);
    c = mix(c, mc, smoothstep(0.02, 0.30, mt));
    bare = max(bare, mt); cav = mix(1.0, 0.55 + 0.9 * q.z, 0.7 * smoothstep(0.0, 0.4, mt));
  }
  // tarmac line of the distant road
  c = mix(c, vec3(0.105), smoothstep(0.5, 0.9, vS.z));
  // wet, darker rim and a lazy foam line at the water's edge
  float hw = wp.y - (${Terrain.LAKE_Y});
  float lap = 0.05 * sin(TIME * 0.9 + (wp.x + wp.z) * 0.35) + 0.10 * (t2.a - 0.5);
  c *= mix(0.50, 1.0, smoothstep(0.02, 0.45, hw + lap));
  float foam = smoothstep(0.11, 0.05, abs(hw - 0.05 - lap)) * smoothstep(0.42, 0.62, t1.g) * smoothstep(220.0, 60.0, dist);
  c = mix(c, vec3(0.62, 0.66, 0.68), foam * 0.75);
  c *= mix(1.0, 0.62, WET);
  float nl = max(dot(n, SUN), 0.0);
  float sh = uMode.z < 0.5 ? shadow(vP, n) : 1.0;
  // tree cover shades itself
  float cov = mix(1.0, 0.72, vC.r * (1.0 - far)) * min(cav, 1.15);
  vec3 col = c * (SUNCOL * nl * sh + ambient(n) * cov + locals(vP, n));
  // grass glows a little when looking into the sun
  float back = pow(max(dot(normalize(vP), SUN), 0.0), 4.0) * (1.0 - bare) * (1.0 - snowy) * (1.0 - gr);
  col += c * SUNCOL * sh * back * 0.5;
  col = fogged(col, vP);
  o = finish(col);
}
"""

    // ------------------------------------------------------------------ plants (instanced)

    /** Bark or blossom colour by kind. Comparisons, not an array: a per-pixel array index crashed SwiftShader. */
    private const val ACCENT = """
vec3 accent(int i) {
  if (i == 0) return vec3(0.30, 0.225, 0.17);   // spruce bark
  if (i == 1) return vec3(0.32, 0.25, 0.20);    // fir
  if (i == 2) return vec3(0.74, 0.72, 0.68);    // birch
  if (i == 3) return vec3(0.34, 0.27, 0.22);    // maple
  if (i == 4) return vec3(0.50, 0.30, 0.78);    // lupin
  if (i == 5) return vec3(0.93, 0.92, 0.88);    // daisy
  if (i == 6) return vec3(0.95, 0.76, 0.18);    // buttercup
  return vec3(0.80, 0.70, 0.42);                // seed heads
}
"""

    const val PLANT_VS = HEAD + SINK + ACCENT + """
in vec3 aPos; in vec3 aNormal; in vec2 aUv; in vec4 aColor; in vec4 aSurf;
in vec4 iA; in vec4 iB; in vec4 iC;
uniform mat4 uVP; uniform vec4 uOrigin;  // w = 1: camera-facing card
uniform vec4 uGrass;                     // x = reach in metres (0 = tree), y = sway
out vec3 vP; out vec3 vN; out vec2 vUv; out vec4 vC; out vec3 vT; out float vFade; flat out int vAcc; out float vRnd; flat out vec3 vAccent;
void main() {
  vec3 b = iA.xyz + uOrigin.xyz; b.y -= sink(b);
  float sc = iA.w;
  vFade = iB.w;
  if (uGrass.x > 0.0) {
    float d = length(b.xz);
    float r = fract(iC.x * 91.7 + iC.y * 47.3);
    sc *= smoothstep(uGrass.x, uGrass.x * 0.62, d + r * uGrass.x * 0.25);
  }
  vec3 p = aPos * vec3(sc, sc * iC.z, sc);
  vec3 n;
  if (uOrigin.w > 0.5) {
    vec2 f = normalize(b.xz + 1e-4); vec2 r = vec2(-f.y, f.x);
    p.xz = r * p.x;
    // round the flat card: normals sweep around the crown and up towards the top
    n = normalize(vec3(r.x, 0.0, r.y) * aNormal.x * 1.05 - vec3(f.x, 0.0, f.y) * 0.75 + vec3(0.0, 0.30 + 0.55 * (1.0 - aUv.y * 0.0) * aPos.y / 12.0, 0.0));
  } else {
    p.xz = vec2(p.x * iC.y + p.z * iC.x, -p.x * iC.x + p.z * iC.y);
    n = vec3(aNormal.x * iC.y + aNormal.z * iC.x, aNormal.y, -aNormal.x * iC.x + aNormal.z * iC.y);
  }
  vec2 wp = b.xz + CAM.xz;
  float gust = 0.55 + 0.45 * sin(TIME * 0.7 + wp.x * 0.045 + wp.y * 0.03);
  float sw = aColor.g * uGrass.y * gust;
  p.x += sw * (sin(TIME * 2.1 + wp.x * 0.35 + wp.y * 0.21) * 0.7 + 0.5);
  p.z += sw * cos(TIME * 1.7 + wp.y * 0.31) * 0.6;
  vP = b + p; vN = n; vUv = aUv; vC = aColor; vT = iB.rgb; vAcc = int(iC.w + 0.5); vAccent = accent(vAcc);
  float m = dot(iC.xy, iC.xy);
  if (uOrigin.w > 0.5 && m < 0.9) {            // distant tree: take the light of the slope it stands on
    vec3 g = vec3(iC.x, sqrt(0.81 - m), iC.y) / 0.9;
    vN = normalize(n + (g - vec3(0.0, 1.0, 0.0)) * 1.3);
    vT *= mix(0.62, 1.0, smoothstep(0.05, 0.50, dot(g, SUN)));
  }
  vRnd = fract(iC.x * 13.7 + iC.y * 7.1 + iA.w * 3.3);
  gl_Position = uVP * vec4(vP, 1.0);
}
"""

    private const val PLANT_TEX = """
uniform sampler2D uTex;
uniform vec4 uCut;   // x = alpha reference, y = alpha to coverage on, z = simple
vec4 leafTexel(vec2 uv, vec4 col) {
  if (col.b > 0.5) return vec4(0.42 + 0.25 * fract(uv.x * 7.0 + floor(uv.y * 9.0) * 0.37), 0.5, 1.0, 1.0);
  return texture(uTex, uv);
}
"""

    const val PLANT_FS = HEAD + LIB + LIGHT + PLANT_TEX + """
in vec3 vP; in vec3 vN; in vec2 vUv; in vec4 vC; in vec3 vT; in float vFade; flat in int vAcc; in float vRnd; flat in vec3 vAccent;
out vec4 o;
void main() {
  if (vFade < 1.0) { float k = ign(gl_FragCoord.xy); if (vFade >= 0.0 ? k > vFade * 2.0 : k < -vFade * 2.0 - 1.0) discard; }   // the new level is complete before the old one leaves
  if (dot(vP, CLIP.xyz) < CLIP.w) discard;
  vec4 t = leafTexel(vUv, vC);
  float a = t.a;
  vec3 v = normalize(vP);
  // leaf cards seen edge-on turn into smeared shards: let them go
  if (vAcc >= 2 && vC.b < 0.5 && uCut.w < 0.5) a *= smoothstep(0.10, 0.34, abs(dot(normalize(cross(dFdx(vP), dFdy(vP))), v)));
  if (uCut.y > 0.5) { a = clamp((a - uCut.x) / max(fwidth(a), 0.02) + 0.5, 0.0, 1.0); if (a < 0.02) discard; }
  else if (a < uCut.x) discard;
  vec3 n = normalize(vN);
  vec3 base = lin(vT);
  vec3 tip = base * vec3(1.34, 1.30, 1.05) + vec3(0.006, 0.008, 0.0);
  vec3 alb = mix(base * 0.72, tip, t.g) * (0.25 + 1.45 * t.r);
  alb = mix(alb, lin(vAccent) * (0.35 + 0.9 * t.r), t.b);
  float ao = vC.r;
  float d = dot(n, SUN);
  float sh = uCut.z < 0.5 ? mix(0.22, 1.0, shadow(vP + SUN * 0.35, n)) : 1.0;   // leaves scatter light into their own shade
  float wrap = max((d + 0.30) / 1.30, 0.0);
  float through = pow(max(dot(v, SUN), 0.0), 3.0) * 0.9 + 0.12;
  vec3 L = SUNCOL * sh * (wrap * wrap * mix(0.5, 1.0, ao) + through * ao * (1.0 - t.b) * vec3(1.0, 1.0, 0.62) * 0.46)
         + ambient(n) * (0.35 + 0.65 * ao) * ao + locals(vP, -v) * 0.8;
  vec3 c = alb * L * mix(1.0, 0.75, WET);
  o = finish(fogged(c, vP));
  if (uCut.y > 0.5) o.a = a;
}
"""

    /** Bakes a tree into the impostor atlas, keeping the same channel meaning as the foliage atlas. */
    const val BAKE_FS = HEAD + PLANT_TEX + """
in vec3 vP; in vec3 vN; in vec2 vUv; in vec4 vC; in vec3 vT; in float vFade; flat in int vAcc; in float vRnd; flat in vec3 vAccent;
out vec4 o;
void main() {
  vec4 t = leafTexel(vUv, vC);
  if (t.a < 0.45) discard;
  vec3 n = normalize(vN);
  float form = 0.80 + 0.20 * n.y + 0.14 * n.z;     // keeps the tiers readable once flattened
  o = vec4(t.r * (0.30 + 0.70 * vC.r) * form, t.g, t.b, 1.0);
}
"""

    const val SHADOW_FS = """#version 300 es
precision mediump float;
void main() {}
"""

    const val PLANT_SHADOW_FS = HEAD + PLANT_TEX + """
in vec3 vP; in vec3 vN; in vec2 vUv; in vec4 vC; in vec3 vT; in float vFade; flat in int vAcc; in float vRnd; flat in vec3 vAccent;
void main() { if (leafTexel(vUv, vC).a < 0.42) discard; }
"""

    // ------------------------------------------------------------------ water

    const val WATER_VS = HEAD + """
in vec3 aPos;
uniform mat4 uVP;
out vec3 vP;
void main() { vP = aPos; gl_Position = uVP * vec4(aPos, 1.0); }
"""

    const val WATER_FS = HEAD + LIB + LIGHT + MIRROR + """
in vec3 vP;
uniform sampler2D uWater; uniform sampler2D uRefl;
uniform vec4 uMode;
out vec4 o;
void main() {
  vec2 w = vP.xz + CAM.xz;
  float d = length(vP);
  vec2 a = texture(uWater, w * 0.125 + vec2(0.018, 0.026) * TIME).xy - 0.5;
  vec2 b = texture(uWater, w.yx * 0.03515625 + vec2(-0.008, 0.011) * TIME).xy - 0.5;
  vec2 c = texture(uWater, w * 0.0078125 + vec2(0.0021, -0.0017) * TIME).xy - 0.5;
  float near = 1.0 / (1.0 + d * 0.022), mid = 1.0 / (1.0 + d * 0.0045);
  // cat's-paws: patches of ruffled and glassy water
  float ruffle = smoothstep(0.30, 0.75, texture(uWater, w * 0.00390625 + TIME * 0.0009).a);
  vec2 s = (a * 0.9 * near + b * 1.0 * mid + c * 0.7) * mix(0.35, 1.0, ruffle) * (1.0 + 0.8 * WET);
  vec3 v = normalize(vP);
  vec3 n = normalize(vec3(s.x * 0.34, 1.0, s.y * 0.34));
  float nv = max(-dot(v, n), 0.02);
  float fr = 0.02 + 0.98 * pow(1.0 - nv, 5.0);
  fr = mix(fr, 0.55, smoothstep(300.0, 1500.0, d) * 0.6 * ruffle) * mix(0.80, 1.0, smoothstep(30.0, 260.0, d));
  vec3 r = reflect(v, n); r.y = abs(r.y);
  vec3 m = mirrorSky(r, 0.02);
  if (uMode.w > 0.5) {
    vec2 uv = gl_FragCoord.xy * SCREEN.xy + vec2(s.x * 0.05, -abs(s.y) * 0.16 - s.y * 0.05) * mix(1.0, 0.35, smoothstep(40.0, 500.0, d));
    vec3 q = textureLod(uRefl, clamp(uv, 0.002, 0.998), ruffle * 1.6).rgb;
    m = q * q * mix(vec3(0.74, 0.84, 0.90), vec3(0.92, 0.97, 1.0), smoothstep(60.0, 900.0, d)) / EXPOSURE;
  }
  float sh = shadow(vP, vec3(0.0, 1.0, 0.0));
  // body colour: peat-dark near, blue-green further out, lit by sky and sun
  vec3 body = mix(vec3(0.010, 0.030, 0.030), vec3(0.012, 0.050, 0.062), smoothstep(20.0, 200.0, d)) * (SKYAMB * 1.1 + SUNCOL * max(SUN.y, 0.0) * 0.55 * sh);
  vec3 col = mix(body, m, clamp(fr, 0.0, 1.0));
  // sun glitter: wide lobe broken up by the waves
  vec3 h = normalize(SUN - v);
  vec3 gn = normalize(vec3(s.x * 0.62, 1.0, s.y * 0.62));
  float g = pow(max(dot(gn, h), 0.0), 420.0) * 2.6 + pow(max(dot(gn, h), 0.0), 60.0) * 0.10;
  col += SUNCOL * g * sh * (0.3 + 0.7 * ruffle);
  col += locals(vP, vec3(0.0, 1.0, 0.0)) * 0.01;
  o = finish(fogged(col, vP));
}
"""

    // ------------------------------------------------------------------ sky

    const val FULL_VS = """#version 300 es
precision highp float;
in vec3 aPos;
out vec2 vQ;
void main() { vQ = aPos.xy; gl_Position = vec4(aPos.xy, 0.99999, 1.0); }
"""

    const val SKY_FS = HEAD + LIB + """
in vec2 vQ;
uniform sampler2D uNoise;
uniform vec4 uRay[3];     // right * tan x, up * tan y, forward
uniform vec4 uMode;       // x = -1 mirrored
out vec4 o;
float cloudAt(vec2 p) {
  vec4 a = texture(uNoise, p * 0.05 + vec2(0.0011, 0.0004) * TIME);
  vec4 b = texture(uNoise, p * 0.21 + vec2(0.0030, 0.0011) * TIME + 0.31);
  vec4 c = texture(uNoise, p * 0.83 + vec2(0.0052, 0.0020) * TIME);
  return a.b * 0.66 + b.b * 0.25 + c.g * 0.10;
}
float ridge(float az, float seed) {
  float a = texture(uNoise, vec2(az * 0.30 + seed, seed)).r, b = texture(uNoise, vec2(az * 1.30 + seed * 3.0, 0.3 + seed)).g, c = texture(uNoise, vec2(az * 4.9 - seed, 0.7)).g;
  return a * 0.62 + (1.0 - abs(b * 2.0 - 1.0)) * 0.27 + c * 0.11;
}
void main() {
  vec3 d = normalize(uRay[0].xyz * vQ.x + uRay[1].xyz * vQ.y + uRay[2].xyz);
  if (uMode.x < 0.0) d.y = -d.y;
  float y = d.y;
  vec3 hz = horizon(d);
  float t = pow(clamp(y, 0.0, 1.0), 0.52);
  vec3 c = mix(hz, ZEN, smoothstep(0.0, 0.95, t));
  float s = max(dot(d, ORB), 0.0);
  // forward scattering around the sun or moon
  c += DISC * (pow(s, 5.0) * 0.045 + pow(s, 48.0) * 0.10 + pow(s, 420.0) * 0.30) * (1.0 - 0.9 * WET);
  float up = smoothstep(-0.02, 0.06, y);
  if (NIGHT > 0.02 && y > 0.0) {
    // stars on a cube-ish grid, sizes and twinkle hashed per cell; a faint milky band
    vec3 q = d * 150.0; vec3 g = floor(q); vec3 f = fract(q) - 0.5;
    float h = fract(sin(dot(g, vec3(12.99, 78.23, 37.72))) * 43758.55);
    float st = smoothstep(0.982, 1.0, h) * smoothstep(0.32, 0.04, length(f)) * (0.6 + 0.4 * sin(TIME * (1.0 + h * 3.0) + h * 400.0));
    float band = exp(-pow(dot(d, normalize(vec3(0.5, 0.45, 0.74))) * 3.2, 2.0)) * texture(uNoise, d.xz * 0.6 + d.y * 0.3).b;
    c += (vec3(0.80, 0.88, 1.0) * st * 1.6 + vec3(0.030, 0.036, 0.060) * band) * NIGHT * smoothstep(0.02, 0.25, y);
  }
  // disc
  float disc = smoothstep(mix(0.99980, 0.99968, MOON), mix(0.99986, 0.99974, MOON), s);
  if (MOON > 0.5) {
    vec3 rr = normalize(cross(ORB, vec3(0.0, 1.0, 0.0))); vec3 uu = cross(rr, ORB);
    vec2 m = vec2(dot(d, rr), dot(d, uu)) / 0.0245;
    float mar = texture(uNoise, m * 0.22 + 0.4).r;
    disc *= 0.55 + 0.45 * smoothstep(0.35, 0.60, mar);
    c = mix(c, max(c, DISC * 3.2), disc);                              // never darker than the sky it rises in
  } else c = mix(c, DISC * 7.0, disc * (1.0 - 0.97 * WET));
  if (y > 0.004) {
    // cumulus deck on a flat layer: density, then a second look towards the sun for self-shadowing
    vec2 p = d.xz / (y + 0.10) * 1.35;
    float den = cloudAt(p);
    float lo = mix(0.70, 0.16, CLOUD), hi = lo + mix(0.20, 0.42, CLOUD);
    float cov = smoothstep(lo, hi, den);
    if (cov > 0.001) {
      float toSun = cloudAt(p + normalize(SUN.xz + 1e-4) * 0.16);
      float thick = smoothstep(lo, hi + 0.12, den);
      float lit = clamp(0.62 + (den - toSun) * 3.4, 0.0, 1.0) * (1.0 - 0.50 * thick * thick);
      vec3 cl = mix(CLOUDDARK, CLOUDLIT, lit);
      cl += DISC * pow(s, 9.0) * (1.0 - thick) * 0.55 * (1.0 - WET);       // silver lining
      float haze = smoothstep(0.0, 0.20, y);
      c = mix(c, mix(hz, cl, 0.25 + 0.75 * haze), cov * smoothstep(0.01, 0.13, y) * 0.94);
    }
  }
  // distant ranges, always beyond the real ones
  if (y < 0.16) {
    float az = atan(d.x, -d.z);
    float px = 1.6 * SCREEN.w;
    float h1 = 0.018 + 0.108 * ridge(az, 0.21) * (0.55 + 0.45 * sin(az * 2.0 + 1.0)), h2 = 0.008 + 0.070 * ridge(az * 1.3, 0.57);
    float m1 = smoothstep(px, -px, y - h1), m2 = smoothstep(px, -px, y - h2);
    float snow = smoothstep(0.050, 0.085, y + 0.035 * (texture(uNoise, vec2(az * 6.0, y * 14.0)).g - 0.5));
    float face = texture(uNoise, vec2(az * 3.1 + y * 5.0, y * 4.0 + 0.2)).g - 0.5;
    float k = 1.0 - NIGHT;
    vec3 r1 = mix(mix(hz, ZEN, 0.34), (SUNCOL * 0.16 + SKYAMB * 0.55), snow * 0.55 * (0.7 + 0.9 * face)) * (1.0 + face * 0.25);
    c = mix(c, mix(hz, r1, 0.62 * smoothstep(-0.02, 0.07, y)), m1);
    c = mix(c, mix(hz, mix(hz, ZEN * 0.75 + SKYAMB * 0.06, 0.55) * (1.0 + face * 0.12), 0.80 * smoothstep(-0.02, 0.05, y)), m2);
  }
  o = finish(c);
}
"""

    // ------------------------------------------------------------------ sprites

    const val SPRITE_VS = HEAD + """
in vec3 aPos; in vec2 aUv; in vec4 aColor;
uniform mat4 uVP;
uniform vec4 uMode;
out vec2 vUv; out vec4 vC;
void main() {
  vUv = aUv;
  float d = length(aPos);
  float f = uMode.x > 0.5 ? exp(-d * DENS * 1.2) : 1.0;
  vC = vec4(aColor.rgb, aColor.a) * f;
  gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    /** aColor is premultiplied; alpha 0 makes a sprite purely additive. */
    const val SPRITE_FS = """#version 300 es
precision mediump float;
in vec2 vUv; in vec4 vC;
uniform sampler2D uTex;
out vec4 o;
void main() { o = vC * texture(uTex, vUv).a; }
"""

    // ------------------------------------------------------------------ post

    const val BRIGHT_FS = """#version 300 es
precision highp float;
in vec2 vQ; uniform sampler2D uTex; uniform vec4 uA;   // texel size, uv scale
out vec4 o;
vec3 g(vec2 u) { vec4 c = texture(uTex, u); float l = max(c.r, max(c.g, c.b)); return c.rgb * (c.a * 0.9 + smoothstep(0.90, 1.0, l) * 0.10); }
void main() {
  vec2 u = (vQ * 0.5 + 0.5) * uA.zw;
  o = vec4((g(u + uA.xy * vec2(-1.0, -1.0)) + g(u + uA.xy * vec2(1.0, -1.0)) + g(u + uA.xy * vec2(-1.0, 1.0)) + g(u + uA.xy * vec2(1.0, 1.0))) * 0.25, 1.0);
}
"""

    const val DOWN_FS = """#version 300 es
precision highp float;
in vec2 vQ; uniform sampler2D uTex; uniform vec4 uA;
out vec4 o;
void main() {
  vec2 u = vQ * 0.5 + 0.5;
  vec3 c = texture(uTex, u).rgb * 4.0;
  c += texture(uTex, u + uA.xy).rgb + texture(uTex, u - uA.xy).rgb + texture(uTex, u + vec2(uA.x, -uA.y)).rgb + texture(uTex, u + vec2(-uA.x, uA.y)).rgb;
  o = vec4(c * 0.125, 1.0);
}
"""

    const val UP_FS = """#version 300 es
precision highp float;
in vec2 vQ; uniform sampler2D uTex; uniform vec4 uA;   // z = gain
out vec4 o;
void main() {
  vec2 u = vQ * 0.5 + 0.5;
  vec3 c = (texture(uTex, u + vec2(uA.x, 0.0)).rgb + texture(uTex, u - vec2(uA.x, 0.0)).rgb + texture(uTex, u + vec2(0.0, uA.y)).rgb + texture(uTex, u - vec2(0.0, uA.y)).rgb) * 2.0;
  c += texture(uTex, u + uA.xy).rgb + texture(uTex, u - uA.xy).rgb + texture(uTex, u + vec2(uA.x, -uA.y)).rgb + texture(uTex, u + vec2(-uA.x, uA.y)).rgb;
  o = vec4(c / 12.0 * uA.z, 1.0);
}
"""

    const val FINAL_FS = """#version 300 es
precision highp float;
in vec2 vQ;
uniform sampler2D uTex; uniform sampler2D uBloom;
uniform vec4 uA;      // uv scale xy, speed blur, aspect
uniform vec4 uB;      // lift rgb, saturation
uniform vec4 uC;      // gain rgb, contrast
uniform vec4 uD;      // sun screen xy, shafts, flash
uniform vec4 uE;      // vignette, desaturate (crash), frame seed, bloom
out vec4 o;
float ign(vec2 p) { return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))); }
void main() {
  vec2 u = vQ * 0.5 + 0.5;
  vec2 lim = uA.xy * vec2(0.9995);
  vec3 c;
  // radial speed blur: only the edges, so the car and the road ahead stay sharp
  vec2 e = (u - vec2(0.5, 0.56)) * vec2(1.0, 0.9);
  float r = length(e * vec2(1.0, 1.0 / uA.w * 1.4));
  float bl = uA.z * smoothstep(0.22, 0.62, r);
  if (bl > 0.0005) {
    float j = ign(gl_FragCoord.xy) * 0.2;
    c = vec3(0.0);
    for (int i = 0; i < 5; i++) c += texture(uTex, min((u - e * bl * (float(i) * 0.2 + j)) * uA.xy, lim)).rgb;
    c *= 0.2;
  } else c = texture(uTex, min(u * uA.xy, lim)).rgb;
  vec3 b = texture(uBloom, u).rgb;
  c += b * uE.w * (1.0 - c * 0.6);
  // sun shafts: march the bloom buffer towards the sun
  if (uD.z > 0.01) {
    vec2 st = (uD.xy - u) * 0.105; vec2 q = u + st * ign(gl_FragCoord.xy); float g = 0.0, k = 1.0;
    for (int i = 0; i < 8; i++) { g += dot(texture(uBloom, clamp(q, 0.0, 1.0)).rgb, vec3(0.34)) * k; k *= 0.86; q += st; }
    c += vec3(1.0, 0.76, 0.48) * g * 0.085 * uD.z * (1.0 - c * 0.7);
  }
  // grade
  c = c * uC.rgb + uB.rgb * (1.0 - c);
  float l = dot(c, vec3(0.299, 0.587, 0.114));
  c = mix(vec3(l), c, uB.w * (1.0 - uE.y));
  c = mix(c, c * c * (3.0 - 2.0 * c), uC.w);
  vec2 q = vQ * vec2(0.86, 0.92);
  c *= 1.0 - uE.x * pow(dot(q, q), 1.5) * 0.15;
  c = mix(c, vec3(1.0, 0.96, 0.88), uD.w);
  c += (ign(gl_FragCoord.xy + uE.z) - 0.5) / 255.0;
  o = vec4(c, 1.0);
}
"""
}
