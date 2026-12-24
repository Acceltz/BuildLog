package co.buildlog.app

import co.buildlog.app.sketch.PlanRef
import co.buildlog.app.ui.Checklist
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.20.0: la ficha `.json` que sube junto a cada PDF de informe (misma ruta, [TeamRules.jsonPath]). La app de escritorio de la
 * oficina lee con ella el informe sin abrir el PDF: proyecto, contrato, componentes, fecha, autor y rol, fotos, hallazgos, abscisas
 * y coordenadas. Campos en español sin tildes, como las columnas del escritorio; nada de rutas del teléfono (la foto, sus dibujos)
 * ni elementos de otros informes. No cuenta para la huella: subir la ficha no vuelve a subir ningún informe. Sin Android: se prueba
 * en el PC (FichaJsonTest).
 */
object ReportJson {
    /** Qué es este archivo, para que el escritorio lo reconozca. */
    const val FORMAT = "buildlog-informe"
    /** Versión de este formato: sube solo si un campo cambia de sentido o se quita (agregar campos no la sube). */
    const val VERSION = 1

    /**
     * La ficha del informe [r] con sus [items] (los de otros informes se ignoran). [pdf]: nombre del PDF tal como se sube;
     * [project]: el proyecto en la app; [folder]: su carpeta en Dropbox; [author] y [role]: quién sube (nombre en Equipo Dropbox y
     * rol del directorio, "" si no hay); [now]: cuándo se generó. [date]: la fecha de cada elemento (en la app, [ItemShare.date]:
     * las fotos viejas toman la del archivo); 0 o menos = no se sabe (null). [pdfMatches] = `informe.pdfAlDia`: el PDF es solo este
     * informe y se armó con estos mismos datos (falso si viene de «Mis exportaciones», junta otros informes o secciones, o llegaron
     * fotos después de armarlo: la ficha describe el informe al subir, no ese PDF). [key]: `informe.clave` ([Sync.reportKey]);
     * [before]: de qué viene un hallazgo que es seguimiento, por su `beforeId` (null: ya no está); [plan]: el número, el título y el
     * nombre del PDF de un plano emitido (null: no se pudo leer). JSON en UTF-8 con sangría de 2.
     */
    fun build(r: ReportE, items: List<ItemE>, pdf: String, project: String, folder: String, info: ProjectInfo,
              author: String, role: String, appVersion: String, appCode: Long, now: Long,
              zone: ZoneId = ZoneId.systemDefault(), date: (ItemE) -> Long = { it.createdAt }, pdfMatches: Boolean = true,
              key: String = "", before: (Long) -> Before? = { null }, plan: (PlanRef) -> Plan? = { null }): String {
        val its = items.filter { it.reportId == r.id }.sortedBy { it.position }
        val o = JSONObject()
        o.put("formato", FORMAT).put("version", VERSION)
        o.put("app", JSONObject().put("version", appVersion).put("versionCode", appCode))
        o.put("proyecto", project).put("carpeta", folder)
        // Los datos del proyecto, solo los que tienen algo (como se guardan en la app).
        fun add(k: String, v: String) { if (v.isNotBlank()) o.put(k, v.trim()) }
        add("contrato", info.contract); add("entidad", info.entity); add("contratista", info.contractor)
        add("interventoria", info.supervisor); add("municipio", info.town); add("sigla", info.code)
        val span = listOf("abscisaInicial" to info.from, "abscisaFinal" to info.to, "componente" to info.component).filter { it.second.isNotBlank() }
        if (span.isNotEmpty()) o.put("proyectoDatos", JSONObject().apply { for ((k, v) in span) put(k, v.trim()) })
        o.put("informe", JSONObject().put("id", r.id).put("clave", key).put("cerrado", time(r.closedAt, zone)).put("titulo", r.title)
            .put("fecha", DAY.withZone(zone).format(Instant.ofEpochMilli(r.createdAt))).put("pdf", pdf).put("pdfAlDia", pdfMatches)
            .put("componentes", JSONArray(r.tagList())))
        o.put("autor", author).put("rol", role)
        val photos = its.filter { it.type == "photo" }
        o.put("fotos", JSONArray(photos.map { i ->
            JSONObject().put("id", i.id).put("texto", text(i)).put("abscisa", i.station.trim())
                .put("lat", gps(i, i.lat)).put("lon", gps(i, i.lon)).put("fecha", time(date(i), zone)).put("hallazgo", i.status)
                .put("antes", if (i.beforeId != 0L) i.beforeId else JSONObject.NULL)
        }))
        // Lo marcado como hallazgo, foto o texto; las fotos de un texto son las de su fila (parentId).
        o.put("hallazgos", JSONArray(its.filter { it.status.isNotEmpty() }.map { i ->
            val shots = if (i.type == "photo") listOf(i.id) else photos.filter { it.parentId == i.id }.map { it.id }
            JSONObject().put("id", i.id).put("estado", i.status).put("componente", i.kind.substringBefore('|', ""))
                .put("tipo", i.kind.substringAfter('|')).put("texto", text(i)).put("abscisa", i.station.trim())
                .put("lat", gps(i, i.lat)).put("lon", gps(i, i.lon)).put("fotos", JSONArray(shots))
                .put("antes", (if (i.beforeId != 0L) before(i.beforeId) else null)
                    ?.let { JSONObject().put("clave", it.key).put("informe", it.report).put("hallazgo", i.beforeId) } ?: JSONObject.NULL)
                .put("historial", JSONArray(FindingTrail.parse(i.trail).map { e ->
                    JSONObject().put("estado", e.status).put("fecha", time(e.at, zone)).put("quien", e.by)
                }))
        }))
        o.put("textos", JSONArray(its.filter { it.type == "text" && (it.title.isNotBlank() || it.body.isNotBlank()) }.map { i ->
            JSONObject().put("id", i.id).put("titulo", i.title.trim()).put("texto", i.body.trim())
        }))
        o.put("tablas", JSONArray(its.filter { it.type == "table" }.map { i ->
            val t = TableData.parse(i.body)
            JSONObject().put("id", i.id).put("tipo", if (Checklist.isChecklist(t)) "chequeo" else "tabla").put("titulo", i.title.trim())
                .put("encabezados", JSONArray(t.cols)).put("filas", JSONArray(t.rows.map { JSONArray(it) }))
        }))
        o.put("planos", JSONArray(its.filter { it.type == "sketch" }.mapNotNull { i -> PlanRef.parse(i.body)?.let { i to it } }.map { (i, ref) ->
            val p = plan(ref)
            JSONObject().put("numero", p?.number ?: "").put("titulo", p?.title ?: i.title.trim()).put("revision", ref.rev).put("archivo", p?.file ?: JSONObject.NULL)
        }))
        o.put("generado", time(now, zone))
        return o.toString(2)
    }

    /** El informe donde está el hallazgo de antes: su clave y su número. */
    class Before(val key: String, val report: Long)
    class Plan(val number: String, val title: String, val file: String)

    /** Lo escrito en el elemento: el título y, debajo, la nota (foto) o el texto (en una tabla o un plano, `body` no es texto). */
    private fun text(i: ItemE) = listOf(i.title, when (i.type) { "photo" -> i.note; "text" -> i.body; else -> "" })
        .map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /** [d] (la latitud o la longitud de [i]) o null: sin las dos no hay punto, como en la app; NaN o infinito no son JSON. */
    private fun gps(i: ItemE, d: Double?): Any =
        if (listOf(i.lat, i.lon).all { it != null && it.isFinite() }) d!! else JSONObject.NULL

    private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
    private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT)

    /** Fecha y hora ISO con la zona del teléfono («2026-12-14T08:30:00-05:00»); null si no se sabe. */
    private fun time(t: Long, zone: ZoneId): Any = if (t <= 0) JSONObject.NULL else ISO.withZone(zone).format(Instant.ofEpochMilli(t))
}
