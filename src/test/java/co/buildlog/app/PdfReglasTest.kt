package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/**
 * Reglas del PDF del informe que no necesitan Android (etapa 2, pasada de calidad): anchos de las columnas de una tabla, columnas
 * de números, signos que la letra del PDF no tiene y su equivalente, y la resolución de cada calidad.
 * Lo que dibuja PdfBox se prueba en el teléfono (PdfCalidadDeviceTest y el dorado PdfDoradoDeviceTest).
 */
class PdfReglasTest {
    /** 0.20.0: la letra de respaldo del PDF es la primera de la lista que el teléfono tenga; sin ninguna, nula (se avisa como antes). */
    @Test fun letraDelTelefono_laPrimeraQueExista() {
        val dir = kotlin.io.path.createTempDirectory("letras").toFile()
        try {
            val noto = java.io.File(dir, "NotoSans-Regular.ttf").apply { writeBytes(byteArrayOf(0)) }
            val roboto = java.io.File(dir, "Roboto-Regular.ttf").apply { writeBytes(byteArrayOf(0)) }
            val falta = java.io.File(dir, "RobotoStatic-Regular.ttf").path
            assertEquals(roboto, SystemFont.file(listOf(falta, roboto.path, noto.path)))
            assertEquals(noto, SystemFont.file(listOf(falta, noto.path)))
            assertNull(SystemFont.file(listOf(falta, dir.path))) // una carpeta no es una letra
        } finally { dir.deleteRecursively() }
    }

    /** Revisión final 0.20.0: una letra cuya licencia no deja incrustarla recortada no se usa (se perdería el PDF entero). */
    @Test fun letraDelTelefono_soloSiSuLicenciaLoDeja() {
        assertTrue(SystemFont.allows(0))        // instalable: Roboto y Noto
        assertTrue(SystemFont.allows(0x0008))   // editable
        assertFalse(SystemFont.allows(0x0002))  // restringida
        assertFalse(SystemFont.allows(0x0100))  // no se puede recortar
        assertFalse(SystemFont.allows(0x0200))  // solo como imagen
    }

    // Medidas falsas de la letra: 5 pt por letra en negrita (encabezado) y 4,5 en la normal (celdas).
    private val bold = { s: String -> s.length * 5f }
    private val reg = { s: String -> s.length * 4.5f }
    private val avail = 510.28f

    // ---------- lo de hoy, congelado ----------
    /** El peso de cada columna es el largo de su texto más largo (encabezado o celda), entre 6 y 40 letras. */
    @Test fun pesos_comoHoy() {
        val t = TableData(listOf("Aspecto", "Cumple", "Observación"), listOf(
            listOf("Uso de casco y chaleco", "Sí", "Todo el personal"), listOf("Señalización de la zanja", "No", "Falta cinta en el costado sur"),
            listOf("Orden y aseo", "Sí", "")))
        assertEquals(listOf(24f, 6f, 29f), PdfLayout.weights(t.cols, t.rows))
        assertEquals(listOf(6f, 40f), PdfLayout.weights(listOf("N", "x"), listOf(listOf("1", "y".repeat(90)))))
    }

    /** La lista de chequeo del dorado no tiene palabras que no quepan: los anchos quedan iguales a los de hoy (proporcionales). */
    @Test fun anchos_sinPalabrasLargas_igualQueHoy() {
        val cols = listOf("Aspecto", "Cumple", "Observación")
        val rows = listOf(listOf("Uso de casco y chaleco", "Sí", "Todo el personal"), listOf("Señalización de la zanja", "No", "Falta cinta en el costado sur"))
        val w = PdfLayout.colWidths(cols, rows, avail, headWord = bold, cellWord = reg)
        val today = listOf(24f, 6f, 29f).map { it / 59f * avail }
        for (k in 0..2) assertEquals(today[k], w[k], 0.01f)
    }

    // ---------- tablas ----------
    /** «Cantidad» se partía en «Cantida / d»: ninguna columna queda más angosta que su palabra más larga, y el total no cambia. */
    @Test fun anchos_ningunaPalabraPartida() {
        val cols = listOf("Ítem", "Descripción", "Und", "Cantidad", "Valor unitario", "Observación")
        val rows = (1..20).map { k -> listOf("$k", "Actividad de obra número $k con una descripción larga", "m²", "1$k,50", "$ 18.500", "Pendiente de medir") }
        val w = PdfLayout.colWidths(cols, rows, avail, headWord = bold, cellWord = reg)
        assertEquals(avail, w.sum(), 0.01f)
        assertTrue("Cantidad: ${w[3]}", w[3] >= bold("Cantidad") + 8f)
        assertTrue("Ítem: ${w[0]}", w[0] >= bold("Ítem") + 8f)
        assertTrue("Valor unitario: ${w[4]}", w[4] >= bold("unitario") + 8f)
        assertTrue("Observación: ${w[5]}", w[5] >= bold("Observación") + 8f)
        // La descripción, la más larga, sigue siendo la más ancha.
        assertEquals(w.indices.maxBy { w[it] }, 1)
    }

    /** Si las palabras más largas no caben todas juntas, se queda el reparto de hoy (proporcional). */
    @Test fun anchos_siNoCabenTodas_proporcional() {
        val cols = List(6) { "Encabezadomuylargo$it" }
        val rows = listOf(List(6) { "x" })
        val w = PdfLayout.colWidths(cols, rows, 300f, headWord = bold, cellWord = reg)
        val p = PdfLayout.weights(cols, rows).let { ws -> ws.map { it / ws.sum() * 300f } }
        for (k in 0..5) assertEquals(p[k], w[k], 0.01f)
    }

    /** Una palabra larguísima (un enlace) no se lleva la tabla: para el reparto cuenta como mucho 40 % del ancho. */
    @Test fun anchos_palabraLarguisimaLimitada() {
        val cols = listOf("Ítem", "Descripción", "Cantidad", "Enlace")
        val rows = listOf(listOf("1", "Actividad de obra con descripción muy larga de varias palabras", "2", "https://ejemplo.co/" + "a".repeat(200)))
        val w = PdfLayout.colWidths(cols, rows, avail, headWord = bold, cellWord = reg)
        assertTrue("Cantidad: ${w[2]}", w[2] >= bold("Cantidad") + 8f)
        assertEquals(avail, w.sum(), 0.01f)
    }

    /** Un número no se parte («$» en un renglón y «18.500» en otro): su columna mide al menos la celda entera. */
    @Test fun anchos_numerosEnteros() {
        val largo = "Actividad de obra con descripción muy larga de varias palabras y más palabras"
        val cols = listOf("Descripción", "Lugar", "Observación", "Valor")
        val rows = listOf(listOf(largo, largo, largo, "$ 1.218.500"))
        val w = PdfLayout.colWidths(cols, rows, avail, headWord = bold, cellWord = reg)
        assertTrue("Valor: ${w[3]}", w[3] >= reg("$ 1.218.500") + 8f)
    }

    @Test fun numeros() {
        for (s in listOf("13,75", "1.250,50", "$ 18.500", "$18.500", "-3", "92 %", "92%", "12 m", "3,5 m³", "20 cm", "45", "+2", "1,5 kg", "0"))
            assertTrue("«$s» es número", PdfLayout.isNumber(s))
        for (s in listOf("K0+120", "Sí", "08/12/2025", "", " ", "Todo el personal", "1/2", "Pendiente", "N.º 3", "m²", "12 m de largo", "Foto 3"))
            assertFalse("«$s» no es número", PdfLayout.isNumber(s))
    }

    /** Una columna es de números si todas sus celdas escritas lo son (el encabezado no cuenta; «—» tampoco). */
    @Test fun columnasDeNumeros() {
        val cols = listOf("Ítem", "Descripción", "Cantidad", "Cumple", "Valor")
        val rows = listOf(listOf("1", "Excavación", "13,75", "Sí", "$ 1.000"), listOf("2", "Relleno", "", "No", "—"), listOf("3", "Base 2", "110,00", "", "$ 25"))
        assertEquals(listOf(true, false, true, false, true), PdfLayout.numericCols(cols, rows))
        assertEquals(listOf(false), PdfLayout.numericCols(listOf("Vacía"), listOf(listOf(""), listOf("—"))))
    }

    // ---------- signos ----------
    /** Lo que la letra del PDF no tiene pero sí un equivalente de las letras de símbolos: se cambia antes de escribir. */
    @Test fun equivalentes() {
        assertEquals("✔ cumple, ✘ no cumple, ✔ revisado, ★", PdfLayout.prepare("✅ cumple, ❌ no cumple, ☑ revisado, ⭐"))
        // Δ griega → ∆ (incremento), μ griega → µ (micro), Ω griega u ohmio → Ω (ohmio): los códigos que tiene Symbol.
        assertEquals("\u2206h = 0,5 m; \u00B5 = 0,3; 10 \u2126 y 5 \u2126", PdfLayout.prepare("\u0394h = 0,5 m; \u03BC = 0,3; 10 \u03A9 y 5 \u2126"))
    }

    /** Signos invisibles (variación de emoji, unión de emojis, espacio de ancho cero) se quitan sin aviso; las tildes sueltas se pegan. */
    @Test fun invisiblesYTildes() {
        assertEquals("✔ listo", PdfLayout.prepare("✔️ listo"))
        assertEquals("ab", PdfLayout.prepare("a​b‍"))
        assertEquals("Señalización", PdfLayout.prepare("Señalización"))
        assertEquals("Texto normal: «sin» cambios € 1.000 · K0+120", PdfLayout.prepare("Texto normal: «sin» cambios € 1.000 · K0+120"))
    }

    /**
     * «Filtrar emojis» quitaba antes de armar el PDF rangos enteros que incluyen ✓ ✔ ✘ ★ →, que el PDF sí sabe escribir: una
     * lista de chequeo salía con las casillas vacías y sin aviso (auditoría 2026-12-13, n.º 15). Ya no se quita nada: con la
     * opción activa solo se deja de avisar lo que de todos modos no se puede escribir y es un emoji ([PdfLayout.isEmoji]).
     */
    @Test fun filtrarEmojis_soloCallaLosEmojis() {
        for (cp in listOf(0x1F477, 0x1F600, 0x2705, 0x2764, 0x1FAE0, 0x20E3)) assertTrue(Integer.toHexString(cp), PdfLayout.isEmoji(cp))
        // Otros alfabetos no son emojis: aunque no salgan, se avisan.
        for (cp in listOf(0x4E2D, 0x05D0, 0x0627, 'A'.code, 'ñ'.code)) assertFalse(Integer.toHexString(cp), PdfLayout.isEmoji(cp))
        // Los signos que el PDF escribe no se tocan al preparar el texto.
        assertEquals("✓ ✔ ✘ ★ →", PdfLayout.prepare("✓ ✔ ✘ ★ →"))
    }

    // ---------- calidad ----------
    /** Estándar pasa de 150 a 200 ppp (fotos más nítidas); las demás quedan como estaban. */
    @Test fun resolucionDeCadaCalidad() {
        assertEquals(200, PdfSettings(quality = "ESTANDAR").effDpi())
        assertEquals(300, PdfSettings(quality = "ALTA").effDpi())
        assertEquals(72, PdfSettings(quality = "PEQUENOS").effDpi())
        assertEquals(220, PdfSettings(quality = "PERSONALIZADA", dpi = 220).effDpi())
        assertEquals(400, PdfSettings(quality = "PERSONALIZADA", dpi = 900).effDpi())
        assertEquals(listOf(85, 75, 60, 70), listOf("ALTA", "ESTANDAR", "PEQUENOS", "PERSONALIZADA").map { PdfSettings(quality = it).effJpeg() })
    }
}
