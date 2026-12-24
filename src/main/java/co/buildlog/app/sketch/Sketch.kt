package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanBaseJson
import co.buildlog.app.Limits
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** Un punto del dibujo en metros: x hacia el Este, y hacia el Norte (sobre el mapa, Este y Norte del sistema elegido). */
data class P(val x: Double, val y: Double) {
    operator fun plus(o: P) = P(x + o.x, y + o.y)
    operator fun minus(o: P) = P(x - o.x, y - o.y)
    operator fun times(k: Double) = P(x * k, y * k)
    fun len() = hypot(x, y)
    fun dot(o: P) = x * o.x + y * o.y
}

/** Tipos de elemento: [label] en los botones; [prefix] para numerarlos («Calzada 1», «P1»). */
enum class Kind(val key: String, val label: String, val prefix: String) {
    LINE("line", "Línea", "Línea"),
    AXIS("axis", "Eje", "Alineamiento"),
    ROAD("road", "Calzada", "Calzada"),
    WALK("walk", "Andén", "Andén"),
    RECT("rect", "Rectángulo", "Rectángulo"),
    POINT("point", "Punto", "P"),
    TEXT("text", "Texto", ""),
    DIM("dim", "Cota", "Cota"),
    // Elementos estructurales sencillos (0.17): ancho, largo y alto o profundidad ([El.d]).
    FOOTING("footing", "Zapata", "Zapata"),
    COLUMN("column", "Columna", "Columna"),
    BEAM("beam", "Viga", "Viga"),
    PEDESTAL("pedestal", "Pedestal", "Pedestal"),
    PIT("pit", "Caja/pozo", "Caja"),
    // Etapa 7 (editor de planos): dibujo libre, anotación y cotas. La 0.17 se salta estos tipos al leer.
    PLINE("pline", "Polilínea", "Polilínea"),
    CIRCLE("circle", "Círculo", "Círculo"),
    ARC("arc", "Arco", "Arco"),
    CLOUD("cloud", "Nube de revisión", "Nube"),
    FREE("free", "Trazo a mano", "Trazo"),
    LEADER("leader", "Texto con flecha", "Nota"),
    DIMLIN("dimlin", "Cota lineal", "Cota"),
    DIMANG("dimang", "Cota angular", "Ángulo"),
    DIMRAD("dimrad", "Radio", "Radio"),
    DIMDIA("dimdia", "Diámetro", "Diámetro"),
    COORD("coord", "Coordenada", "Coordenada"),
    // 0.19.0: un bloque de la biblioteca propia (hecho en la app o traído de un DXF o DWG); lleva su dibujo en [El.parts].
    INSERT("insert", "Bloque", "Bloque");

    /** Se dibuja tocando varios puntos (y «Listo»). */
    val multi get() = this == AXIS || this == ROAD || this == WALK || this == PLINE || this == CLOUD || this == LEADER
    /** Se dibuja con dos toques (la viga: de un apoyo al otro; el círculo: centro y borde). */
    val two get() = this == LINE || this == DIM || this == BEAM || this == CIRCLE || this == DIMRAD || this == DIMDIA
    /** Se dibuja con tres toques (arco; cota lineal: los dos puntos y dónde va la línea; angular: vértice y los dos lados). */
    val three get() = this == ARC || this == DIMLIN || this == DIMANG
    /** Se dibuja arrastrando el dedo (trazo a mano). */
    val drag get() = this == FREE
    /** Se pone con un toque. */
    val single get() = this == RECT || this == POINT || this == TEXT || this == FOOTING || this == COLUMN || this == PEDESTAL || this == PIT || this == COORD ||
        this == INSERT
    /** Cotas: miden solas. */
    val dim get() = this == DIM || this == DIMLIN || this == DIMANG || this == DIMRAD || this == DIMDIA
    /** Zapata, columna, viga, pedestal o caja: tienen alto o profundidad y corte. */
    val structural get() = this == FOOTING || this == COLUMN || this == BEAM || this == PEDESTAL || this == PIT
    /** Pide sus medidas en una ventana al agregarlo. */
    val predefined get() = this == AXIS || this == ROAD || this == WALK || this == RECT || structural
    /** Se puede anotar su abscisa a mano (los ejes ya llevan la suya). */
    val takesStation get() = this == ROAD || this == WALK || this == RECT || this == POINT || structural
    /** Lleva un texto que se escribe al ponerlo (texto y texto con flecha). */
    val written get() = this == TEXT || this == LEADER

    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } }
}

/** Un elemento del esquema. Cada tipo usa solo algunos campos; los demás quedan en su valor de fábrica. */
data class El(
    val id: Long,
    val kind: Kind,
    val pts: List<P>,
    /** Nombre («Calzada 1», «P1») o, en un texto, lo que dice. */
    val name: String = "",
    /** Ancho del carril (calzada), del andén o del rectángulo, en metros. */
    val w: Double = 0.0,
    /** Largo del rectángulo (m). */
    val len: Double = 0.0,
    /** Carriles de la calzada. */
    val lanes: Int = 2,
    /** Bermas a los dos lados de la calzada y su ancho (m). */
    val berm: Boolean = false,
    val bw: Double = 1.0,
    /** Giro en grados, contra las manecillas del reloj (rectángulo y texto). */
    val rot: Double = 0.0,
    /** Abscisado del eje: cada cuántos metros y abscisa del primer punto (m). */
    val step: Double = 20.0,
    val k0: Double = 0.0,
    /** Alto de los textos del elemento (m). */
    val h: Double = 1.0,
    /** Alto (columna, pedestal, viga), espesor (zapata, andén) o profundidad (caja), en metros; 0 = sin dato. */
    val d: Double = 0.0,
    /** Abscisa escrita a mano (m desde K0+000); nula = no se escribió (se usa la calculada sobre el eje, si hay). */
    val ks: Double? = null,
    /** Etapa 7. Polilínea cerrada. */
    val closed: Boolean = false,
    /** Capa propia ("" = la de su tipo), color de AutoCAD (0 = el de la capa), tipo de línea ("" = el de la capa) y grosor (mm; 0 = el de la capa). */
    val layer: String = "",
    val color: Int = 0,
    val lt: String = "",
    val lw: Double = 0.0,
    /** De las cotas: la unidad de su texto ([LenUnit.key]; "" = metros), la del esquema cuando se hicieron (0.19.0). */
    val u: String = "",
    /** De ejes, calzadas y andenes: el radio de las curvas en sus vértices (m; 0 = vértices en punta), 0.19.0. Ver [Curves]. */
    val r: Double = 0.0,
    /**
     * Bloque de la biblioteca ([Kind.INSERT], 0.19.0): su dibujo con el punto base en (0, 0); [w] es la escala (0 = 1) y [rot] el
     * giro. Para los demás, vacío.
     */
    val parts: List<El> = emptyList(),
    /** Zapatas, columnas, vigas, pedestales, cajas y andenes en 3D (0.19.0, [Solids]): con su volumen en la vista inclinada. */
    val solid: Boolean = false,
    /** En 3D: nivel de la base (m); nulo = el de su tipo ([Solids.base]). */
    val lv: Double? = null,
) {
    fun moved(d: P) = copy(pts = pts.map { it + d })
}

/**
 * Un esquema: un archivo JSON en files/esquemas. Con [geo] se dibujó sobre el mapa y los puntos son Este y Norte en el
 * sistema [epsg]; si no, son metros locales (el origen no significa nada).
 */
data class Sketch(
    val id: String,
    val title: String,
    val project: String = "",
    val created: Long = 0L,
    val updated: Long = 0L,
    val geo: Boolean = false,
    val epsg: Int = Proj.NATIONAL.epsg,
    val els: List<El> = emptyList(),
    /** Datos del plano para la marquilla (entidad, contrato, número…). */
    val plan: PlanInfo = PlanInfo(),
    /** En la papelera desde esta fecha; 0 = no. Pasados TRASH_DAYS días se borra del todo. */
    val deletedAt: Long = 0L,
    /** Foto e informe de los que salió (etapa 2: vínculo esquema ↔ foto ↔ informe); 0 = ninguno. */
    val photoId: Long = 0L,
    val reportId: Long = 0L,
    /** Plano recibido (DXF) de fondo: el archivo guardado en la app y cómo se ubica en el mapa (tarea 1.9). Nulo = sin plano. */
    val base: PlanBase? = null,
    /**
     * Proyecto (id de `groups`) al que pertenece (etapa 2, JSON "gid"); nulo = se busca por el nombre en [project] (los de antes
     * y los que se crean solo con el nombre). Ver [SketchLinks].
     */
    val groupId: Long? = null,
    /** Última revisión emitida (etapa 2, [PlanIssue]); nula = nunca se emitió (borrador). */
    val issued: Issued? = null,
    /** Capas propias y lo cambiado en las de fábrica (etapa 7): color, tipo de línea, si se ven y si están bloqueadas. */
    val layers: List<SkLayer> = emptyList(),
    /** Unidades de largo que se muestran ([LenUnit.key]; "" = metros), 0.19.0. */
    val units: String = "",
) {
    val crs: Crs get() = Proj.byEpsg(epsg)
    fun nextId(): Long = (els.maxOfOrNull { it.id } ?: 0L) + 1

    /** Nombre para un elemento nuevo de [k]: «Calzada 3» si ya hay hasta la 2. */
    fun nextName(k: Kind): String {
        if (k == Kind.TEXT || k.ordinal > Kind.PIT.ordinal) return ""
        return numbered(k, lastNumber(k) + 1)
    }

    /** El número más alto de los de tipo [k] («Calzada 2» → 2); 0 si no hay. */
    fun lastNumber(k: Kind): Int = els.filter { it.kind == k }.mapNotNull { e -> e.name.removePrefix(k.prefix).trim().toIntOrNull() }.maxOrNull() ?: 0

    /** El nombre número [n] de tipo [k]: «P3», «Calzada 3». */
    fun numbered(k: Kind, n: Int): String = if (k == Kind.POINT) "P$n" else "${k.prefix} $n"

    /** La abscisa calculada de [p]: sobre el eje (alineamiento) más cercano, con ese eje. Nula si no hay ejes. */
    fun chainage(p: P): Pair<El, Geom.Chainage>? = els.filter { it.kind == Kind.AXIS }
        .mapNotNull { a -> Geom.chainage(Curves.of(a), a.k0, p)?.let { a to it } }.minByOrNull { kotlin.math.abs(it.second.off) }

    /** «K0+045,20 sobre «Eje 1», a 3,20 m a la izquierda» (lo que se calcula para [p]); nulo sin ejes. */
    fun chainageText(p: P): String? = chainage(p)?.let { (a, c) ->
        "${Geom.abscisa(c.k)} sobre «${a.name.ifBlank { "el eje" }}», a ${Geom.num(kotlin.math.abs(c.off))} m " +
            (if (c.off >= 0) "a la izquierda" else "a la derecha") + if (c.within) "" else " (fuera del eje)"
    }

    /** Abscisa de un elemento: la escrita a mano o, si no hay, la calculada en su primer punto (si cae a lo largo de un eje). */
    fun station(e: El): Double? = e.ks ?: e.pts.firstOrNull()?.let { chainage(it) }?.second?.takeIf { it.within }?.k
}

/** Una capa del plano (etapa 7): [aci] color de AutoCAD; [lt] tipo de línea ("" = continua o el de fábrica); [on] se ve; [locked] no se escoge. */
data class SkLayer(val name: String, val aci: Int = 7, val lt: String = "", val on: Boolean = true, val locked: Boolean = false)

/** El esquema en JSON (el archivo). Lo que se lee se corta con [Limits] y los números raros se vuelven 0. */
object SketchJson {
    /** 2 (0.17): elementos estructurales, alto/profundidad, abscisa a mano, datos del plano, papelera, plano recibido de fondo
     * («base», tarea 1.9) y la revisión emitida («issued», etapa 2). Lo nuevo solo se escribe si
     * tiene algo, así un esquema que no lo usa queda igual que antes; la 0.16 lee los de la v2 y se salta lo que no conoce. */
    const val VERSION = 2

    /** Sin «menos cero»: Android lo escribe «-0» y lo lee «0», y la huella de un plano emitido dejaba de coincidir (0.33.1). */
    internal fun f(v: Double) = if (v.isFinite()) v + 0.0 else 0.0

    /** Un elemento en JSON (también las piezas de un bloque, 0.19.0). */
    fun elJson(e: El): JSONObject {
        val p = JSONArray()
        for (q in e.pts) { p.put(f(q.x)); p.put(f(q.y)) }
        return JSONObject().put("id", e.id).put("k", e.kind.key).put("p", p).put("n", e.name)
            .put("w", f(e.w)).put("len", f(e.len)).put("lanes", e.lanes).put("berm", e.berm).put("bw", f(e.bw))
            .put("rot", f(e.rot)).put("step", f(e.step)).put("k0", f(e.k0)).put("h", f(e.h))
            .apply {
                if (e.d != 0.0) put("d", f(e.d)); e.ks?.let { put("ks", f(it)) }
                // Etapa 7: solo si tienen algo (un esquema que no los usa queda igual que antes).
                if (e.closed) put("cl", true); if (e.layer.isNotEmpty()) put("lay", e.layer); if (e.color != 0) put("col", e.color)
                if (e.lt.isNotEmpty()) put("lt", e.lt); if (e.lw != 0.0) put("lw", f(e.lw))
                if (e.u.isNotEmpty()) put("u", e.u); if (e.r > 0) put("r", f(e.r))
                if (e.parts.isNotEmpty()) put("parts", JSONArray().apply { for (q in e.parts) put(elJson(q)) })
                if (e.solid) put("3d", true); e.lv?.let { put("lv", f(it)) }
            }
    }

    fun write(s: Sketch): String {
        val els = JSONArray()
        for (e in s.els) els.put(elJson(e))
        val o = JSONObject().put("v", VERSION).put("id", s.id).put("title", s.title).put("project", s.project)
            .put("created", s.created).put("updated", s.updated).put("geo", s.geo).put("epsg", s.epsg).put("els", els)
        if (s.plan != PlanInfo()) o.put("plan", PlanJson.write(s.plan))
        if (s.deletedAt != 0L) o.put("deletedAt", s.deletedAt)
        if (s.photoId != 0L) o.put("photoId", s.photoId)
        if (s.reportId != 0L) o.put("reportId", s.reportId)
        s.base?.let { o.put("base", PlanBaseJson.write(it)) }
        s.groupId?.let { o.put("gid", it) }
        s.issued?.let { o.put("issued", IssuedJson.write(it)) }
        if (s.units.isNotEmpty()) o.put("unid", s.units)
        if (s.layers.isNotEmpty()) o.put("layers", JSONArray().apply {
            for (l in s.layers) put(JSONObject().put("n", l.name).put("c", l.aci).put("lt", l.lt).put("on", l.on).put("lk", l.locked))
        })
        return o.toString()
    }

    /** Las piezas de un bloque que se leen: a lo sumo estas (y sin bloques dentro de bloques). */
    const val MAX_PARTS = 5000

    /** Un elemento del JSON ([i]: su lugar, por si no trae id); nulo si no sirve o es de un tipo que no se conoce. */
    fun el(e: JSONObject, i: Int, nested: Boolean = false): El? {
        val k = Kind.of(e.optString("k")) ?: return null
        if (nested && k == Kind.INSERT) return null
        val p = e.optJSONArray("p") ?: JSONArray()
        val pts = (0 until p.length() / 2).map { P(fin(p.optDouble(2 * it)), fin(p.optDouble(2 * it + 1))) }
        if (pts.isEmpty()) return null
        val pa = if (k == Kind.INSERT) e.optJSONArray("parts") else null
        val parts = if (pa == null) emptyList() else (0 until minOf(pa.length(), MAX_PARTS)).mapNotNull { j -> pa.optJSONObject(j)?.let { el(it, j, true) } }
        if (k == Kind.INSERT && parts.isEmpty()) return null
        return El(e.optLong("id", i + 1L), k, pts, Limits.cut(e.optString("n"), Limits.SKETCH_TEXT),
            fin(e.optDouble("w")), fin(e.optDouble("len")), e.optInt("lanes", 2).coerceIn(1, 8), e.optBoolean("berm"),
            fin(e.optDouble("bw", 1.0)), fin(e.optDouble("rot")), fin(e.optDouble("step", 20.0)), fin(e.optDouble("k0")),
            fin(e.optDouble("h", 1.0)).takeIf { it > 0 } ?: 1.0, fin(e.optDouble("d")).coerceAtLeast(0.0),
            if (e.has("ks")) e.optDouble("ks").takeIf { it.isFinite() } else null,
            e.optBoolean("cl"), Limits.cut(e.optString("lay"), Limits.LABEL), e.optInt("col").coerceIn(0, 256),
            Limits.cut(e.optString("lt"), 32), fin(e.optDouble("lw")).coerceIn(0.0, 2.11), LenUnit.of(e.optString("u")).key,
            fin(e.optDouble("r")).coerceIn(0.0, 100_000.0), parts, e.optBoolean("3d"),
            if (e.has("lv")) e.optDouble("lv").takeIf { it.isFinite() }?.coerceIn(-10_000.0, 10_000.0) else null)
    }

    fun read(text: String): Sketch {
        val o = JSONObject(text)
        val a = o.optJSONArray("els") ?: JSONArray()
        val els = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { el(it, i) } }
        val la = o.optJSONArray("layers") ?: JSONArray()
        val layers = (0 until minOf(la.length(), 500)).mapNotNull { i ->
            val l = la.optJSONObject(i) ?: return@mapNotNull null
            val n = Limits.cut(l.optString("n"), Limits.LABEL).ifBlank { return@mapNotNull null }
            SkLayer(n, l.optInt("c", 7).coerceIn(1, 255), Limits.cut(l.optString("lt"), 32), l.optBoolean("on", true), l.optBoolean("lk"))
        }.distinctBy { it.name }
        return Sketch(o.optString("id"), Limits.cut(o.optString("title"), Limits.SKETCH_TITLE), Limits.cut(o.optString("project"), Limits.FOLDER),
            o.optLong("created"), o.optLong("updated"), o.optBoolean("geo"), Proj.byEpsg(o.optInt("epsg", Proj.NATIONAL.epsg)).epsg, els,
            PlanJson.read(o.optJSONObject("plan")), o.optLong("deletedAt").coerceAtLeast(0L), o.optLong("photoId"), o.optLong("reportId"),
            PlanBaseJson.read(o.optJSONObject("base")), o.optLong("gid").takeIf { it > 0 }, IssuedJson.read(o.optJSONObject("issued")), layers,
            LenUnit.of(o.optString("unid")).key)
    }

    private fun fin(v: Double) = if (v.isFinite()) v else 0.0
}
