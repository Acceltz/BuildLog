package co.buildlog.app

import android.content.Context

data class PdfSettings(
    val paper: String = "A4", val portrait: Boolean = false, val cover: Boolean = true,
    val quality: String = "ESTANDAR", val dpi: Int = 150, val jpeg: Int = 70,
    val texts: Boolean = true, val photos: Boolean = true, val notes: Boolean = true, val noEmoji: Boolean = false,
    /**
     * FOUR/THREE/TWO = filas con la foto a la izquierda y el texto al lado; GRID = cuadrícula 2×2 con el texto debajo;
     * SIDE = 2 fotos lado a lado en página horizontal; FULL = una foto por página.
     */
    val layout: String = "FOUR", val table: Boolean = true,
    /** Pie con «Página X de Y» (si no, solo «Página X»). */
    val pageTotal: Boolean = true,
    /** Qué sale junto a cada foto. */
    val photoNumber: Boolean = true, val photoTitle: Boolean = true, val photoDate: Boolean = false,
    /** Etiqueta de las fotos («Foto 1», «Registro 1»…). */
    val photoLabel: String = "Foto",
    /** Abscisa / ubicación: cómo se llama («Abscisa», «Ubicación», «PR»…) y si sale junto a la foto; GPS junto a la foto. */
    val stationLabel: String = "Abscisa", val photoStation: Boolean = true, val photoGps: Boolean = false,
    /** Marca sobre la foto (antes «sello»; la misma de la cámara) y qué lleva: fecha, carpeta, abscisa y GPS. */
    val stamp: Boolean = false, val stampDate: Boolean = true, val stampGroup: Boolean = true,
    val stampStation: Boolean = true, val stampGps: Boolean = true,
    /** Fotos de seguimiento junto a su «antes»; tabla de hallazgos al final del informe. */
    val pairs: Boolean = true, val findingsTable: Boolean = true,
    // Desde aquí, lo nuevo de la marca (2.6). Van después de findingsTable y cuentan en la huella solo si no están de fábrica
    // (Sync.settingsKey con markExtras). Una opción nueva: agregarla también en markExtras y en SettingsStore.
    /** Más líneas de la marca. De fábrica solo la dirección (las fotos de antes no tienen: su marca no cambia). */
    val markReport: Boolean = false, val markTags: Boolean = false, val markTitle: Boolean = false, val markNote: Boolean = false,
    val markPerson: Boolean = false, val markCompany: Boolean = false, val markAddress: Boolean = true, val markAlt: Boolean = false,
    val markHeading: Boolean = false, val markNumber: Boolean = false, val markCustom: Boolean = false,
    /** Texto propio de la marca (línea «Texto»). */
    val markText: String = "",
    /** Formato de la fecha: D = 12/12/2026 08:30, T = 12 dic 2026 8:30 a. m., ISO = 2026-12-12 08:30. */
    val markDateFmt: String = "D",
    /** Orden de las líneas: claves de [Stamp.LINES] separadas por coma; "" = el de fábrica. */
    val markOrder: String = "",
    /** Posición: T, M o B (arriba, en medio, abajo) y L, C o R (izquierda, centro, derecha). */
    val markPos: String = "BR",
    /** Tamaño de la letra (XS, S, M, L, XL) y su color (W blanco, Y amarillo, K negro). */
    val markSize: String = "M", val markColor: String = "W",
    /** Recuadro: color (K negro, W blanco, B azul, Y amarillo) y opacidad de 0 a 100 (0 = sin recuadro, letra con sombra). */
    val markBg: String = "K", val markBgAlpha: Int = 63,
    /** Margen con el borde de la foto (false = pegada al borde). */
    val markMargin: Boolean = true,
    /** Logo de la empresa en la marca: si va, tamaño (S, M, L) y opacidad de 0 a 100. */
    val markLogo: Boolean = false, val markLogoSize: String = "M", val markLogoAlpha: Int = 100,
    /**
     * Lo nuevo de la marca que trajo SelloCam (plantilla, letra, fecha y hora, coordenadas, Este/Norte, minimapa, numeración):
     * «clave=valor;…» de [co.buildlog.app.camera.MarkDesign], solo lo que no está de fábrica. No va en [markExtras]: la huella lo
     * suma aparte y solo si no está vacío.
     */
    val markDesign: String = "",
) {
    fun label() = photoLabel.trim().ifBlank { "Foto" }
    fun stationLbl() = stationLabel.trim().ifBlank { "Abscisa" }
    /** Resolución de las fotos en el PDF. Estándar pasó de 150 a 200 ppp en la pasada de calidad del PDF (etapa 2): las fotos se veían blandas. */
    fun effDpi() = when (quality) { "ALTA" -> 300; "ESTANDAR" -> 200; "PEQUENOS" -> 72; else -> dpi.coerceIn(72, 400) }
    fun effJpeg() = when (quality) { "ALTA" -> 85; "ESTANDAR" -> 75; "PEQUENOS" -> 60; else -> jpeg.coerceIn(50, 100) }

    /** Las opciones agregadas después de findingsTable, con su nombre: van a la huella si no están de fábrica y a SettingsStore. */
    fun markExtras(): List<Pair<String, Any>> = listOf(
        "markReport" to markReport, "markTags" to markTags, "markTitle" to markTitle, "markNote" to markNote, "markPerson" to markPerson,
        "markCompany" to markCompany, "markAddress" to markAddress, "markAlt" to markAlt, "markHeading" to markHeading,
        "markNumber" to markNumber, "markCustom" to markCustom, "markText" to markText, "markDateFmt" to markDateFmt,
        "markOrder" to markOrder, "markPos" to markPos, "markSize" to markSize, "markColor" to markColor, "markBg" to markBg,
        "markBgAlpha" to markBgAlpha, "markMargin" to markMargin, "markLogo" to markLogo, "markLogoSize" to markLogoSize,
        "markLogoAlpha" to markLogoAlpha,
    )
}

object SettingsStore {
    private fun p(c: Context) = c.getSharedPreferences("pdf", Context.MODE_PRIVATE)
    fun load(c: Context): PdfSettings = p(c).let {
        val d = PdfSettings()
        PdfSettings(
            it.getString("paper", d.paper)!!, it.getBoolean("portrait", d.portrait), it.getBoolean("cover", d.cover),
            it.getString("quality", d.quality)!!, it.getInt("dpi", d.dpi), it.getInt("jpeg", d.jpeg),
            it.getBoolean("texts", true), it.getBoolean("photos", true), it.getBoolean("notes", true), it.getBoolean("noEmoji", false),
            it.getString("layout", d.layout)!!, it.getBoolean("table", d.table), it.getBoolean("pageTotal", d.pageTotal),
            it.getBoolean("photoNumber", d.photoNumber), it.getBoolean("photoTitle", d.photoTitle), it.getBoolean("photoDate", d.photoDate),
            it.getString("photoLabel", d.photoLabel)!!,
            it.getString("stationLabel", d.stationLabel)!!, true, it.getBoolean("photoGps", d.photoGps),
            it.getBoolean("stamp", d.stamp), it.getBoolean("stampDate", d.stampDate), it.getBoolean("stampGroup", d.stampGroup),
            // La abscisa de la marca vuelve a tener interruptor (2.6) con otra clave: «stampStation» puede traer un «no» de antes de la 2.2.
            it.getBoolean("markStation", d.stampStation), it.getBoolean("stampGps", d.stampGps),
            it.getBoolean("pairs", d.pairs), it.getBoolean("findingsTable", d.findingsTable),
        ).copy(
            markReport = it.getBoolean("markReport", d.markReport), markTags = it.getBoolean("markTags", d.markTags),
            markTitle = it.getBoolean("markTitle", d.markTitle), markNote = it.getBoolean("markNote", d.markNote),
            markPerson = it.getBoolean("markPerson", d.markPerson), markCompany = it.getBoolean("markCompany", d.markCompany),
            markAddress = it.getBoolean("markAddress", d.markAddress), markAlt = it.getBoolean("markAlt", d.markAlt),
            markHeading = it.getBoolean("markHeading", d.markHeading), markNumber = it.getBoolean("markNumber", d.markNumber),
            markCustom = it.getBoolean("markCustom", d.markCustom), markText = it.getString("markText", d.markText)!!,
            markDateFmt = it.getString("markDateFmt", d.markDateFmt)!!, markOrder = it.getString("markOrder", d.markOrder)!!,
            markPos = it.getString("markPos", d.markPos)!!, markSize = it.getString("markSize", d.markSize)!!,
            markColor = it.getString("markColor", d.markColor)!!, markBg = it.getString("markBg", d.markBg)!!,
            markBgAlpha = it.getInt("markBgAlpha", d.markBgAlpha), markMargin = it.getBoolean("markMargin", d.markMargin),
            markLogo = it.getBoolean("markLogo", d.markLogo), markLogoSize = it.getString("markLogoSize", d.markLogoSize)!!,
            markLogoAlpha = it.getInt("markLogoAlpha", d.markLogoAlpha), markDesign = it.getString("markDesign", d.markDesign)!!,
        )
    }
    fun save(c: Context, s: PdfSettings) = p(c).edit()
        .putString("paper", s.paper).putBoolean("portrait", s.portrait).putBoolean("cover", s.cover)
        .putString("quality", s.quality).putInt("dpi", s.dpi).putInt("jpeg", s.jpeg)
        .putBoolean("texts", s.texts).putBoolean("photos", s.photos).putBoolean("notes", s.notes)
        .putBoolean("noEmoji", s.noEmoji).putString("layout", s.layout).putBoolean("table", s.table)
        .putBoolean("pageTotal", s.pageTotal).putBoolean("photoNumber", s.photoNumber).putBoolean("photoTitle", s.photoTitle)
        .putBoolean("photoDate", s.photoDate).putString("photoLabel", s.photoLabel)
        .putString("stationLabel", s.stationLabel).putBoolean("photoStation", s.photoStation).putBoolean("photoGps", s.photoGps)
        .putBoolean("stamp", s.stamp).putBoolean("stampDate", s.stampDate).putBoolean("stampGroup", s.stampGroup)
        .putBoolean("markStation", s.stampStation).putBoolean("stampGps", s.stampGps)
        .putBoolean("pairs", s.pairs).putBoolean("findingsTable", s.findingsTable)
        .also { e ->
            for ((k, v) in s.markExtras()) when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); else -> e.putString(k, v.toString()) }
            e.putString("markDesign", s.markDesign)
        }.apply()
}
