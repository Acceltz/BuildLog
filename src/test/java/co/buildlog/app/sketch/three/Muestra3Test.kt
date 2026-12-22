package co.buildlog.app.sketch.three

import co.buildlog.app.sketch.landxml.LandContours
import co.buildlog.app.sketch.landxml.LandXmlReader
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * Deja en `build/tmp/tres-d/` (fuera de git) la vía de prueba en 3D, con los programas de la tarjeta gráfica y la cámara de verdad, para
 * mirarla en el navegador con `tools/tres-d/ver.html`: así se comprueba el dibujo sin un teléfono.
 */
class Muestra3Test {
    init { LandXmlReader.newParser = { org.kxml2.io.KXmlParser() } }

    @Test fun superficieGrande_seArmaYSeTocaRapido() {
        val f = File("build/tmp/landxml-muestra/superficie-grande.xml")
        assumeTrue(f.exists())
        val d = f.inputStream().use { LandXmlReader.read(it) }
        val t0 = System.nanoTime(); val s = LandScene.build(d); val t1 = System.nanoTime()
        assertTrue(s.triangles > 300_000)
        val h = Pick3.at(s, Camera3.open(s, 1080, 2000), 540.0, 1000.0, 20.0) { true }; val t2 = System.nanoTime()
        println("superficie grande: ${s.triangles} triángulos, escena ${(t1 - t0) / 1_000_000} ms, toque ${(t2 - t1) / 1_000_000} ms")
        assertTrue(h != null); assertTrue((t2 - t0) / 1e9 < 10)
    }

    @Test fun viaDePrueba() {
        val f = File("build/tmp/landxml-muestra/via-de-prueba.xml")
        assumeTrue(f.exists())
        val s = f.inputStream().use { LandScene.build(LandXmlReader.read(it)) }
        assertTrue(s.triangles > 100)
        val dir = File("build/tmp/tres-d").apply { mkdirs() }
        fun q(t: String) = "\"" + t.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
        fun b64(n: Int, put: (ByteBuffer) -> Unit) = q(Base64.getEncoder().encodeToString(ByteBuffer.allocate(4 * n).order(ByteOrder.LITTLE_ENDIAN).also(put).array()))
        val w = 540; val h = 960
        val step = LandContours.interval(s.zMin.toDouble(), s.zMax.toDouble())
        fun frame(c: Camera3, ramp: Boolean, dark: Boolean, glass: Boolean = false) = "{\"m\":${c.matrix(s.full).toList()},\"t\":[${c.tx},${c.ty},${c.tz}],\"ex\":${c.ex},\"pull\":${c.pull(s.full)},\"near\":${c.dist * 0.01}," +
            "\"ramp\":$ramp,\"dark\":$dark,\"glass\":$glass,\"step\":$step,\"base\":${Gl3.base(s.oz, step)},\"labels\":[" + s.labels.mapNotNull { l ->
                val o = DoubleArray(3); if (c.project(l.x.toDouble(), l.y.toDouble(), l.z.toDouble(), o)) "[${o[0]},${o[1]},${q(l.text)}]" else null }.joinToString(",") + "]}"
        val a = Camera3.open(s, w, h)
        val st = s.labels.first { it.text == "K1+200" }
        val frames = listOf(frame(a, true, false), frame(a.tall(5.0).fit(s.box), true, true), frame(a.look(st.x.toDouble(), st.y.toDouble(), st.z.toDouble()).copy(dist = 60.0), false, false, true),
            frame(a.look(st.x.toDouble(), st.y.toDouble(), st.z.toDouble()).copy(dist = 40.0, pitch = 84.0, bearing = 100.0), false, true))
        val parts = s.parts.map { p -> "{\"layer\":${q(s.layers[p.layer].name)},\"on\":${s.layers[p.layer].on},\"kind\":\"${p.kind}\",\"ramp\":${p.ramp},\"width\":${p.width},\"v\":" + b64(p.v.size) { b -> p.v.forEach { b.putFloat(it) } } +
            ",\"i\":" + (p.idx?.let { x -> b64(x.size) { b -> x.forEach { b.putInt(it) } } } ?: "null") + "}" }
        val sh = with(Shaders3) { mapOf("TRIS" to listOf(TRIS_V, TRIS_F), "LINES" to listOf(LINES_V, LINES_F), "POINTS" to listOf(POINTS_V, POINTS_F)) }
        File(dir, "escena.json").writeText("{\"w\":$w,\"h\":$h,\"range\":[${s.zMin},${s.zMax}],\"colors\":${LandContours.RAMP.toList()},\"notes\":[${s.notes.joinToString(",") { q(it) }}]," +
            "\"shaders\":{" + sh.entries.joinToString(",") { "\"${it.key}\":[${q(it.value[0])},${q(it.value[1])}]" } + "},\"frames\":$frames,\"parts\":$parts}")
    }
}
