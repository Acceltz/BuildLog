package co.buildlog.app.sketch.three

/**
 * Los programas de la tarjeta gráfica para «Ver en 3D» (OpenGL ES 3.0: en todos los teléfonos con Android 8 que se venden desde hace
 * años). Los puntos llegan como en [Part3] y se restan del punto que se mira ANTES de la matriz, para no perder precisión. Se
 * comprueban en el PC con `tools/tres-d/` (el navegador entiende los mismos programas).
 */
object Shaders3 {
    private const val HEAD = "#version 300 es\nprecision highp float;\nprecision highp int;\n"
    private const val COMMON = """
uniform mat4 uMvp; uniform vec3 uT; uniform float uEx; uniform float uPull;
vec3 rgb(float c) { if (c < 0.0) c = -1.0 - c; return vec3(floor(c / 65536.0), mod(floor(c / 256.0), 256.0), mod(c, 256.0)) / 255.0; }
vec3 rel(vec3 p) { return vec3(p.xy, p.z * uEx) - uT; }
"""
    /** El blanco sobre fondo claro y el negro sobre fondo oscuro no se verían. */
    private const val SEEN = """
uniform float uDark;
vec3 seen(vec3 c) {
  if (uDark < 0.5 && min(c.r, min(c.g, c.b)) > 0.75) return vec3(0.15);
  if (uDark > 0.5 && max(c.r, max(c.g, c.b)) < 0.25) return vec3(0.85);
  return c;
}
"""

    val TRIS_V = HEAD + COMMON + """
layout(location = 0) in vec4 aV;
out vec3 vP; out float vZ; out vec3 vC;
void main() { vP = rel(aV.xyz); vZ = aV.z; vC = rgb(aV.w); gl_Position = uMvp * vec4(vP, 1.0); }
"""

    /** La luz sale de la cara (no hay que guardar hacia dónde mira cada triángulo); los colores por cota y las curvas, de la altura. */
    val TRIS_F = HEAD + """
in vec3 vP; in float vZ; in vec3 vC;
uniform float uRampOn; uniform vec3 uRamp[10]; uniform vec2 uRange;
uniform float uStep; uniform float uBase; uniform float uAlpha;
out vec4 color;
float curve(float q, float w) {
  float f = fwidth(q);
  if (f < 1e-5) return 0.0; // una cara toda a la misma cota no es una curva
  float d = abs(fract(q - 0.5) - 0.5) / f;
  return (1.0 - smoothstep(w - 0.5, w + 0.5, d)) * (1.0 - smoothstep(0.25, 0.5, f));
}
void main() {
  vec3 n = cross(dFdx(vP), dFdy(vP));
  float l = length(n);
  n = l > 0.0 ? n / l : vec3(0.0, 0.0, 1.0);
  if (n.z < 0.0) n = -n;
  vec3 c = vC;
  if (uRampOn > 0.5) {
    float k = clamp((vZ - uRange.x) / max(uRange.y - uRange.x, 1e-4), 0.0, 1.0) * 9.0;
    int i = int(min(floor(k), 8.0));
    c = mix(uRamp[i], uRamp[i + 1], k - float(i));
  }
  c *= 0.42 + 0.68 * max(dot(n, normalize(vec3(-0.45, 0.35, 0.82))), 0.0);
  if (uStep > 0.0) {
    float q = (vZ + uBase) / uStep;
    c = mix(c, c * 0.45, max(curve(q, 0.6) * 0.7, curve(q / 5.0, 1.1)));
  }
  color = vec4(min(c, 1.0), uAlpha);
}
"""

    /** Cada tramo es un rectángulo del ancho pedido en la pantalla: las líneas gruesas de OpenGL no las tienen todos los teléfonos. */
    val LINES_V = HEAD + COMMON + """
layout(location = 0) in vec4 aA; layout(location = 1) in vec4 aB;
uniform vec2 uView; uniform float uWidth; uniform float uNear;
out vec3 vC;
void main() {
  vC = rgb(aB.w);
  vec4 a = uMvp * vec4(rel(aA.xyz), 1.0); vec4 b = uMvp * vec4(rel(aB.xyz), 1.0);
  if (aB.w < 0.0 || (a.w < uNear && b.w < uNear)) { gl_Position = vec4(2.0, 2.0, 2.0, 1.0); return; }
  if (a.w < uNear) a = mix(a, b, (uNear - a.w) / (b.w - a.w));
  else if (b.w < uNear) b = mix(b, a, (uNear - b.w) / (a.w - b.w));
  vec2 h = uView * 0.5;
  vec2 d = b.xy / b.w * h - a.xy / a.w * h;
  float l = length(d);
  d = l > 1e-4 ? d / l : vec2(1.0, 0.0);
  float side = (gl_VertexID & 1) == 0 ? -0.5 : 0.5;
  bool end = gl_VertexID > 1;
  vec4 p = end ? b : a;
  vec2 o = (vec2(-d.y, d.x) * side + d * (end ? 0.25 : -0.25)) * uWidth;
  p.xy += o / h * p.w;
  p.z += uPull;
  gl_Position = p;
}
"""
    val LINES_F = HEAD + SEEN + "in vec3 vC; out vec4 color;\nvoid main() { color = vec4(seen(vC), 1.0); }\n"

    val POINTS_V = HEAD + COMMON + """
layout(location = 0) in vec4 aV;
uniform float uWidth; out vec3 vC;
void main() { vC = rgb(aV.w); gl_Position = uMvp * vec4(rel(aV.xyz), 1.0); gl_Position.z += uPull; gl_PointSize = uWidth; }
"""
    val POINTS_F = HEAD + SEEN + """
in vec3 vC; out vec4 color;
void main() { float r = length(gl_PointCoord - 0.5); if (r > 0.5) discard; color = vec4(r > 0.36 ? vec3(1.0) : seen(vC), 1.0); }
"""
}
