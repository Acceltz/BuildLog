package co.buildlog.app.sketch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import co.buildlog.app.ui.Sw
import co.buildlog.app.ui.Tips

/** Las páginas de los ajustes del Esquema (0.19.0): cada una se abre aparte, como en Configuración y en la cámara. */
enum class SkPage(val title: String, val glyph: String) {
    CRS("Sistema de coordenadas", "pin"), LOOK("Vista y dibujo", "style"), HELPERS("Ayudas para dibujar", "osnap"),
    SNAPS("Imanes y cursor", "aim"), BLOCKS("Bloques y 3D", "cube3d"), ROADS("Norma de vías", "road"),
    EXPORT("Exportar", "export"), TUTORIAL("Tutorial", "check")
}

/**
 * Ajustes del modo Esquema (etapa 7): los del inicio (botón «Ajustes») y los de ⚙ en el editor son los mismos. Pedido del usuario:
 * «debe haber más opciones para configurar y editar el plano y el sistema de coordenadas, no me interesa solo poder ver 1 sistema y
 * que encima siempre se muestre». 0.19.0 (pedido del usuario: «los ajustes deben llevar el mismo estándar que la cámara y los ajustes
 * generales, no todas las opciones ahí metidas»): una lista de partes, cada una con su resumen, que se abre en su propia página.
 * [current]: el sistema del plano abierto y cómo cambiarlo (solo en el editor).
 */
@Composable
fun SketchSettingsList(current: Crs? = null, onChangeCrs: (() -> Unit)? = null, pad: androidx.compose.ui.unit.Dp = 16.dp) {
    val ctx = LocalContext.current
    val o = SketchPrefs.opts(ctx)
    var page by rememberSaveable { mutableStateOf<SkPage?>(null) }
    val open = page
    if (open == null) {
        Column(Modifier.fillMaxWidth()) {
            for (pg in SkPage.entries) ListItem(
                headlineContent = { Text(pg.title) },
                supportingContent = { Text(summary(pg, o, current, ctx)) },
                leadingContent = { SketchGlyph(pg.glyph, Modifier.size(24.dp), MaterialTheme.colorScheme.primary) },
                trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                modifier = Modifier.clickable { page = pg })
            Spacer(Modifier.height(24.dp))
        }
        return
    }
    BackHandler { page = null }
    Column(Modifier.fillMaxWidth().padding(horizontal = pad)) {
        Row(Modifier.fillMaxWidth().clickable { page = null }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(open.title, style = MaterialTheme.typography.titleLarge)
        }
        HorizontalDivider()
        SkPagePart(open, current, onChangeCrs)
        Spacer(Modifier.height(24.dp))
    }
}

/** El resumen de cada parte en la lista (lo que tiene puesto). */
private fun summary(p: SkPage, o: SketchPrefs.Opts, current: Crs?, ctx: android.content.Context): String = when (p) {
    SkPage.CRS -> (current?.let { "Este plano: ${it.short}. " } ?: "") + "Nuevos: " + (Proj.KNOWN.firstOrNull { it.epsg == o.newEpsg }?.short ?: "EPSG:${o.newEpsg}")
    SkPage.LOOK -> "Fondo ${o.bg.label.lowercase()}" + (if (o.grid) ", cuadrícula" else "") + (if (o.fills) ", rellenos" else "") +
        (if (o.names) ", nombres y medidas" else "")
    SkPage.HELPERS -> listOfNotNull("imán".takeIf { o.osnap }, "orto".takeIf { o.ortho }, "polar".takeIf { o.polar }, "lupa".takeIf { o.magnifier })
        .joinToString(", ").ifEmpty { "Todas apagadas" }.replaceFirstChar { it.uppercase() }
    SkPage.SNAPS -> "${o.snaps.size} imanes" + (if (o.planSnap) ", también al plano de fondo" else "") + if (o.aim) ", cursor separado" else ""
    SkPage.BLOCKS -> "Nuevos en " + (if (o.blocks3d) "3D" else "2D") + " · ${BlockLib.all(ctx).size} bloques propios"
    SkPage.ROADS -> "INVÍAS: vía ${RoadCat.of(o.normCat).label.lowercase()}, terreno ${Terrain.of(o.normTerrain).label.lowercase()}, ${o.normSpeed} km/h"
    SkPage.EXPORT -> if (o.blocks) "DXF con bloques de AutoCAD y atributos" else "DXF con líneas sueltas"
    SkPage.TUTORIAL -> listOfNotNull("frases".takeIf { Tips.on(ctx, Tips.K.PHRASES) }, "recorrido".takeIf { Tips.on(ctx, Tips.K.SKETCH_TOUR) })
        .joinToString(" y ").ifEmpty { "Apagado" }.replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkPagePart(page: SkPage, current: Crs?, onChangeCrs: (() -> Unit)?) {
    val ctx = LocalContext.current
    val o = SketchPrefs.opts(ctx)
    fun up(f: (SketchPrefs.Opts) -> SketchPrefs.Opts) = SketchPrefs.update(ctx, f)
    @Composable fun H(t: String) = Text(t, Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)
    @Composable fun Note(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    @Composable fun Check(label: String, v: Boolean, f: (Boolean) -> Unit) =
        Row(Modifier.fillMaxWidth().toggleable(v, onValueChange = f).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(v, null); Spacer(Modifier.width(8.dp)); Text(label)
        }
    Column(Modifier.fillMaxWidth()) {
        when (page) {
            SkPage.CRS -> {
                if (current != null && onChangeCrs != null) {
                    H("Este plano")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(current.short); Note("EPSG:${current.epsg}. El DXF y el LandXML salen en este sistema.") }
                        TextButton(onClick = onChangeCrs) { Text("Cambiar") }
                    }
                }
                H("Para los planos nuevos")
                for (c in Proj.KNOWN) Row(Modifier.fillMaxWidth().selectable(c.epsg == o.newEpsg) { up { it.copy(newEpsg = c.epsg) } }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(c.epsg == o.newEpsg, null); Spacer(Modifier.width(8.dp)); Text(c.short + if (c == Proj.NATIONAL) " (recomendado)" else "")
                }
                H("Ver las coordenadas en (al medir y al tocar un punto)")
                for ((key, label) in Coords.CHOICES) Check(label, key in o.views) { on ->
                    up { it.copy(views = (if (on) it.views + key else it.views - key).ifEmpty { setOf(key) }) }
                }
                H("En la pantalla")
                Sw("Mostrar el sistema del plano", o.showCrs) { v -> up { it.copy(showCrs = v) } }
                Sw("Mostrar las coordenadas del centro de la vista", o.showCenter) { v -> up { it.copy(showCenter = v) } }
                Sw("Planos nuevos sobre el mapa (si no, en metros locales)", o.newOnMap) { v -> up { it.copy(newOnMap = v) } }
            }
            SkPage.LOOK -> {
                H("Fondo")
                for (b in SketchPrefs.Bg.entries) Row(Modifier.fillMaxWidth().selectable(b == o.bg) { up { it.copy(bg = b) } }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(b == o.bg, null); Spacer(Modifier.width(8.dp)); Text(b.label)
                }
                Note("Con «Mapa», solo en los planos que van sobre el mapa; los demás van en papel.")
                H("Qué se ve")
                Sw("Rellenos de calzadas y andenes", o.fills) { v -> up { it.copy(fills = v) } }
                Sw("Nombres y medidas en el dibujo", o.names) { v -> up { it.copy(names = v) } }
                Sw("Plano de fondo en gris", o.planGray) { v -> up { it.copy(planGray = v) } }
                Sw("Cuadrícula", o.grid) { v -> up { it.copy(grid = v) } }
            }
            SkPage.HELPERS -> {
                H("Al poner puntos")
                Sw("Imán a objetos (extremos, puntos medios, centros…)", o.osnap) { v -> up { it.copy(osnap = v) } }
                Sw("Orto (solo líneas horizontales y verticales)", o.ortho) { v -> up { it.copy(ortho = v, polar = if (v) false else it.polar) } }
                Sw("Polar (ángulos cada 15°)", o.polar) { v -> up { it.copy(polar = v, ortho = if (v) false else it.ortho) } }
                Sw("Lupa al poner un punto", o.magnifier) { v -> up { it.copy(magnifier = v) } }
                Note("Cuáles imanes y el cursor separado del dedo: en «Imanes y cursor».")
            }
            SkPage.SNAPS -> SnapsSection()
            SkPage.BLOCKS -> {
                H("Al poner zapatas, columnas, vigas, pedestales, cajas y andenes")
                Sw("En 3D, con su volumen (si no, en 2D)", o.blocks3d) { v -> up { it.copy(blocks3d = v) } }
                Note("En 3D se ven con su ancho, largo y alto al inclinar la vista (cubo o dos dedos hacia arriba). Cada uno se puede " +
                    "cambiar después en sus medidas, con «En 3D», y ahí también el nivel de la base.")
                H("Bloques propios")
                Note("Tienes ${BlockLib.all(ctx).size}. Se crean en el plano («Obra › Crear bloque», con lo escogido) o se traen de un " +
                    "DXF o DWG («Obra › Traer bloques»), y se ponen, renombran o quitan en «Obra › Biblioteca».")
            }
            SkPage.ROADS -> {
                Note(RoadNorm.SOURCE + ". Lo que se escoja aquí lo usa «Medir › Revisar vía» y la ayuda del radio de las curvas.")
                H("Categoría")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in RoadCat.entries) FilterChip(c.key == o.normCat, onClick = { up { it.copy(normCat = c.key) } }, label = { Text(c.label) })
                }
                H("Terreno")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in Terrain.entries) FilterChip(t.key == o.normTerrain, onClick = { up { it.copy(normTerrain = t.key) } }, label = { Text(t.label) })
                }
                val cat = RoadCat.of(o.normCat)
                val range = RoadNorm.vtr(cat, Terrain.of(o.normTerrain))
                H("Velocidad de diseño (km/h) · la norma usa de ${range.first} a ${range.last}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in RoadNorm.speeds(cat)) FilterChip(s == o.normSpeed, onClick = { up { it.copy(normSpeed = s) } }, label = { Text("$s") })
                }
                RoadNorm.minRadius(o.normSpeed, cat)?.let { Note("Radio mínimo con ${o.normSpeed} km/h: $it m (peralte máximo ${cat.emax} %).") }
            }
            SkPage.EXPORT -> {
                H("DXF")
                Sw("Elementos como bloques de AutoCAD con atributos (DXF 2013)", o.blocks) { v -> up { it.copy(blocks = v) } }
                Note("Calzadas, andenes, ejes, zapatas, columnas, vigas, pedestales, cajas, lotes y mojones salen como bloques: en AutoCAD, doble " +
                    "clic cambia sus atributos. Apagado, salen como líneas sueltas (como antes). Los bloques propios salen como sus líneas y textos.")
            }
            SkPage.TUTORIAL -> {
                H("Ayudas en pantalla")
                Sw(Tips.K.PHRASES.label, Tips.on(ctx, Tips.K.PHRASES)) { Tips.set(ctx, Tips.K.PHRASES, it) }
                Sw(Tips.K.SKETCH_TOUR.label, Tips.on(ctx, Tips.K.SKETCH_TOUR)) { Tips.set(ctx, Tips.K.SKETCH_TOUR, it) }
                Note("Todo lo de Planos explicado: en el editor, «Más (⋮) › Ayuda».")
            }
        }
    }
}

/**
 * Los imanes a objetos y el cursor separado (0.19.0): en Ajustes y en «Herramienta › Cuáles imanes…».
 */
@Composable
fun SnapsSection() {
    val ctx = LocalContext.current
    val o = SketchPrefs.opts(ctx)
    fun up(f: (SketchPrefs.Opts) -> SketchPrefs.Opts) = SketchPrefs.update(ctx, f)
    Column(Modifier.fillMaxWidth()) {
        Text("Imanes a objetos", Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text("A qué se pega el punto cuando el dedo pasa cerca (con «Imán a objetos» puesto). Una marca verde dice a cuál se pegó.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (s in Snap.entries) {
            val on = s.key in o.snaps
            Row(Modifier.fillMaxWidth().toggleable(on) { v -> up { it.copy(snaps = if (v) it.snaps + s.key else it.snaps - s.key) } }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(on, null); Spacer(Modifier.width(8.dp))
                Column { Text(s.label); Text(s.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        Sw("También a las líneas del plano de fondo", o.planSnap) { v -> up { it.copy(planSnap = v) } }
        Sw("Cursor separado del dedo", o.aim) { v -> up { it.copy(aim = v) } }
        Text("Al arrastrar, la mira va un poco arriba del dedo para que no la tape: se suelta para poner el punto. Un toque sin " +
            "arrastrar lo pone donde se tocó.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
