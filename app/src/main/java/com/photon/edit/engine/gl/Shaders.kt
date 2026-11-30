package com.photon.edit.engine.gl

object Shaders {
    const val VERT = """
attribute vec2 aPos;
attribute vec2 aTex;
uniform mat4 uMvp;
uniform mat4 uTexM;
varying vec2 v;
varying vec2 vq;
void main() {
  gl_Position = uMvp * vec4(aPos, 0.0, 1.0);
  v = (uTexM * vec4(aTex, 0.0, 1.0)).xy;
  vq = aTex;
}"""

    /** Слой: цветокоррекция, скругление, прозрачность. Выход — premultiplied alpha. */
    fun layer(oes: Boolean) = (if (oes) "#extension GL_OES_EGL_image_external : require\n" else "") + """
precision highp float;
varying vec2 v;
varying vec2 vq;
uniform ${if (oes) "samplerExternalOES" else "sampler2D"} uTex;
uniform float uOpacity;
uniform float uPremul;
uniform float uWipe;
uniform vec2 uSize;
uniform float uCorner;
uniform vec2 uTexel;
uniform float uTime;
uniform float uF[11];
uniform vec3 uFs;
uniform vec3 uFh;
uniform float uFilter;
uniform float uA[11];
uniform float uGrade;
uniform float uMask;
uniform vec4 uMaskP;
uniform vec3 uMaskQ;
uniform vec3 uKey;
uniform vec3 uKeyP;

float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float rnd(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }

vec3 grade(vec3 c, float p[11], vec3 sh, vec3 hi) {
  c *= pow(2.0, p[0] * 1.3);
  c.r *= 1.0 + p[3] * 0.22; c.b *= 1.0 - p[3] * 0.22; c.g *= 1.0 + p[3] * 0.03;
  c.g *= 1.0 - p[4] * 0.16; c.r *= 1.0 + p[4] * 0.07; c.b *= 1.0 + p[4] * 0.07;
  c = (c - 0.5) * (1.0 + p[1] * (p[1] > 0.0 ? 0.9 : 0.6)) + 0.5;
  float l = luma(clamp(c, 0.0, 1.0));
  float sMask = (1.0 - smoothstep(0.0, 0.55, l));
  float hMask = smoothstep(0.45, 1.0, l);
  c += p[6] * 0.28 * sMask * (0.25 + l);
  c += p[5] * 0.30 * hMask;
  c += sh * (1.0 - l) + hi * l;
  l = luma(c);
  c = mix(vec3(l), c, 1.0 + p[2]);
  c = mix(c, c * 0.78 + 0.13, p[7]);
  float d = distance(vq, vec2(0.5));
  c *= 1.0 - p[9] * smoothstep(0.25, 0.78, d) * 0.95;
  c += (rnd(floor(vq * uSize / 1.6) + fract(uTime * 7.31) * 61.0) - 0.5) * p[10] * 0.34 * (1.0 - 0.5 * l);
  return clamp(c, 0.0, 1.0);
}

float maskDist(vec2 q, vec2 half_) {
  if (uMask < 1.5) { vec2 k = q / max(half_, vec2(1.0)); return (length(k) - 1.0) * min(half_.x, half_.y); }
  if (uMask < 2.5) { vec2 d = abs(q) - half_; return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0); }
  if (uMask < 3.5) return q.y;
  if (uMask < 4.5) return abs(q.y) - half_.y;
  if (uMask < 5.5) {
    vec2 k = q / max(half_, vec2(1.0)) * 1.15; k.y = -k.y + 0.28; k.x = abs(k.x);
    float d = (k.y + k.x > 1.0) ? length(k - vec2(0.25, 0.75)) - 0.354 : sqrt(min(dot(k - vec2(0.0, 1.0), k - vec2(0.0, 1.0)), dot(k - 0.5 * max(k.x + k.y, 0.0), k - 0.5 * max(k.x + k.y, 0.0)))) * sign(k.x - k.y);
    return d * min(half_.x, half_.y);
  }
  vec2 k = q / max(half_, vec2(1.0));
  float an = atan(k.x, -k.y); float seg = 1.2566; float f = abs(mod(an + seg * 0.5, seg) - seg * 0.5) / (seg * 0.5);
  return (length(k) - mix(1.0, 0.46, f)) * min(half_.x, half_.y);
}

void main() {
  vec4 s = texture2D(uTex, v);
  if (uPremul > 0.5 && s.a > 0.0) s.rgb /= s.a;
  vec3 c = s.rgb;
  float keyA = 1.0;
  if (uKeyP.x > 0.5) {
    vec2 kc = vec2(dot(uKey, vec3(-0.1687, -0.3313, 0.5)), dot(uKey, vec3(0.5, -0.4187, -0.0813)));
    vec2 cc = vec2(dot(c, vec3(-0.1687, -0.3313, 0.5)), dot(c, vec3(0.5, -0.4187, -0.0813)));
    float d = distance(kc, cc);
    keyA = smoothstep(uKeyP.y, uKeyP.y + uKeyP.z + 0.01, d);
    float spill = 1.0 - smoothstep(uKeyP.y, uKeyP.y + uKeyP.z + 0.18, d);
    if (uKey.g > max(uKey.r, uKey.b)) c.g = mix(c.g, min(c.g, (c.r + c.b) * 0.5), spill);
    else if (uKey.b > uKey.r) c.b = mix(c.b, min(c.b, (c.r + c.g) * 0.5), spill);
  }
  float sharp = uF[8] * uFilter + uA[8];
  if (uGrade > 0.5 && sharp > 0.01) {
    vec3 n = texture2D(uTex, v + vec2(uTexel.x, 0.0)).rgb + texture2D(uTex, v - vec2(uTexel.x, 0.0)).rgb
           + texture2D(uTex, v + vec2(0.0, uTexel.y)).rgb + texture2D(uTex, v - vec2(0.0, uTexel.y)).rgb;
    c += (c - n * 0.25) * sharp * 1.6;
  }
  if (uGrade > 0.5) {
    if (uFilter > 0.001) c = mix(c, grade(c, uF, uFs, uFh), uFilter);
    c = grade(c, uA, vec3(0.0), vec3(0.0));
  }
  float a = s.a * uOpacity * keyA;
  if (uMask > 0.5) {
    vec2 q = vec2(vq.x - 0.5 - uMaskP.x, 0.5 - vq.y - uMaskP.y) * uSize;
    float cr = cos(uMaskQ.x); float sr = sin(uMaskQ.x);
    q = vec2(q.x * cr + q.y * sr, -q.x * sr + q.y * cr);
    float f = max(uMaskQ.y * min(uSize.x, uSize.y), 1.0);
    float m = 1.0 - smoothstep(-f, f, maskDist(q, uMaskP.zw * uSize * 0.5));
    a *= uMaskQ.z > 0.5 ? 1.0 - m : m;
  }
  if (uCorner > 0.0) {
    vec2 q = abs((vq - 0.5) * uSize) - uSize * 0.5 + uCorner;
    float dist = length(max(q, 0.0)) - uCorner;
    a *= 1.0 - smoothstep(-0.8, 0.8, dist);
  }
  if (uWipe < 1.0) a *= step(vq.x, uWipe);
  gl_FragColor = vec4(c * a, a);
}"""

    private const val HEAD = """
precision highp float;
varying vec2 v;
uniform sampler2D uTex;
uniform sampler2D uTex2;
uniform vec2 uRes;
uniform float uTime;
uniform float uP;
float rnd(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
vec4 A(vec2 p) { return texture2D(uTex, p); }
vec4 B(vec2 p) { return texture2D(uTex2, p); }
uniform float uBeat;
float ease(float x) { return x * x * (3.0 - 2.0 * x); }
"""

    /** Копия с весом через glBlendColor — усреднение кадров размытия движения. */
    const val COPY = "precision mediump float; varying vec2 v; uniform sampler2D uTex; void main() { gl_FragColor = texture2D(uTex, v); }"

    /** Наложение слоя на сцену в выбранном режиме. */
    fun blend(id: String) = HEAD + "float L(vec3 c) { return luma(c); }\nvec3 bl(vec3 d, vec3 s) {\n" + when (id) {
        "screen" -> "return 1.0 - (1.0 - d) * (1.0 - s);"
        "add" -> "return min(d + s, 1.0);"
        "multiply" -> "return d * s;"
        "overlay" -> "return mix(2.0 * d * s, 1.0 - 2.0 * (1.0 - d) * (1.0 - s), step(0.5, d));"
        "softlight" -> "return mix(2.0 * d * s + d * d * (1.0 - 2.0 * s), sqrt(d) * (2.0 * s - 1.0) + 2.0 * d * (1.0 - s), step(0.5, s));"
        "dodge" -> "return min(d / max(1.0 - s, 0.004), 1.0);"
        "lighten" -> "return max(d, s);"
        "darken" -> "return min(d, s);"
        "difference" -> "return abs(d - s);"
        "exclusion" -> "return d + s - 2.0 * d * s;"
        else -> "return s;"
    } + "\n}\nvoid main() { vec4 s = B(v); vec3 d = A(v).rgb; vec3 c = s.a > 0.001 ? clamp(s.rgb / s.a, 0.0, 1.0) : vec3(0.0); gl_FragColor = vec4(mix(d, bl(d, c), s.a), 1.0); }"

    const val BLIT = "precision mediump float; varying vec2 v; uniform sampler2D uTex; void main() { gl_FragColor = vec4(texture2D(uTex, v).rgb, 1.0); }"

    const val BLUR = HEAD + """
uniform vec2 uDir;
void main() {
  vec4 s = A(v) * 0.1964;
  s += (A(v + uDir * 1.411) + A(v - uDir * 1.411)) * 0.2969;
  s += (A(v + uDir * 3.294) + A(v - uDir * 3.294)) * 0.0945;
  s += (A(v + uDir * 5.176) + A(v - uDir * 5.176)) * 0.0104;
  gl_FragColor = vec4(s.rgb * uP, 1.0);
}"""

    // ---------- Размытие по движению ----------

    const val LUMA = HEAD + """
void main() {
  float s = 0.0; vec2 c = 1.0 / uRes;
  for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) s += luma(A(v + (vec2(float(i), float(j)) - 1.5) * 0.25 * c).rgb);
  gl_FragColor = vec4(vec3(s / 16.0), 1.0);
}"""

    /** Смещение в клетках −16..16 хранится в RG. */
    private const val FLOW = HEAD + """
vec2 dec(vec2 c) { return (floor(c * 255.0 + 0.5) - 128.0) / 127.0 * 16.0; }
vec2 enc(vec2 f) { return (floor(clamp(f, -16.0, 16.0) / 16.0 * 127.0 + 0.5) + 128.0) / 255.0; }
float sad5(vec2 p, vec2 o) {
  vec2 c = 1.0 / uRes; vec2 q = p - o * c;
  if (q.x < 0.0 || q.y < 0.0 || q.x > 1.0 || q.y > 1.0) return 9.0;
  vec2 d = c * 2.0; vec2 e = vec2(d.x, -d.y);
  return (abs(A(p).r - B(q).r) + abs(A(p + d).r - B(q + d).r) + abs(A(p - d).r - B(q - d).r) + abs(A(p + e).r - B(q + e).r) + abs(A(p - e).r - B(q - e).r)) * 0.2;
}
float sad(vec2 p, vec2 o) {
  vec2 c = 1.0 / uRes; vec2 q = p - o * c;
  if (q.x < 0.0 || q.y < 0.0 || q.x > 1.0 || q.y > 1.0) return 9.0;
  float s = abs(A(p).r - B(q).r);
  s += abs(A(p + vec2(c.x, c.y) * 1.5).r - B(q + vec2(c.x, c.y) * 1.5).r);
  s += abs(A(p + vec2(-c.x, c.y) * 1.5).r - B(q + vec2(-c.x, c.y) * 1.5).r);
  s += abs(A(p + vec2(c.x, -c.y) * 1.5).r - B(q + vec2(c.x, -c.y) * 1.5).r);
  s += abs(A(p - vec2(c.x, c.y) * 1.5).r - B(q - vec2(c.x, c.y) * 1.5).r);
  s += abs(A(p + vec2(3.0 * c.x, 0.0)).r - B(q + vec2(3.0 * c.x, 0.0)).r) + abs(A(p - vec2(3.0 * c.x, 0.0)).r - B(q - vec2(3.0 * c.x, 0.0)).r);
  s += abs(A(p + vec2(0.0, 3.0 * c.y)).r - B(q + vec2(0.0, 3.0 * c.y)).r) + abs(A(p - vec2(0.0, 3.0 * c.y)).r - B(q - vec2(0.0, 3.0 * c.y)).r);
  return s / 9.0;
}
"""
    const val FLOW_COARSE = FLOW + """
void main() {
  float z = sad5(v, vec2(0.0)); float best = z * 0.92; vec2 f = vec2(0.0);
  if (z < 0.012) { gl_FragColor = vec4(enc(f), 0.0, 1.0); return; }
  for (int i = -4; i <= 4; i++) for (int j = -4; j <= 4; j++) {
    vec2 o = vec2(float(i), float(j)) * 2.5; float s = sad5(v, o) + length(o) * 0.0007;
    if (s < best) { best = s; f = o; }
  }
  if (best > 0.2 || z < 0.012) f = vec2(0.0);
  gl_FragColor = vec4(enc(f), 0.0, 1.0);
}"""
    const val FLOW_FINE = FLOW + """
uniform sampler2D uFlow;
void main() {
  vec2 b = dec(texture2D(uFlow, v).rg); float z = sad(v, vec2(0.0));
  if (z < 0.012) { gl_FragColor = vec4(enc(vec2(0.0)), 0.0, 1.0); return; }
  float best = z * 0.92; vec2 f = vec2(0.0);
  for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) {
    vec2 o = b + vec2(float(i), float(j)) * 0.75; float s = sad(v, o) + length(o) * 0.0007;
    if (s < best) { best = s; f = o; }
  }
  if (best > 0.2 || z < 0.012) f = vec2(0.0);
  gl_FragColor = vec4(enc(f), 0.0, 1.0);
}"""
    const val FLOW_SPREAD = FLOW + """
void main() {
  vec2 s = vec2(0.0); float w = 0.0;
  for (int i = -3; i <= 3; i++) for (int j = -3; j <= 3; j++) {
    vec2 f = dec(A(v + vec2(float(i), float(j)) / uRes).rg); float k = (0.15 + length(f)) / (1.0 + 0.25 * float(i * i + j * j));
    s += f * k; w += k;
  }
  gl_FragColor = vec4(enc(s / w), 0.0, 1.0);
}"""
    fun flowBlur(n: Int) = FLOW + """
void main() {
  vec2 f = (B(v).rg * 255.0 - 128.0) / 127.0 * 16.0; float l = length(f); f *= smoothstep(0.3, 0.9, l) / uRes * uP;
  if (l < 0.3) { gl_FragColor = vec4(A(v).rgb, 1.0); return; }
  float n = rnd(v * 917.0) - 0.5; vec3 s = vec3(0.0);
  for (int i = 0; i < $n; i++) s += A(clamp(v + f * ((float(i) + 0.5 + n) / $n.0 - 0.5), 0.0, 1.0)).rgb;
  gl_FragColor = vec4(s / $n.0, 1.0);
}"""

    fun transition(id: String) = HEAD + "vec4 tr(vec2 p) {\n" + when (id) {
        "fade" -> "return mix(A(p), B(p), ease(uP));"
        "black" -> "return uP < 0.5 ? A(p) * (1.0 - uP * 2.0) : B(p) * (uP * 2.0 - 1.0);"
        "white" -> "float f = 1.0 - abs(uP * 2.0 - 1.0); vec4 c = uP < 0.5 ? A(p) : B(p); return mix(c, vec4(1.0), pow(f, 1.5));"
        "slideL" -> "float e = ease(uP); return p.x < 1.0 - e ? A(p) : B(vec2(p.x - 1.0 + e, p.y));"
        "slideU" -> "float e = ease(uP); return p.y > e ? A(p) : B(vec2(p.x, p.y + 1.0 - e));"
        "push" -> "float e = ease(uP); return p.x < 1.0 - e ? A(vec2(p.x + e, p.y)) : B(vec2(p.x - 1.0 + e, p.y));"
        "zoom" -> """
          vec2 c = vec2(0.5); vec4 s = vec4(0.0);
          for (int i = 0; i < 8; i++) {
            float k = float(i) / 8.0 * 0.12;
            vec2 pa = c + (p - c) * (1.0 - uP * 0.75 - k * uP);
            vec2 pb = c + (p - c) * (1.0 + (1.0 - uP) * 0.6 - k * (1.0 - uP));
            s += mix(A(pa), B(clamp(pb, 0.0, 1.0)), smoothstep(0.35, 0.65, uP));
          }
          return s / 8.0;"""
        "wipe" -> "float e = ease(uP) * 1.1 - 0.05; float m = smoothstep(e - 0.04, e + 0.04, p.x * 0.85 + (1.0 - p.y) * 0.15); return mix(B(p), A(p), m);"
        "circle" -> "vec2 q = (p - 0.5) * vec2(uRes.x / uRes.y, 1.0); float r = ease(uP) * length(vec2(uRes.x / uRes.y, 1.0)) * 0.52; float m = smoothstep(r - 0.008, r + 0.008, length(q)); return mix(B(p), A(p), m);"
        "blur" -> """
          float f = (1.0 - abs(uP * 2.0 - 1.0)) * 0.05; vec4 s = vec4(0.0);
          for (int i = 0; i < 16; i++) {
            float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 16.0) * f;
            vec2 o = vec2(cos(an), sin(an) * uRes.x / uRes.y) * r;
            s += mix(A(clamp(p + o, 0.0, 1.0)), B(clamp(p + o, 0.0, 1.0)), smoothstep(0.3, 0.7, uP));
          }
          return s / 16.0;"""
        "spin" -> """
          float asp = uRes.x / uRes.y; float dir = uP < 0.5 ? uP : uP - 1.0;
          float an = dir * dir * sign(dir) * 5.5; float z = 1.0 + (1.0 - abs(uP * 2.0 - 1.0)) * 0.4;
          vec4 s = vec4(0.0);
          for (int i = 0; i < 6; i++) {
            float q = an + float(i) * 0.015 * (1.0 - abs(uP * 2.0 - 1.0));
            vec2 d = (p - 0.5) * vec2(asp, 1.0) / z;
            d = vec2(d.x * cos(q) - d.y * sin(q), d.x * sin(q) + d.y * cos(q)) / vec2(asp, 1.0) + 0.5;
            d = 1.0 - abs(1.0 - mod(d, 2.0));
            s += uP < 0.5 ? A(d) : B(d);
          }
          return s / 6.0;"""
        "glitch" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float st = floor(uP * 18.0);
          float row = floor(p.y * (8.0 + rnd(vec2(st, 1.0)) * 24.0));
          float off = (rnd(vec2(row, st)) - 0.5) * step(0.55, rnd(vec2(st, row * 1.7))) * f * 0.4;
          vec2 q = vec2(fract(p.x + off), p.y); float sh = f * 0.03;
          bool b = rnd(vec2(row, st + 4.0)) < uP * 1.2 - 0.1;
          if (b) return vec4(B(q + vec2(sh, 0.0)).r, B(q).g, B(q - vec2(sh, 0.0)).b, 1.0);
          return vec4(A(q + vec2(sh, 0.0)).r, A(q).g, A(q - vec2(sh, 0.0)).b, 1.0);"""
        "prism" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float m = smoothstep(0.3, 0.7, uP); vec3 s = vec3(0.0); vec3 w = vec3(0.0);
          for (int i = 0; i < 12; i++) {
            float k = float(i) / 11.0; float o = (k - 0.5) * f * 0.28;
            vec2 q = clamp(vec2(p.x + o, p.y + o * 0.25), 0.0, 1.0);
            vec3 sp = clamp(vec3(1.5 - abs(k * 4.0 - 3.0), 1.5 - abs(k * 4.0 - 2.0), 1.5 - abs(k * 4.0 - 1.0)), 0.0, 1.0);
            s += mix(A(q), B(q), m).rgb * sp; w += sp;
          }
          return vec4(s / w, 1.0);"""
        "whip" -> """
          float e = uP < 0.5 ? 4.0 * uP * uP * uP : 1.0 - pow(2.0 - 2.0 * uP, 3.0) * 0.5; float bl = sin(uP * 3.14159) * 0.16; vec4 s = vec4(0.0);
          for (int i = 0; i < 14; i++) { float x = p.x + e * 2.0 + (float(i) / 13.0 - 0.5) * bl; float k = mod(x, 2.0); float mx = k > 1.0 ? 2.0 - k : k;
            s += x < 1.0 ? A(vec2(mx, p.y)) : B(vec2(mx, p.y)); }
          return s / 14.0;"""
        "whipU" -> """
          float e = uP < 0.5 ? 4.0 * uP * uP * uP : 1.0 - pow(2.0 - 2.0 * uP, 3.0) * 0.5; float bl = sin(uP * 3.14159) * 0.16; vec4 s = vec4(0.0);
          for (int i = 0; i < 14; i++) { float y = p.y + e * 2.0 + (float(i) / 13.0 - 0.5) * bl; float k = mod(y, 2.0); float my = k > 1.0 ? 2.0 - k : k;
            s += y < 1.0 ? A(vec2(p.x, my)) : B(vec2(p.x, my)); }
          return s / 14.0;"""
        "punch" -> """
          float q = uP < 0.5 ? pow(uP * 2.0, 3.0) : pow((1.0 - uP) * 2.0, 3.0); vec4 s = vec4(0.0);
          for (int i = 0; i < 14; i++) { float z = 1.0 - q * (0.45 + float(i) / 13.0 * 0.16); vec2 k = (p - 0.5) * z + 0.5; s += uP < 0.5 ? A(k) : B(k); }
          s /= 14.0; return s + vec4(pow(q, 2.0) * 0.55);"""
        "shake" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float st = uP * 60.0; vec2 o = vec2(sin(st) + sin(st * 1.7), cos(st * 1.3) + sin(st * 2.3)) * 0.03 * f; vec4 s = vec4(0.0);
          for (int i = 0; i < 6; i++) { vec2 k = (p - 0.5) * (1.0 - f * 0.12) + 0.5 + o * (1.0 + float(i) * 0.12); s += uP < 0.5 ? A(k) : B(k); }
          return s / 6.0;"""
        "warp" -> """
          float f = uP < 0.5 ? uP * 2.0 : 2.0 - uP * 2.0; vec2 d = p - 0.5; float r = length(d); float an = f * f * 7.0 * (0.75 - r);
          d = vec2(d.x * cos(an) - d.y * sin(an), d.x * sin(an) + d.y * cos(an)); vec2 k = clamp(0.5 + d * (1.0 - f * 0.3), 0.0, 1.0); return uP < 0.5 ? A(k) : B(k);"""
        "stretch" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float q = f * f; vec4 s = vec4(0.0);
          for (int i = 0; i < 16; i++) { float z = 1.0 - q * (0.8 + float(i) / 16.0 * 0.17); vec2 k = vec2(0.5 + (p.x - 0.5) * z, 0.5 + (p.y - 0.5) * (1.0 + q * 0.12)); k.y = 1.0 - abs(1.0 - mod(k.y, 2.0)); s += uP < 0.5 ? A(k) : B(k); }
          return s / 16.0;"""
        "stretchU" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float q = f * f; vec4 s = vec4(0.0);
          for (int i = 0; i < 16; i++) { float z = 1.0 - q * (0.8 + float(i) / 16.0 * 0.17); vec2 k = vec2(0.5 + (p.x - 0.5) * (1.0 + q * 0.12), 0.5 + (p.y - 0.5) * z); k.x = 1.0 - abs(1.0 - mod(k.x, 2.0)); s += uP < 0.5 ? A(k) : B(k); }
          return s / 16.0;"""
        "streak" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float row = floor(p.y * 150.0); float st = floor(uP * 14.0);
          float o = (rnd(vec2(row, st)) - 0.5) * f * 0.7 * smoothstep(0.0, 0.3, f); vec4 s = vec4(0.0);
          for (int i = 0; i < 12; i++) { vec2 q = vec2(1.0 - abs(1.0 - mod(p.x + o + (float(i) / 11.0 - 0.5) * f * 0.22 + 2.0, 2.0)), p.y); s += uP < 0.5 ? A(q) : B(q); }
          return s / 12.0;"""
        "fog" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); vec4 s = vec4(0.0);
          for (int i = 0; i < 16; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 16.0) * f * 0.035; vec2 o = vec2(cos(an), sin(an) * uRes.x / uRes.y) * r; s += mix(A(clamp(p + o, 0.0, 1.0)), B(clamp(p + o, 0.0, 1.0)), smoothstep(0.42, 0.58, uP)); }
          s /= 16.0; float g = mix(0.75, 1.0, smoothstep(0.0, 0.7, p.y)); return mix(s, vec4(0.97, 0.97, 0.98, 1.0), clamp(pow(f, 1.4) * g * 1.25, 0.0, 1.0));"""
        "fan" -> """
          vec2 d = (p - 0.5) * vec2(uRes.x / uRes.y, 1.0); float an = atan(d.y, d.x) / 6.28318 + 0.5 + ease(uP) * 0.12; float k = fract(an * 6.0); float e = ease(uP) * 1.06;
          float m = smoothstep(e, e - 0.03, abs(k - 0.5) * 2.0); float sh = smoothstep(0.14, 0.0, abs(k - 0.5) * 2.0 - e) * step(e, abs(k - 0.5) * 2.0); return mix(A(p) * (1.0 - sh * 0.5 * step(0.01, uP)), B(p), m);"""
        "hex" -> """
          vec2 asp = vec2(uRes.x / uRes.y, 1.0); vec2 q = p * asp * 5.0; vec2 sz = vec2(1.0, 1.732);
          vec2 ha = mod(q, sz) - sz * 0.5; vec2 hb = mod(q - sz * 0.5, sz) - sz * 0.5; vec2 g = dot(ha, ha) < dot(hb, hb) ? ha : hb; vec2 id = q - g;
          float d = max(abs(g.x), dot(abs(g), vec2(0.5, 0.866))); float k = clamp(uP * 2.2 - rnd(floor(id * 2.0 + 0.5)) * 0.7 - length(id / (asp * 5.0) - 0.5) * 0.6, 0.0, 1.0); float e = ease(k) * 0.56;
          float m = smoothstep(e, e - 0.03, d); float rim = smoothstep(0.05, 0.0, abs(d - e)) * step(0.01, k) * step(k, 0.99);
          return mix(A(p), B(p), m) + vec4(rim * 0.35);"""
        "clock" -> """
          vec2 d = (p - 0.5) * vec2(uRes.x / uRes.y, 1.0); float an = fract(atan(d.x, d.y) / 6.28318 + 1.0); float e = ease(uP) * 1.04 - 0.02;
          float m = smoothstep(e + 0.006, e - 0.006, an); float l = smoothstep(0.02, 0.0, abs(an - e)) * step(0.02, uP) * step(uP, 0.98); return mix(A(p), B(p), m) + vec4(l * 0.25);"""
        "shutter" -> """
          float e = ease(uP); float b = abs(p.y - 0.5) * 2.0; float edge = 1.0 - e;
          if (b > edge) { float dir = p.y > 0.5 ? 1.0 : -1.0; return B(vec2(p.x, clamp(p.y - dir * (1.0 - e) * 0.5, 0.0, 1.0))); }
          float sh = smoothstep(0.12, 0.0, edge - b) * step(0.01, uP); return A(p) * (1.0 - sh * 0.5);"""
        "box" -> """
          float e = uP < 0.5 ? 4.0 * uP * uP * uP : 1.0 - pow(2.0 - 2.0 * uP, 3.0) * 0.5; float an = (1.0 - e) * 0.5; vec2 asp = vec2(uRes.x / uRes.y, 1.0); vec2 d = (p - 0.5) * asp;
          vec2 q = vec2(d.x * cos(an) - d.y * sin(an), d.x * sin(an) + d.y * cos(an)) / max(e, 0.001) / asp; float m = max(abs(q.x), abs(q.y));
          if (m < 0.5) return B(q + 0.5);
          vec2 k = 0.5 + (p - 0.5) * (1.0 - e * 0.35); return A(k) * (1.0 - smoothstep(0.62, 0.5, m) * 0.6 * step(0.02, uP));"""
        "focus" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float z = uP < 0.5 ? 1.0 - f * 0.25 : 1.0 + f * 0.3; vec4 s = vec4(0.0);
          for (int i = 0; i < 24; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 24.0) * f * 0.06; vec2 o = vec2(cos(an), sin(an) * uRes.x / uRes.y) * r; vec2 k = 1.0 - abs(1.0 - mod((p - 0.5) * z + 0.5 + o, 2.0)); s += mix(A(k), B(k), smoothstep(0.46, 0.54, uP)); }
          s /= 24.0; return s + s * s * f * 0.9;"""
        "fall" -> """
          float z = uP < 0.5 ? 1.0 - pow(uP * 2.0, 2.0) * 0.94 : 1.0 + pow((1.0 - uP) * 2.0, 2.0) * 1.6; float f = 1.0 - abs(uP * 2.0 - 1.0); vec4 s = vec4(0.0);
          for (int i = 0; i < 12; i++) { float zz = z * (1.0 - float(i) / 12.0 * f * 0.22); vec2 k = (p - 0.5) / zz + 0.5; bool in_ = k.x > 0.0 && k.x < 1.0 && k.y > 0.0 && k.y < 1.0;
            s += in_ ? (uP < 0.5 ? A(k) : B(k)) : vec4(0.28, 0.28, 0.29, 1.0); }
          return s / 12.0;"""
        "tear" -> """
          float n = 0.0; for (int i = 1; i < 6; i++) { float q = pow(2.0, float(i)); n += (rnd(vec2(floor(p.x * q * 3.0), float(i))) * (1.0 - fract(p.x * q * 3.0)) + rnd(vec2(floor(p.x * q * 3.0) + 1.0, float(i))) * fract(p.x * q * 3.0) - 0.5) / q; }
          float e = ease(uP); float y = p.y - 0.5 - n * 0.14; float g = e * 0.75;
          if (y > g) return A(vec2(p.x, clamp(p.y - g, 0.0, 1.0))); if (y < -g) return A(vec2(p.x, clamp(p.y + g, 0.0, 1.0)));
          float w = smoothstep(0.012, 0.0, g - abs(y)) * step(0.01, uP); float sh = smoothstep(0.09, 0.0, g - abs(y)) * step(0.01, uP); return mix(B(p) * (1.0 - sh * 0.45), vec4(0.95, 0.93, 0.9, 1.0), w);"""
        "ripple" -> """
          vec2 asp = vec2(uRes.x / uRes.y, 1.0); vec2 d = (p - 0.5) * asp; float r = length(d); float f = 1.0 - abs(uP * 2.0 - 1.0);
          vec2 o = d / max(r, 0.001) * sin(r * 34.0 - uP * 26.0) * 0.055 * f / asp; float m = smoothstep(uP * 1.5, uP * 1.5 - 0.5, r); vec2 q = clamp(p + o, 0.0, 1.0); return mix(A(q), B(q), m);"""
        "blocks" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float st = floor(uP * 12.0); vec2 g = vec2(7.0, 7.0 * uRes.y / uRes.x); vec2 c = floor(p * g); float r = rnd(c + st * 3.1);
          bool hit = r < f * 0.75; vec2 q = p; if (hit) q = fract(p + (vec2(rnd(c + 1.0 + st), rnd(c + 2.0 + st)) - 0.5) * 0.5);
          bool b = rnd(c + 7.0) < uP * 1.1 - 0.05; vec4 k = b ? B(q) : A(q); if (hit && r < f * 0.14) k = vec4(1.0 - k.rgb, 1.0); return k;"""
        "blinds" -> "float k = fract(p.x * 9.0); float e = ease(uP); return k < e ? B(p) : A(p);"
        "pixel" -> """
          float f = 1.0 - abs(uP * 2.0 - 1.0); float n = mix(400.0, 14.0, pow(f, 0.4));
          vec2 g = vec2(n, n * uRes.y / uRes.x); vec2 q = (floor(p * g) + 0.5) / g;
          if (f < 0.02) q = p; return uP < 0.5 ? A(q) : B(q);"""
        else -> "return mix(A(p), B(p), step(0.5, uP));"
    } + "\n}\nvoid main() { gl_FragColor = vec4(tr(v).rgb, 1.0); }"

    /** uP — сила эффекта 0..1. */
    fun effect(id: String) = HEAD + "vec3 fx(vec2 p) {\n" + when (id) {
        "prism" -> """
          vec2 d = (p - 0.5); float k0 = uP * 0.11; vec3 s = vec3(0.0); vec3 w = vec3(0.0);
          for (int i = 0; i < 12; i++) {
            float k = float(i) / 11.0; vec2 q = clamp(p + d * (k - 0.5) * k0 * 2.0, 0.0, 1.0);
            vec3 sp = clamp(vec3(1.5 - abs(k * 4.0 - 3.0), 1.5 - abs(k * 4.0 - 2.0), 1.5 - abs(k * 4.0 - 1.0)), 0.0, 1.0);
            s += A(q).rgb * sp; w += sp;
          }
          return s / w;"""
        "glitch" -> """
          float st = floor(uTime * 12.0); float on = step(0.45, rnd(vec2(st, 3.0)));
          float row = floor(p.y * (10.0 + rnd(vec2(st, 1.0)) * 30.0));
          float off = (rnd(vec2(row, st)) - 0.5) * step(0.7, rnd(vec2(st, row * 1.7))) * uP * 0.35 * on;
          vec2 q = vec2(fract(p.x + off), p.y); float sh = uP * 0.025 * on;
          return vec3(A(q + vec2(sh, 0.0)).r, A(q).g, A(q - vec2(sh, 0.0)).b);"""
        "vhs" -> """
          float wob = sin(p.y * 40.0 + uTime * 5.0) * 0.0012 + (rnd(vec2(floor(p.y * 240.0), floor(uTime * 24.0))) - 0.5) * 0.004;
          float band = smoothstep(0.02, 0.0, abs(fract(p.y + uTime * 0.12) - 0.5)) ;
          vec2 q = vec2(p.x + (wob + band * 0.03 * (rnd(vec2(uTime, p.y)) - 0.5)) * uP * 2.0, p.y); float s = 0.006 * uP;
          vec3 c = vec3(A(q + vec2(s, 0.0)).r, A(q).g, A(q - vec2(s, 0.0)).b);
          c += (rnd(p * uRes * 0.5 + fract(uTime) * 91.0) - 0.5) * 0.14 * uP + band * 0.08 * uP;
          c *= 1.0 - 0.14 * uP * step(0.5, fract(p.y * 240.0));
          return mix(c, c * vec3(1.04, 0.98, 1.08) * 0.92 + 0.04, uP);"""
        "rgb" -> "float s = uP * 0.03; vec2 o = vec2(cos(uTime * 2.0), sin(uTime * 1.3)) * s; return vec3(A(p + o).r, A(p).g, A(p - o).b);"
        "shake" -> "float st = uTime * 14.0; vec2 o = vec2(sin(st) + sin(st * 1.7 + 1.0), cos(st * 1.3) + sin(st * 2.1)) * 0.011 * uP; return A((p - 0.5) * (1.0 - uP * 0.06) + 0.5 + o).rgb;"
        "pulse" -> """
          float k = exp(-uBeat * 8.0) * uP; vec3 s = vec3(0.0);
          for (int i = 0; i < 8; i++) s += A((p - 0.5) * (1.0 - k * 0.14 - float(i) * k * 0.012) + 0.5).rgb;
          return s / 8.0;"""
        "leak" -> """
          vec3 c = A(p).rgb; vec2 q = vec2(0.5 + 0.6 * sin(uTime * 0.5), 0.5 + 0.5 * cos(uTime * 0.37));
          float g1 = exp(-dot(p - q, p - q) * 5.0); vec2 q2 = vec2(0.1 + 0.3 * cos(uTime * 0.6), 0.9);
          float g2 = exp(-dot(p - q2, p - q2) * 3.5);
          vec3 l = vec3(1.0, 0.45, 0.16) * g1 + vec3(0.95, 0.22, 0.42) * g2;
          return 1.0 - (1.0 - c) * (1.0 - l * uP * 0.85);"""
        "film" -> """
          float fr = floor(uTime * 16.0); vec2 j = (vec2(rnd(vec2(fr, 1.0)), rnd(vec2(fr, 2.0))) - 0.5) * 0.006 * uP;
          vec3 c = A(clamp(p + j, 0.0, 1.0)).rgb; float l = luma(c);
          c = mix(c, vec3(l) * vec3(1.06, 0.97, 0.8), uP * 0.75);
          c += (rnd(p * uRes * 0.6 + fr) - 0.5) * 0.2 * uP;
          float x = rnd(vec2(fr, 7.0)); c += smoothstep(0.0015, 0.0, abs(p.x - x)) * 0.35 * uP * step(0.6, rnd(vec2(fr, 9.0)));
          vec2 sp = vec2(rnd(vec2(fr, 11.0)), rnd(vec2(fr, 12.0))); c *= 1.0 - smoothstep(0.012, 0.006, distance(p, sp)) * uP * step(0.5, rnd(vec2(fr, 13.0)));
          c *= 1.0 - uP * 0.7 * smoothstep(0.35, 0.8, distance(p, vec2(0.5))); c *= 1.0 - 0.1 * uP * rnd(vec2(fr, 5.0));
          return c;"""
        "crt" -> """
          vec2 q = p * 2.0 - 1.0; q *= 1.0 + dot(q.yx, q.yx) * 0.06 * uP; q = q * 0.5 + 0.5;
          if (q.x < 0.0 || q.x > 1.0 || q.y < 0.0 || q.y > 1.0) return vec3(0.0);
          vec3 c = A(q).rgb; float sl = 0.5 + 0.5 * sin(q.y * 720.0); float m = mod(floor(q.x * uRes.x / 2.0), 3.0);
          vec3 mask = vec3(m < 0.5 ? 1.15 : 0.85, abs(m - 1.0) < 0.5 ? 1.15 : 0.85, m > 1.5 ? 1.15 : 0.85);
          c *= mix(vec3(1.0), mask * (0.78 + 0.3 * sl), uP);
          return c * (1.0 + 0.12 * uP) * (1.0 - 0.35 * uP * smoothstep(0.4, 0.85, distance(p, vec2(0.5))));"""
        "soft" -> """
          vec3 c = A(p).rgb; vec3 s = vec3(0.0);
          for (int i = 0; i < 20; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 20.0) * 0.03;
            s += A(p + vec2(cos(an), sin(an) * uRes.x / uRes.y) * r).rgb; }
          s /= 20.0; vec3 scr = 1.0 - (1.0 - c) * (1.0 - s * 0.6); return mix(c, scr, uP);"""
        "blur" -> """
          vec3 s = vec3(0.0); float f = uP * 0.05;
          for (int i = 0; i < 32; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 32.0) * f;
            s += A(clamp(p + vec2(cos(an), sin(an) * uRes.x / uRes.y) * r, 0.0, 1.0)).rgb; }
          return s / 32.0;"""
        "pixel" -> "float n = mix(160.0, 18.0, uP); vec2 g = vec2(n, n * uRes.y / uRes.x); return A((floor(p * g) + 0.5) / g).rgb;"
        "mirror" -> "vec2 q = p; if (q.x > 0.5) q.x = 1.0 - q.x; return mix(A(p), A(vec2(q.x, q.y)), step(0.01, uP)).rgb;"
        "kaleido" -> """
          vec2 d = (p - 0.5) * vec2(uRes.x / uRes.y, 1.0); float r = length(d); float an = atan(d.y, d.x) + uTime * 0.3;
          float n = floor(mix(4.0, 12.0, uP)); float seg = 6.28318 / n; an = abs(mod(an, seg) - seg * 0.5);
          vec2 q = vec2(cos(an), sin(an)) * r / vec2(uRes.x / uRes.y, 1.0) + 0.5; q = 1.0 - abs(1.0 - mod(q, 2.0)); return A(q).rgb;"""
        "flash" -> "float k = exp(-uBeat * 9.0) * uP; vec3 c = A(p).rgb; return 1.0 - (1.0 - c) * (1.0 - k * 0.9);"
        "bump" -> """
          float k = exp(-uBeat * 7.0) * uP; vec3 s = vec3(0.0); vec2 d = p - 0.5;
          for (int i = 0; i < 10; i++) { float z = 1.0 - k * (0.16 + float(i) * 0.014); vec2 q = 0.5 + d * z; s += vec3(A(q + d * k * 0.05).r, A(q).g, A(q - d * k * 0.05).b); }
          return s / 10.0;"""
        "bshake" -> """
          float k = exp(-uBeat * 6.0) * uP; float st = uTime * 55.0; vec2 o = vec2(sin(st) + sin(st * 1.7 + 1.0), cos(st * 1.3) + sin(st * 2.1)) * 0.022 * k;
          vec3 s = vec3(0.0); for (int i = 0; i < 6; i++) s += A((p - 0.5) * (1.0 - k * 0.07) + 0.5 + o * (0.6 + float(i) * 0.16)).rgb; return s / 6.0;"""
        "glow" -> """
          vec3 c = A(p).rgb; vec3 s = vec3(0.0);
          for (int i = 0; i < 36; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 36.0) * 0.07;
            vec3 q = A(clamp(p + vec2(cos(an), sin(an) * uRes.x / uRes.y) * r, 0.0, 1.0)).rgb; s += q * smoothstep(0.42, 0.9, luma(q)); }
          return 1.0 - (1.0 - c) * (1.0 - clamp(s / 36.0 * 2.4 * uP, 0.0, 1.0));"""
        "radial" -> """
          vec3 s = vec3(0.0); vec2 d = p - 0.5;
          for (int i = 0; i < 24; i++) s += A(0.5 + d * (1.0 - float(i) / 24.0 * uP * 0.4)).rgb; return s / 24.0;"""
        "spinblur" -> """
          vec3 s = vec3(0.0); vec2 asp = vec2(uRes.x / uRes.y, 1.0); vec2 d = (p - 0.5) * asp;
          for (int i = 0; i < 24; i++) { float an = (float(i) / 23.0 - 0.5) * uP * 0.5; s += A(clamp(vec2(d.x * cos(an) - d.y * sin(an), d.x * sin(an) + d.y * cos(an)) / asp + 0.5, 0.0, 1.0)).rgb; }
          return s / 24.0;"""
        "dirblur" -> "vec3 s = vec3(0.0); for (int i = 0; i < 24; i++) s += A(clamp(p + vec2((float(i) / 23.0 - 0.5) * uP * 0.3, 0.0), 0.0, 1.0)).rgb; return s / 24.0;"
        "cam" -> """
          vec2 o = vec2(sin(uTime * 1.1) + 0.5 * sin(uTime * 2.3 + 1.0), cos(uTime * 0.9) + 0.5 * sin(uTime * 1.9)) * 0.016 * uP; float an = sin(uTime * 0.8) * 0.02 * uP;
          vec2 asp = vec2(uRes.x / uRes.y, 1.0); vec2 d = (p - 0.5) * asp * (1.0 - uP * 0.1); d = vec2(d.x * cos(an) - d.y * sin(an), d.x * sin(an) + d.y * cos(an)); return A(d / asp + 0.5 + o).rgb;"""
        "wave" -> "return A(clamp(p + vec2(sin(p.y * 18.0 + uTime * 5.0) * 0.02, cos(p.x * 14.0 + uTime * 4.0) * 0.012) * uP, 0.0, 1.0)).rgb;"
        "fisheye" -> "vec2 d = p - 0.5; float r = dot(d, d); return A(0.5 + d * (1.0 - uP * 0.42 + r * uP * 1.0)).rgb;"
        "swirl" -> "vec2 d = p - 0.5; float an = uP * 3.0 * sin(uTime) * max(0.0, 0.6 - length(d)); return A(0.5 + vec2(d.x * cos(an) - d.y * sin(an), d.x * sin(an) + d.y * cos(an))).rgb;"
        "edge" -> """
          vec2 t = 1.4 / uRes; float a = luma(A(p + vec2(t.x, 0.0)).rgb) - luma(A(p - vec2(t.x, 0.0)).rgb); float b = luma(A(p + vec2(0.0, t.y)).rgb) - luma(A(p - vec2(0.0, t.y)).rgb);
          float e = clamp(sqrt(a * a + b * b) * 3.5, 0.0, 1.0); vec3 c = 0.5 + 0.5 * cos(6.283 * (p.y * 0.7 + p.x * 0.3 + uTime * 0.25 + vec3(0.0, 0.33, 0.67)));
          return mix(A(p).rgb, A(p).rgb * 0.12 + c * e * 1.4, uP);"""
        "echo" -> "return max(A(p).rgb, mix(A(p).rgb, B(p).rgb, uP * 0.985));"
        "streak" -> """
          float st = floor(uTime * 9.0); float row = floor(p.y * 170.0); float on = step(0.35, rnd(vec2(st, 5.0)));
          float o = (rnd(vec2(row, st)) - 0.5) * uP * 0.5 * on; vec3 s = vec3(0.0);
          for (int i = 0; i < 14; i++) s += A(vec2(1.0 - abs(1.0 - mod(p.x + o + (float(i) / 13.0 - 0.5) * uP * 0.2 * on + 2.0, 2.0)), p.y)).rgb; return s / 14.0;"""
        "bstreak" -> """
          float k = exp(-uBeat * 6.5) * uP; float st = floor(uTime * 30.0); float row = floor(p.y * 170.0); float o = (rnd(vec2(row, st)) - 0.5) * k * 0.8; vec3 s = vec3(0.0);
          for (int i = 0; i < 14; i++) s += A(vec2(1.0 - abs(1.0 - mod(p.x + o + (float(i) / 13.0 - 0.5) * k * 0.3 + 2.0, 2.0)), p.y)).rgb; return s / 14.0;"""
        "bstretch" -> """
          float k = exp(-uBeat * 5.0) * cos(uBeat * 17.0) * uP; vec2 q = 0.5 + (p - 0.5) * vec2(1.0 - k * 0.5, 1.0 + k * 0.28); q = 1.0 - abs(1.0 - mod(q + 2.0, 2.0)); return A(q).rgb;"""
        "pstretch" -> "float w = 0.5 * (1.0 - uP * (0.72 + 0.2 * sin(uTime * 2.2))); return A(vec2(clamp(p.x, 0.5 - w, 0.5 + w), p.y)).rgb;"
        "pstretchv" -> "float w = 0.5 * (1.0 - uP * (0.72 + 0.2 * sin(uTime * 2.2))); return A(vec2(p.x, clamp(p.y, 0.5 - w, 0.5 + w))).rgb;"
        "pull" -> """
          float w = 0.5 * (1.0 - uP * 0.6); float d = abs(p.x - 0.5); float x = d < w ? d : w + (d - w) * 0.12; vec3 s = vec3(0.0); float b = smoothstep(w, 0.5, d) * 0.05 * uP;
          for (int i = 0; i < 10; i++) s += A(vec2(0.5 + sign(p.x - 0.5) * x, p.y + (float(i) / 9.0 - 0.5) * b * 0.3)).rgb; return s / 10.0;"""
        "jelly" -> "float k = uP * 0.14; vec2 q = p + vec2(sin(uTime * 5.0 + p.y * 5.0) * k * (p.y - 0.5) * 1.6, sin(uTime * 4.3 + p.x * 4.0) * k * 0.5 * (p.x - 0.5)); q = 1.0 - abs(1.0 - mod(q + 2.0, 2.0)); return A(q).rgb;"
        "bfog" -> """
          float k = exp(-uBeat * 3.2) * uP; vec3 s = vec3(0.0);
          for (int i = 0; i < 16; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 16.0) * k * 0.02; s += A(clamp(p + vec2(cos(an), sin(an) * uRes.x / uRes.y) * r, 0.0, 1.0)).rgb; }
          s /= 16.0; return mix(s, vec3(0.97, 0.97, 0.98), clamp(k * 1.35 * mix(0.8, 1.0, p.y), 0.0, 1.0));"""
        "bdim" -> "return A(p).rgb * (1.0 - uP * smoothstep(0.05, 0.5, uBeat));"
        "binv" -> "float k = step(uBeat, 0.11) * step(0.01, uP); vec3 c = A(p).rgb; return mix(c, mix(c, 1.0 - c, 0.35 + uP * 0.65), k);"
        "brgb" -> """
          float k = exp(-uBeat * 7.0) * uP * 0.05; vec3 s = vec3(0.0); vec2 d = (p - 0.5) * 2.0;
          for (int i = 0; i < 6; i++) { float j = k * (0.6 + float(i) * 0.12); s += vec3(A(clamp(p + vec2(j, 0.0) + d * j * 0.5, 0.0, 1.0)).r, A(p).g, A(clamp(p - vec2(j, 0.0) - d * j * 0.5, 0.0, 1.0)).b); } return s / 6.0;"""
        "bripple" -> """
          vec2 asp = vec2(uRes.x / uRes.y, 1.0); vec2 d = (p - 0.5) * asp; float r = length(d); float w = r - uBeat * 1.9; float k = exp(-w * w * 90.0) * exp(-uBeat * 3.0) * uP;
          vec2 o = d / max(r, 0.001) * k * 0.12 / asp; vec3 c = vec3(A(clamp(p - o * 1.15, 0.0, 1.0)).r, A(clamp(p - o, 0.0, 1.0)).g, A(clamp(p - o * 0.85, 0.0, 1.0)).b); return c + k * 0.12;"""
        "bspin" -> """
          float k = exp(-uBeat * 6.0) * uP; vec2 asp = vec2(uRes.x / uRes.y, 1.0); vec2 d = (p - 0.5) * asp; vec3 s = vec3(0.0);
          for (int i = 0; i < 16; i++) { float an = k * (0.22 + (float(i) / 15.0) * 0.3); vec2 q = vec2(d.x * cos(an) - d.y * sin(an), d.x * sin(an) + d.y * cos(an)) * (1.0 - k * 0.18) / asp + 0.5; s += A(1.0 - abs(1.0 - mod(q + 2.0, 2.0))).rgb; }
          return s / 16.0;"""
        "blocks" -> """
          float st = floor(uTime * 8.0); vec3 c = A(p).rgb;
          for (int i = 0; i < 9; i++) { float f = float(i); vec2 o = vec2(rnd(vec2(st, f)), rnd(vec2(st, f + 20.0))); float z = mix(0.02, 0.11, pow(rnd(vec2(st, f + 40.0)), 2.0)); vec2 d = abs(p - o) * vec2(1.0, uRes.y / uRes.x);
            if (d.x < z * (0.6 + rnd(vec2(st, f + 50.0))) && d.y < z && rnd(vec2(st, f + 60.0)) < uP) { vec2 q = fract(p + (vec2(rnd(vec2(st, f + 70.0)), rnd(vec2(st, f + 80.0))) - 0.5) * 0.45); vec3 k = A(q).rgb; float m = rnd(vec2(st, f + 90.0)); c = m > 0.82 ? 1.0 - k : m > 0.7 ? vec3(luma(k)) * 1.5 : k; } }
          float row = floor(p.y * 60.0); if (rnd(vec2(row, st)) < uP * 0.06) c = A(vec2(fract(p.x + (rnd(vec2(row, st + 1.0)) - 0.5) * 0.3), p.y)).rgb; return c;"""
        "halo" -> """
          vec3 c = A(p).rgb; float g = 0.0; vec2 px = 1.0 / uRes; float l0 = luma(c);
          for (int i = 0; i < 28; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 28.0) * 0.022; vec2 q = clamp(p + vec2(cos(an), sin(an) * uRes.x / uRes.y) * r, 0.0, 1.0);
            float ex = luma(A(q + vec2(px.x * 2.0, 0.0)).rgb) - luma(A(q - vec2(px.x * 2.0, 0.0)).rgb); float ey = luma(A(q + vec2(0.0, px.y * 2.0)).rgb) - luma(A(q - vec2(0.0, px.y * 2.0)).rgb); g += smoothstep(0.14, 0.5, sqrt(ex * ex + ey * ey)) * (1.0 - float(i) / 34.0); }
          g = clamp(g / 5.0, 0.0, 1.0); c *= 1.0 - 0.28 * uP; return 1.0 - (1.0 - c) * (1.0 - vec3(0.96, 0.98, 1.0) * g * uP * 1.15);"""
        "flare" -> """
          vec3 c = A(p).rgb; vec3 s = vec3(0.0);
          for (int i = 0; i < 40; i++) { float k = (float(i) / 39.0 - 0.5); vec3 q = A(vec2(clamp(p.x + k * 0.9, 0.0, 1.0), p.y)).rgb; s += q * smoothstep(0.62, 0.95, luma(q)) * (1.0 - abs(k) * 1.7); }
          return 1.0 - (1.0 - c) * (1.0 - clamp(s / 40.0 * vec3(0.7, 0.9, 1.35) * uP * 2.4, 0.0, 1.0));"""
        "snow" -> """
          vec3 c = A(p).rgb; float s = 0.0; vec2 asp = vec2(uRes.x / uRes.y, 1.0);
          for (int i = 0; i < 4; i++) { float f = float(i); float n = 7.0 + f * 5.0; vec2 q = p * asp * n + vec2(sin(uTime * 0.7 + f) * 0.8 + uTime * (0.5 - f * 0.15), uTime * (1.6 - f * 0.22) + f * 7.3); vec2 id = floor(q); vec2 g = fract(q) - 0.5;
            vec2 o = (vec2(rnd(id + f), rnd(id + f + 9.0)) - 0.5) * 0.7; float r = mix(0.04, 0.15, rnd(id + f + 3.0)); s += smoothstep(r, r * 0.25, length(g - o)) * step(0.62, rnd(id + f + 5.0)) * (1.0 - f * 0.18); }
          return 1.0 - (1.0 - c) * (1.0 - clamp(s * uP * 1.3, 0.0, 1.0));"""
        "manga" -> """
          vec3 src = A(p).rgb; vec2 px = 1.3 / uRes; float l = luma(src); float a = luma(A(p + vec2(px.x, 0.0)).rgb) - luma(A(p - vec2(px.x, 0.0)).rgb); float b = luma(A(p + vec2(0.0, px.y)).rgb) - luma(A(p - vec2(0.0, px.y)).rgb);
          float e = smoothstep(0.08, 0.26, sqrt(a * a + b * b)); float q = (p.x * uRes.x + p.y * uRes.y) / uRes.x; float h1 = step(0.5, fract(q * 85.0)); float h2 = step(0.5, fract((p.x * uRes.x - p.y * uRes.y) / uRes.x * 85.0));
          float t = l > 0.56 ? 1.0 : l > 0.36 ? mix(0.25, 1.0, h1) : l > 0.2 ? h1 * h2 * 0.9 : 0.0; t *= 1.0 - e; return mix(src, vec3(t), min(1.0, uP * 1.4));"""
        "ink" -> """
          vec3 src = A(p).rgb; float l = luma(src); vec3 s = vec3(0.0); for (int i = 0; i < 14; i++) { float an = float(i) * 2.399; float r = sqrt((float(i) + 0.5) / 14.0) * 0.03; s += A(clamp(p + vec2(cos(an), sin(an) * uRes.x / uRes.y) * r, 0.0, 1.0)).rgb; }
          float g = luma(s / 14.0); float k = smoothstep(0.14, 0.66, l); vec3 c = mix(vec3(0.0, 0.015, 0.03), vec3(0.16, 0.25, 0.3), smoothstep(0.0, 0.4, k)); c = mix(c, vec3(0.93, 0.97, 1.0), smoothstep(0.35, 1.0, k)); c = 1.0 - (1.0 - c) * (1.0 - g * g * 0.3); return mix(src, c, uP);"""
        "hue" -> """
          vec3 c = A(p).rgb; float an = uTime * 2.4 + p.x * 2.0; vec3 k = vec3(0.57735); vec3 r = c * cos(an) + cross(k, c) * sin(an) + k * dot(k, c) * (1.0 - cos(an)); return mix(c, clamp(r, 0.0, 1.0), uP);"""
        "mtile" -> """
          float n = 1.0 + uP * 2.2; vec2 q = (p - 0.5) * n + 0.5 + vec2(sin(uTime * 1.3), cos(uTime * 1.1)) * uP * 0.35; return A(1.0 - abs(1.0 - mod(q + 8.0, 2.0))).rgb;"""
        "droste" -> """
          vec2 q = p - 0.5; float s = mix(0.8, 0.42, uP); float z = pow(1.0 / s, fract(uTime * 0.55)); q /= z;
          for (int i = 0; i < 5; i++) { if (max(abs(q.x), abs(q.y)) < 0.5 * s) q /= s; }
          float m = max(abs(q.x), abs(q.y)); vec3 c = A(q + 0.5).rgb; return c * (1.0 - smoothstep(0.1, 0.0, m - 0.5 * s) * 0.45);"""
        "invert" -> "return mix(A(p).rgb, 1.0 - A(p).rgb, uP);"
        "poster" -> "float n = mix(16.0, 3.0, uP); return floor(A(p).rgb * n + 0.5) / n;"
        "halftone" -> """
          float n = mix(220.0, 70.0, uP); vec2 g = vec2(n, n * uRes.y / uRes.x); vec2 c = (floor(p * g) + 0.5) / g; float l = luma(A(c).rgb);
          float d = length((p - c) * g); float k = 1.0 - smoothstep(sqrt(l) * 0.72 - 0.08, sqrt(l) * 0.72 + 0.08, d); return mix(A(p).rgb, A(c).rgb * 1.15 * k, min(1.0, uP * 2.0));"""
        "tile" -> "float n = 1.0 + floor(uP * 3.0 + 0.5); vec2 q = p * n; vec2 k = mod(q, 2.0); return A(1.0 - abs(1.0 - k)).rgb;"
        "vig" -> "vec3 c = A(p).rgb; return c * (1.0 - uP * smoothstep(0.25, 0.8, distance(p, vec2(0.5))));"
        "bars" -> "float h = uP * 0.16; return p.y < h || p.y > 1.0 - h ? vec3(0.0) : A(p).rgb;"
        "strobe" -> "float s = step(0.5, fract(uTime * 5.0)); vec3 c = A(p).rgb; return mix(c, c * 0.15, s * uP);"
        "duo" -> "float l = luma(A(p).rgb); return mix(A(p).rgb, mix(vec3(0.09, 0.05, 0.36), vec3(1.0, 0.62, 0.42), smoothstep(0.05, 0.95, l)), uP);"
        else -> "return A(p).rgb;"
    } + "\n}\nvoid main() { gl_FragColor = vec4(fx(v), 1.0); }"
}
