package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Fotos verticales con la orientación EXIF 5, 6 y 7 (giradas y espejadas): al importarlas ([Img.import]) quedan derechas
 * (auditoría 2026-12-13, menores: no había prueba). Cada una es un JPEG de 40 × 20 con un cuadro rojo en la esquina que, vista
 * derecha, queda arriba a la izquierda; al importarla debe medir 20 × 40 con el rojo arriba a la izquierda y lo demás blanco.
 * Contexto aislado (archivos en cache/prueba-exif).
 */
@RunWith(AndroidJUnit4::class)
class FotosDerechasDeviceTest {
    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private lateinit var root: File
    private lateinit var c: Isolated

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-exif").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
    }

    @After fun tearDown() { root.deleteRecursively() }

    /** El JPEG tal como lo guarda la cámara (40 × 20), con el cuadro rojo en x0..x0+9, y0..y0+9, y la orientación [orient]. */
    private fun raw(orient: Int, x0: Int, y0: Int): File {
        val b = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.WHITE)
            drawRect(x0.toFloat(), y0.toFloat(), x0 + 10f, y0 + 10f, Paint().apply { color = Color.RED })
        }
        val f = File(root, "exif$orient.jpg")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        ExifInterface(f.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, orient.toString()); saveAttributes() }
        return f
    }

    private fun red(p: Int) = Color.red(p) > 180 && Color.green(p) < 110 && Color.blue(p) < 110
    private fun white(p: Int) = Color.red(p) > 200 && Color.green(p) > 200 && Color.blue(p) > 200

    @Test fun exif5_6y7_salenDerechas() {
        // Dónde está en el archivo la esquina que, vista derecha, queda arriba a la izquierda:
        // 5 (trasponer): arriba a la izquierda; 6 (girar 90° a la derecha): abajo a la izquierda; 7 (trasversa): abajo a la derecha.
        for ((orient, at) in listOf(5 to (0 to 0), 6 to (0 to 10), 7 to (30 to 10))) {
            val name = Img.import(c, Uri.fromFile(raw(orient, at.first, at.second)))
            assertNotNull("EXIF $orient: no se importó", name)
            val b = BitmapFactory.decodeFile(Img.file(c, name!!).path)
            assertEquals("EXIF $orient: ancho", 20, b.width)
            assertEquals("EXIF $orient: alto", 40, b.height)
            assertTrue("EXIF $orient: el rojo no quedó arriba a la izquierda", red(b.getPixel(4, 4)))
            for ((x, y) in listOf(15 to 4, 4 to 35, 15 to 35))
                assertTrue("EXIF $orient: ($x, $y) debía ser blanco: ${Integer.toHexString(b.getPixel(x, y))}", white(b.getPixel(x, y)))
        }
    }
}
