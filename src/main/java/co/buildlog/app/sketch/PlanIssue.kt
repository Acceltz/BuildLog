package co.buildlog.app.sketch

import co.buildlog.app.ItemE
import co.buildlog.app.Limits
import org.json.JSONObject
import java.security.MessageDigest

/** Un plano dentro de un informe: el elemento con type = "sketch" guarda en body «<id>#<rev>» (la revisión emitida que lleva). */
data class PlanRef(val id: String, val rev: Int) {
    val body get() = "$id#$rev"

    companion object {
        /** Solo letras, números, «_» y «-» en el id (es el nombre del archivo): lo demás no es un plano. */
        private val RE = Regex("^([A-Za-z0-9_-]{1,64})#(\\d{1,4})$")
        fun parse(body: String): PlanRef? = RE.matchEntire(body.trim())?.let { m ->
            m.groupValues[2].toInt().takeIf { it >= 1 }?.let { PlanRef(m.groupValues[1], it) }
        }
    }
}

/** Quién firma el rótulo: autor, empresa, cargo y matrícula (los de Configuración al emitir). */
data class Signer(val author: String = "", val company: String = "", val role: String = "", val license: String = "")

/**
 * La última revisión emitida: su número, la huella del dibujo al emitir ([PlanIssue.key]), cuándo se emitió y quién firma [by]
 * (nulo en los emitidos de antes: usan lo de hoy).
 */
data class Issued(val rev: Int, val key: String, val at: Long, val by: Signer? = null)

/** El campo «issued» del JSON del esquema (solo si se emitió alguna vez; lo raro se descarta). */
object IssuedJson {
    fun write(i: Issued): JSONObject = JSONObject().put("rev", i.rev).put("key", i.key).put("at", i.at).also { o ->
        i.by?.let { o.put("author", it.author).put("company", it.company).put("role", it.role).put("license", it.license) }
    }
    fun read(o: JSONObject?): Issued? {
        if (o == null) return null
        val rev = o.optInt("rev")
        val key = o.optString("key")
        if (rev < 1 || rev > 9999 || key.isBlank() || key.length > 64) return null
        fun cut(k: String) = Limits.cut(o.optString(k), PLAN_FIELD)
        val by = if (o.has("author") || o.has("company")) Signer(cut("author"), cut("company"), cut("role"), cut("license")) else null
        return Issued(rev, key, o.optLong("at").coerceAtLeast(0L), by)
    }
}

/**
 * Estados del plano (etapa 2, carpetas-y-planos.md B.2): **Borrador** (se edita libre; la marquilla dice «BORRADOR») y
 * **Emitido · Rev N** (congelado: la copia queda en files/esquemas/<id>.r<N>.rev). Un plano emitido que se cambia vuelve a ser
 * borrador, el de la Rev N+1; si se deshace el cambio vuelve a ser la Rev N. Al informe solo entra lo emitido («<id>#<N>»):
 * así un informe cerrado o subido nunca cambia solo.
 */
object PlanIssue {
    /**
     * Huella de lo que se ve en el plano: título, proyecto, sistema, dibujo, datos de la marquilla y plano de fondo. No cuentan
     * las fechas, la papelera, la foto ni el informe de origen, ni el propio estado (ni lo que se agregue después al JSON fuera
     * de esta lista: cada campo nuevo del esquema queda fuera hasta que se decida que cambia el plano). Del plano de fondo
     * tampoco cuentan la opacidad, las capas visibles, el recorte ni los planos pegados a sus referencias externas (0.24.0) ni lo que se dijo de sus superficies (0.28.0) ni contra qué se compara lo construido (0.30.0): no salen
     * en el PDF, el DXF ni el LandXML (auditoría 2026-12-13).
     */
    fun key(s: Sketch): String {
        return MessageDigest.getInstance("SHA-256").digest(SketchJson.write(counted(s)).toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
    }

    /** Lo de [s] que cuenta en la huella: mientras sea lo mismo, no hay que volver a sacarla. */
    fun counted(s: Sketch): Sketch =
        // Las capas propias del plano cambian el PDF y el DXF (ocultas, color, tipo): cuentan (auditoría 2026-12-14, hallazgo 7). Sin
        // capas propias el JSON no las escribe, así que la huella de lo ya emitido no cambia.
        Sketch(s.id, s.title, s.project, geo = s.geo, epsg = s.epsg, els = s.els, plan = s.plan,
            base = s.base?.copy(vis = emptyMap(), lock = emptySet(), freeze = emptySet(), alpha = KEY_ALPHA, clip = null,
                xrefs = emptyMap(), roles = emptyMap(), built = emptyMap()), layers = s.layers)

    /** La opacidad fija con que el plano de fondo entra en la huella (la de fábrica). */
    private const val KEY_ALPHA = 0.8f

    /** Borrador: nunca se emitió, o cambió después de emitir. */
    fun isDraft(s: Sketch): Boolean = s.issued?.let { it.key != key(s) } ?: true

    /** La revisión emitida que se puede meter en un informe; nula si nunca se emitió. */
    fun issuedRev(s: Sketch): Int? = s.issued?.rev

    /** «Borrador», «Borrador · Rev 2» (cambiado después de emitir la 1) o «Emitido · Rev 1». */
    fun label(s: Sketch): String {
        val i = s.issued ?: return "Borrador"
        return if (isDraft(s)) "Borrador · Rev ${i.rev + 1}" else "Emitido · Rev ${i.rev}"
    }

    /**
     * El número de la próxima emisión. Un esquema de antes con revisiones escritas a mano (Rev 1, Rev 2) confirma la última; y
     * nunca se repite un número que ya tiene copia congelada ([lastFrozen]): la copia de un informe no puede cambiar.
     */
    fun nextRev(s: Sketch, lastFrozen: Int = 0): Int {
        val done = s.issued?.rev ?: ((s.plan.revs.maxOfOrNull { it.n } ?: 1) - 1)
        return maxOf(done, lastFrozen) + 1
    }

    /**
     * Emite [s]: la Rev N con fecha [date] («dd/MM/aaaa») y [desc] (vacío = «Primera emisión» o lo que ya decía esa revisión),
     * el propósito (el borrador no es un propósito), la huella y quién firma ([by]). [now] queda como fecha del plano.
     */
    fun issue(s: Sketch, purpose: Purpose, desc: String, date: String, now: Long, lastFrozen: Int = 0, by: Signer? = null): Sketch {
        val n = nextRev(s, lastFrozen)
        val old = s.plan.revs.lastOrNull { it.n == n }
        val d = Limits.cut(desc.trim(), PLAN_FIELD).ifBlank { old?.desc?.takeIf { it.isNotBlank() } ?: if (n == 1) "Primera emisión" else "Cambios" }
        val p = if (purpose == Purpose.DRAFT) Purpose.RECORD else purpose
        val plan = s.plan.copy(purpose = p.key, revs = (s.plan.revs.filter { it.n < n } + Rev(n, date, d)).takeLast(50))
        val t = s.copy(plan = plan, updated = now)
        return t.copy(issued = Issued(n, key(t), now, by))
    }

    /**
     * Quién firma el rótulo de [s]: el guardado al emitir mientras el plano no sea borrador (la copia congelada no cambia si
     * después se cambia la empresa en Configuración); si no, o si se emitió antes de guardarlo, [today].
     */
    fun signer(s: Sketch, today: Signer): Signer = s.issued?.by?.takeIf { !isDraft(s) } ?: today

    /** Para «Duplicar»: la copia es otro plano, en borrador, sin número ni revisiones (lo demás de la marquilla sigue). */
    fun forCopy(s: Sketch): Sketch = s.copy(issued = null, plan = s.plan.copy(number = "", revs = emptyList()))

    /** La revisión emitida de [s] si es más nueva que la que lleva el informe ([ref]): «Hay Rev 2 · Actualizar». */
    fun newer(ref: PlanRef, s: Sketch?): Int? = s?.issued?.rev?.takeIf { it > ref.rev }

    /** Los elementos de informe que llevan este plano (cualquier revisión). */
    fun usedIn(items: List<ItemE>, id: String): List<ItemE> = items.filter { it.type == "sketch" && PlanRef.parse(it.body)?.id == id }
}
