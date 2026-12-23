package co.buildlog.app.sketch

import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import co.buildlog.app.*
import co.buildlog.app.ui.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- dibujos de los botones ----------

/** Dibujos de las herramientas del esquema (la app no trae la librería grande de íconos). */
@Composable
fun SketchGlyph(kind: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val sw = w * 0.08f
        val st = Stroke(width = sw, cap = StrokeCap.Round)
        fun o(x: Float, y: Float) = Offset(w * x, h * y)
        fun ln(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = sw, fx: PathEffect? = null) =
            drawLine(color, o(x1, y1), o(x2, y2), width, StrokeCap.Round, fx)
        when (kind) {
            "select" -> {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.26f, h * 0.1f); lineTo(w * 0.26f, h * 0.8f); lineTo(w * 0.42f, h * 0.65f); lineTo(w * 0.55f, h * 0.92f)
                    lineTo(w * 0.66f, h * 0.87f); lineTo(w * 0.53f, h * 0.6f); lineTo(w * 0.76f, h * 0.6f); close()
                }
                drawPath(p, color)
            }
            "line" -> { ln(0.15f, 0.82f, 0.85f, 0.18f); drawCircle(color, w * 0.09f, o(0.15f, 0.82f)); drawCircle(color, w * 0.09f, o(0.85f, 0.18f)) }
            "axis" -> {
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.08f, h * 0.78f); lineTo(w * 0.45f, h * 0.42f); lineTo(w * 0.92f, h * 0.5f) }
                drawPath(p, color, style = st)
                ln(0.2f, 0.58f, 0.32f, 0.7f, sw * 0.7f); ln(0.39f, 0.4f, 0.5f, 0.5f, sw * 0.7f); ln(0.7f, 0.38f, 0.68f, 0.56f, sw * 0.7f)
            }
            "road" -> {
                ln(0.18f, 0.92f, 0.4f, 0.08f); ln(0.82f, 0.92f, 0.6f, 0.08f)
                ln(0.5f, 0.88f, 0.5f, 0.12f, sw * 0.8f, PathEffect.dashPathEffect(floatArrayOf(h * 0.12f, h * 0.1f)))
            }
            "walk" -> {
                drawRect(color, o(0.08f, 0.3f), Size(w * 0.84f, h * 0.4f), style = st)
                for (x in listOf(0.29f, 0.5f, 0.71f)) ln(x, 0.3f, x, 0.7f, sw * 0.7f)
            }
            "rect" -> drawRect(color, o(0.14f, 0.24f), Size(w * 0.72f, h * 0.52f), style = st)
            "point" -> { drawCircle(color, w * 0.26f, o(0.5f, 0.5f), style = st); drawCircle(color, w * 0.08f, o(0.5f, 0.5f)) }
            "text" -> { ln(0.2f, 0.2f, 0.8f, 0.2f, sw * 1.4f); ln(0.5f, 0.2f, 0.5f, 0.85f, sw * 1.4f) }
            "dim" -> {
                ln(0.1f, 0.5f, 0.9f, 0.5f); ln(0.1f, 0.3f, 0.1f, 0.7f); ln(0.9f, 0.3f, 0.9f, 0.7f)
                ln(0.1f, 0.5f, 0.24f, 0.4f); ln(0.1f, 0.5f, 0.24f, 0.6f); ln(0.9f, 0.5f, 0.76f, 0.4f); ln(0.9f, 0.5f, 0.76f, 0.6f)
            }
            "undo", "redo" -> {
                val flip = kind == "redo"
                fun fx(x: Float) = if (flip) 1f - x else x
                drawArc(color, if (flip) 180f else -90f, if (flip) 270f else 270f, false, o(0.2f, 0.22f), Size(w * 0.6f, h * 0.6f), style = st)
                ln(fx(0.5f), 0.22f, fx(0.3f), 0.1f); ln(fx(0.5f), 0.22f, fx(0.3f), 0.36f)
            }
            "magnet" -> {
                drawArc(color, 0f, 180f, false, o(0.2f, 0.2f), Size(w * 0.6f, h * 0.6f), style = Stroke(w * 0.16f))
                ln(0.28f, 0.5f, 0.28f, 0.18f, w * 0.16f); ln(0.72f, 0.5f, 0.72f, 0.18f, w * 0.16f)
            }
            "fit" -> {
                for ((x, y) in listOf(0.15f to 0.15f, 0.85f to 0.15f, 0.15f to 0.85f, 0.85f to 0.85f)) {
                    val dx = if (x < 0.5f) 0.22f else -0.22f; val dy = if (y < 0.5f) 0.22f else -0.22f
                    ln(x, y, x + dx, y); ln(x, y, x, y + dy)
                }
            }
            "minus" -> ln(0.22f, 0.5f, 0.78f, 0.5f, sw * 1.3f)
            "plus" -> { ln(0.22f, 0.5f, 0.78f, 0.5f, sw * 1.3f); ln(0.5f, 0.22f, 0.5f, 0.78f, sw * 1.3f) }
            "moveall" -> {
                ln(0.5f, 0.1f, 0.5f, 0.9f); ln(0.1f, 0.5f, 0.9f, 0.5f)
                for ((a, b) in listOf(0.5f to 0.1f, 0.5f to 0.9f)) { ln(a, b, a - 0.12f, b + if (b < 0.5f) 0.12f else -0.12f); ln(a, b, a + 0.12f, b + if (b < 0.5f) 0.12f else -0.12f) }
                for ((a, b) in listOf(0.1f to 0.5f, 0.9f to 0.5f)) { ln(a, b, a + if (a < 0.5f) 0.12f else -0.12f, b - 0.12f); ln(a, b, a + if (a < 0.5f) 0.12f else -0.12f, b + 0.12f) }
            }
            "footing" -> { drawRect(color, o(0.1f, 0.22f), Size(w * 0.8f, h * 0.56f), style = st); drawRect(color, o(0.4f, 0.4f), Size(w * 0.2f, h * 0.2f)) }
            "column" -> { drawRect(color, o(0.25f, 0.25f), Size(w * 0.5f, h * 0.5f), style = st); ln(0.25f, 0.25f, 0.75f, 0.75f); ln(0.75f, 0.25f, 0.25f, 0.75f) }
            "beam" -> { drawRect(color, o(0.06f, 0.4f), Size(w * 0.88f, h * 0.2f), style = st); drawRect(color, o(0.02f, 0.32f), Size(w * 0.12f, h * 0.36f)); drawRect(color, o(0.86f, 0.32f), Size(w * 0.12f, h * 0.36f)) }
            "pedestal" -> { drawRect(color, o(0.12f, 0.6f), Size(w * 0.76f, h * 0.22f), style = st); drawRect(color, o(0.34f, 0.14f), Size(w * 0.32f, h * 0.46f), style = st) }
            "pit" -> { drawRect(color, o(0.18f, 0.18f), Size(w * 0.64f, h * 0.64f), style = st); drawCircle(color, w * 0.17f, o(0.5f, 0.5f), style = st) }
            "hand" -> {
                // Mano abierta: cuatro dedos y el pulgar.
                for ((i, x) in listOf(0.3f, 0.43f, 0.56f, 0.69f).withIndex()) ln(x, if (i == 0 || i == 3) 0.3f else 0.18f, x, 0.6f, sw * 1.5f)
                ln(0.2f, 0.52f, 0.31f, 0.7f, sw * 1.5f)
                drawRoundRect(color, o(0.27f, 0.5f), Size(w * 0.46f, h * 0.38f), CornerRadius(w * 0.14f))
            }
            "goto" -> {
                // Alfiler de mapa.
                drawCircle(color, w * 0.22f, o(0.5f, 0.38f), style = st); drawCircle(color, w * 0.07f, o(0.5f, 0.38f))
                ln(0.3f, 0.48f, 0.5f, 0.9f); ln(0.7f, 0.48f, 0.5f, 0.9f)
            }
            "photos" -> {
                drawRoundRect(color, o(0.1f, 0.26f), Size(w * 0.8f, h * 0.56f), CornerRadius(w * 0.08f), style = st)
                drawCircle(color, w * 0.15f, o(0.5f, 0.54f), style = st); drawRect(color, o(0.3f, 0.17f), Size(w * 0.18f, h * 0.1f))
            }
            "target" -> { drawCircle(color, w * 0.3f, o(0.5f, 0.5f), style = st); drawCircle(color, w * 0.1f, o(0.5f, 0.5f))
                ln(0.5f, 0.04f, 0.5f, 0.2f); ln(0.5f, 0.8f, 0.5f, 0.96f); ln(0.04f, 0.5f, 0.2f, 0.5f); ln(0.8f, 0.5f, 0.96f, 0.5f) }
            else -> if (!cadGlyph(kind, color)) drawRoundRect(color, o(0.2f, 0.2f), Size(w * 0.6f, h * 0.6f), CornerRadius(w * 0.1f), style = st)
        }
    }
}

/** Dibujo de cada tipo de elemento. */
fun glyphOf(k: Kind?) = when (k) {
    null -> "select"
    Kind.LINE -> "line"; Kind.AXIS -> "axis"; Kind.ROAD -> "road"; Kind.WALK -> "walk"; Kind.RECT -> "rect"
    Kind.POINT -> "point"; Kind.TEXT -> "text"; Kind.DIM -> "dim"
    Kind.FOOTING -> "footing"; Kind.COLUMN -> "column"; Kind.BEAM -> "beam"; Kind.PEDESTAL -> "pedestal"; Kind.PIT -> "pit"
    Kind.PLINE -> "pline"; Kind.CIRCLE -> "circle"; Kind.ARC -> "arc"; Kind.CLOUD -> "cloud"; Kind.FREE -> "free"; Kind.LEADER -> "leader"
    Kind.DIMLIN -> "dimlin"; Kind.DIMANG -> "angle"; Kind.DIMRAD -> "radius"; Kind.DIMDIA -> "diameter"; Kind.COORD -> "coord"
    Kind.INSERT -> "blocks"
}

// ---------- lista de esquemas: el inicio del modo Esquema está en SketchHome.kt ----------

/**
 * Un esquema en una lista (la de «Esquemas» y la pestaña «Planos» del proyecto): lo abre en el editor; ⋮ Renombrar ([onRename]),
 * Duplicar y Mover a la papelera ([onChanged] después de cambiar la lista).
 */
@Composable
fun SketchRow(vm: MainVm, s: Sketch, onRename: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val groups = vm.groups.collectAsStateCompat()
    ListItem(leadingContent = { SketchGlyph(if (s.base != null) "plan" else if (s.geo) "target" else "road", Modifier.size(32.dp), MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(s.title.ifBlank { "Esquema" }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val n = s.els.size
            // Etapa 2: el estado del plano va primero («Emitido · Rev 1», «Borrador»). El emitido dice si su proyecto cambió de nombre.
            Text(listOf(PlanIssue.label(s), SketchLinks.projectLabel(s, groups), Fmt.short(s.updated), if (n == 1) "1 elemento" else "$n elementos",
                if (s.base != null) "Plano: ${s.base.name}" else if (s.geo) "Sobre el mapa" else "Sin mapa").filter { it.isNotBlank() }.joinToString(" · "))
        },
        trailingContent = { SketchMenu(vm, s, onRename, onChanged) },
        modifier = Modifier.clickable { vm.go(Screen.SketchEdit(s.id)) })
    HorizontalDivider()
}

/** El ⋮ de un plano en las listas: Fijar, Renombrar, Duplicar y Mover a la papelera. */
@Composable
fun SketchMenu(vm: MainVm, s: Sketch, onRename: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "Opciones de «${s.title.ifBlank { "Plano" }}»") }
        DropdownMenu(open, { open = false }) {
            // Etapa 7: fijados («Fijados» del inicio de Planos).
            val pinned = s.id in SketchPrefs.pinned(ctx)
            DropdownMenuItem(text = { Text(if (pinned) "Desfijar" else "Fijar") }, onClick = { open = false; SketchPrefs.pin(ctx, s.id, !pinned); onChanged() })
            DropdownMenuItem(text = { Text("Renombrar") }, onClick = { open = false; onRename() })
            DropdownMenuItem(text = { Text("Duplicar") }, onClick = {
                open = false
                scope.launch { withContext(Dispatchers.IO) { SketchStore.duplicate(ctx, s.id) }; onChanged() }
            })
            DropdownMenuItem(text = { Text("Mover a la papelera") }, onClick = {
                open = false
                scope.launch {
                    withContext(Dispatchers.IO) { SketchStore.trash(ctx, s.id) }; onChanged()
                    vm.message = "El plano «${s.title.ifBlank { "Plano" }}» quedó en la papelera (Planos › ⋮ › Papelera)"
                }
            })
        }
    }
}

/** Recorrido corto del modo Esquema (la primera vez y desde «Instrucciones»). */
fun sketchTour() = Tour("esquema", "Esquemas en DXF", "Calzadas, andenes y ejes sencillos; DXF para AutoCAD o Civil 3D.", listOf(
    CoachStep(null, "Esquemas", "Dibujos sencillos de la obra en 2D: calzadas, andenes, lotes, ejes con su abscisado, zapatas, columnas, vigas, " +
        "cajas, puntos, textos y cotas.",
        go = { it.mode(Screen.Sketches) }),
    CoachStep("sk_new", "Nuevo esquema", "Toca aquí para empezar uno. Se guarda solo mientras dibujas."),
    CoachStep(null, "Dibujar", "Abajo eliges qué dibujar (Calzada, Andén, Estructura…). Arriba una frase te dice qué tocar. " +
        "Con «Mover» un dedo mueve el dibujo; dibujando, dos dedos mueven y acercan. El mapa no se mueve solo. «Deshacer» quita lo último."),
    CoachStep(null, "Sobre el mapa", "Activa «Dibujar sobre el mapa» para dibujar encima del mapa, con tu ubicación. Así el DXF sale en " +
        "coordenadas MAGNA-SIRGAS (Origen Nacional, EPSG:9377) y con ese sistema asignado, para montarlo en Civil 3D."),
    CoachStep(null, "Enviar", "Con «Exportar» compartes el plano (PDF o imagen), el DXF y el LandXML (ejes como alineamientos y puntos) por correo, WhatsApp o Drive. " +
        "El plano va en una hoja con su marquilla (⋮ › Datos del plano), la escala, las medidas y los cortes de cada elemento."),
))

// ---------- ventanas ----------

/** Número con teclado numérico; acepta coma o punto decimal. */
@Composable
fun NumField(label: String, v: String, onChange: (String) -> Unit, error: String? = null, modifier: Modifier = Modifier.fillMaxWidth()) {
    Column(modifier) {
        TextBox(v, { s -> onChange(s.filter { it.isDigit() || it == ',' || it == '.' || it == '-' }) }, label, Limits.NUMBER, labelLines = 3,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

/** Revisa un número escrito: el valor si está entre [min] y [max]; si no, el aviso. */
private fun check(s: String, min: Double, max: Double): Pair<Double?, String?> {
    val v = Geom.parse(s) ?: return null to "Escribe un número"
    return if (v < min || v > max) null to "Entre ${Geom.numShort(min)} y ${Geom.numShort(max)}" else v to null
}

private fun fmt(v: Double) = Geom.numShort(v)

/**
 * Medidas de un elemento: al agregarlo (calzada, andén, rectángulo, eje, estructurales), al poner un punto o un texto y al
 * cambiarlo después. Los números aceptan coma decimal. [calc]: la abscisa calculada sobre un eje (texto) y [calcK] su valor,
 * para «Usar la calculada»; nulos si todavía no se sabe dónde va o no hay ejes.
 */
@Composable
fun ElDialog(e: El, title: String, ok: String, onOk: (El) -> Unit, onCancel: () -> Unit, calc: String? = null, calcK: Double? = null) {
    var name by rememberSaveable { mutableStateOf(e.name) }
    var w by rememberSaveable { mutableStateOf(fmt(e.w)) }
    var len by rememberSaveable { mutableStateOf(fmt(e.len)) }
    var lanes by rememberSaveable { mutableIntStateOf(e.lanes) }
    var berm by rememberSaveable { mutableStateOf(e.berm) }
    var bw by rememberSaveable { mutableStateOf(fmt(e.bw)) }
    var rot by rememberSaveable { mutableStateOf(fmt(e.rot)) }
    var step by rememberSaveable { mutableStateOf(fmt(e.step)) }
    var k0 by rememberSaveable { mutableStateOf(fmt(e.k0)) }
    var h by rememberSaveable { mutableStateOf(fmt(e.h)) }
    var d by rememberSaveable { mutableStateOf(fmt(e.d)) }
    var ks by rememberSaveable { mutableStateOf(e.ks?.let { Geom.abscisa(it) } ?: "") }
    var rad by rememberSaveable { mutableStateOf(fmt(e.r)) }
    // 0.19.0: en 3D, y el nivel de la base (vacío = el de fábrica).
    var solid by rememberSaveable { mutableStateOf(e.solid) }
    var lv by rememberSaveable { mutableStateOf(e.lv?.let { fmt(it) } ?: "") }
    val k = e.kind
    // 0.30.0: la cota de un punto medido en obra; sin tocarla conserva todos sus decimales.
    val elev0 = e.lv?.let { Geom.num(it, 3) } ?: ""
    var elev by rememberSaveable { mutableStateOf(elev0) }
    val elevV = if (elev.trim() == elev0) e.lv else co.buildlog.app.sketch.landxml.Built.number(elev)?.takeIf { it in -10_000.0..10_000.0 }
    val badElev = k == Kind.POINT && elev.isNotBlank() && elevV == null
    val pointName = maxOf(Limits.LABEL, if (e.lv != null) co.buildlog.app.sketch.landxml.Built.NAME else 0)
    val kv = if (ks.isBlank()) null else Geom.parseAbscisa(ks)
    val kErr = if (ks.isNotBlank() && kv == null) "Escríbela así: K0+045, K1+200,50 o solo los metros" else null
    val block = k.structural && k.single
    val cw = when { k == Kind.ROAD -> check(w, 1.0, 10.0); k == Kind.WALK -> check(w, 0.3, 30.0); k == Kind.RECT -> check(w, 0.1, 100000.0)
        k.structural -> check(w, 0.05, 100.0); k == Kind.CLOUD -> check(w.ifBlank { "0" }, 0.0, 100000.0)
        k == Kind.INSERT -> check(w.ifBlank { "1" }, 0.0001, 100_000.0); else -> e.w to null }
    val cl = if (k == Kind.RECT) check(len, 0.1, 100000.0) else if (block) check(len, 0.05, 100.0) else e.len to null
    val cd = if (k.structural || k == Kind.WALK) check(d.ifBlank { "0" }, 0.0, 100.0) else e.d to null
    val cb = if (k == Kind.ROAD && berm) check(bw, 0.1, 10.0) else e.bw to null
    val cr = if (k == Kind.RECT || k == Kind.TEXT || block || k == Kind.INSERT) check(rot, -360.0, 360.0) else e.rot to null
    val cs = if (k == Kind.AXIS) check(step, 1.0, 10000.0) else e.step to null
    val ck = if (k == Kind.AXIS) check(k0, 0.0, 9_999_999.0) else e.k0 to null
    val showH = k == Kind.AXIS || k == Kind.POINT || k == Kind.TEXT || k.dim || k == Kind.LEADER || k == Kind.COORD
    val ch = if (showH) check(h, 0.01, 1000.0) else e.h to null
    val crad = if (Curves.takes(k)) check(rad.ifBlank { "0" }, 0.0, 100_000.0) else e.r to null
    val clv: Pair<Double?, String?> = if (Solids.takes(k) && solid && lv.isNotBlank()) check(lv, -10_000.0, 10_000.0) else null to null
    val valid = listOf(cw, cl, cd, cb, cr, cs, ck, ch, crad, clv).all { it.second == null } && kErr == null && !badElev && (!k.written || name.isNotBlank())
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (k) {
                    Kind.TEXT, Kind.LEADER -> TextBox(name, { name = it }, "Texto", Limits.SKETCH_TEXT)
                    Kind.POINT -> {
                        TextBox(name, { name = it }, "Nombre del punto", pointName)
                        TextBox(elev, { elev = it }, "Cota medida (m, opcional)", Limits.STATION, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            hint = if (badElev) "No es un número válido" else elevV?.takeIf { elev.isNotBlank() }?.let { "Cota ${co.buildlog.app.sketch.landxml.Built.z(it)} m" })
                    }
                    Kind.LINE, Kind.DIM, Kind.PLINE, Kind.CIRCLE, Kind.ARC, Kind.CLOUD, Kind.FREE, Kind.DIMLIN, Kind.DIMANG, Kind.DIMRAD, Kind.DIMDIA, Kind.COORD -> {}
                    else -> TextBox(name, { name = it }, "Nombre", Limits.SKETCH_TEXT)
                }
                when (k) {
                    Kind.ROAD -> {
                        NumField("Ancho de cada carril (m)", w, { w = it }, cw.second)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Carriles", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            FilledTonalButton(onClick = { if (lanes > 1) lanes-- }, enabled = lanes > 1) { SketchGlyph("minus", Modifier.size(20.dp), MaterialTheme.colorScheme.onSecondaryContainer) }
                            Text("$lanes", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.headlineSmall)
                            FilledTonalButton(onClick = { if (lanes < 8) lanes++ }, enabled = lanes < 8) { SketchGlyph("plus", Modifier.size(20.dp), MaterialTheme.colorScheme.onSecondaryContainer) }
                        }
                        Sw("Bermas a los dos lados", berm) { berm = it }
                        if (berm) NumField("Ancho de cada berma (m)", bw, { bw = it }, cb.second)
                        val lw = cw.first; val bww = if (berm) cb.first else 0.0
                        if (lw != null && bww != null) RoadSection(lanes, lw, berm, bww)
                    }
                    Kind.WALK -> {
                        NumField("Ancho del andén (m)", w, { w = it }, cw.second)
                        NumField("Espesor (m, para el corte; 0 = sin dato)", d, { d = it }, cd.second)
                    }
                    Kind.FOOTING, Kind.COLUMN, Kind.PEDESTAL, Kind.PIT -> {
                        NumField("Ancho, de izquierda a derecha (m)", w, { w = it }, cw.second)
                        NumField("Largo, de abajo hacia arriba (m)", len, { len = it }, cl.second)
                        NumField(depthLabel(k) + " (m)", d, { d = it }, cd.second)
                        NumField("Giro (grados, contra el reloj)", rot, { rot = it }, cr.second)
                    }
                    Kind.BEAM -> {
                        NumField("Ancho (m)", w, { w = it }, cw.second)
                        NumField("Alto (m)", d, { d = it }, cd.second)
                        Text("El largo es el de los dos toques (de un apoyo al otro).", style = MaterialTheme.typography.bodySmall)
                    }
                    Kind.RECT -> {
                        NumField("Ancho, de izquierda a derecha (m)", w, { w = it }, cw.second)
                        NumField("Largo, de abajo hacia arriba (m)", len, { len = it }, cl.second)
                        NumField("Giro (grados, contra el reloj)", rot, { rot = it }, cr.second)
                    }
                    Kind.AXIS -> {
                        NumField("Abscisado cada (m)", step, { step = it }, cs.second)
                        NumField("Abscisa del primer punto (m)", k0, { k0 = it }, ck.second)
                        ck.first?.let { Text("Empieza en ${Geom.abscisa(it)}", style = MaterialTheme.typography.bodySmall) }
                    }
                    Kind.TEXT -> NumField("Giro (grados, contra el reloj)", rot, { rot = it }, cr.second)
                    Kind.CLOUD -> NumField("Largo de cada arco (m; 0 = según el tamaño)", w, { w = it }, cw.second)
                    Kind.INSERT -> {
                        NumField("Escala (1 = tamaño de la biblioteca)", w, { w = it }, cw.second)
                        NumField("Giro (grados, contra el reloj)", rot, { rot = it }, cr.second)
                        Text("Bloque propio con ${e.parts.size} piezas. Para cambiar sus líneas, «Editar › Descomponer».",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> {}
                }
                if (Solids.takes(k)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("En 3D (con su volumen)")
                            Text(if (solid) "Se ve con su alto al inclinar la vista (cubo o dos dedos hacia arriba)." else "En 2D: solo la planta.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(solid, { solid = it })
                    }
                    if (solid) {
                        NumField("Nivel de la base (m; vacío = ${Geom.num(Solids.base(e.copy(lv = null, d = cd.first ?: e.d)), 2)})", lv, { lv = it }, clv.second)
                        Text("Va " + Solids.range(e.copy(d = cd.first ?: e.d, lv = clv.first)) + ".", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (Curves.takes(k)) {
                    NumField("Radio de las curvas en los vértices (m; 0 = en punta)", rad, { rad = it }, crad.second)
                    val o = SketchPrefs.opts(androidx.compose.ui.platform.LocalContext.current)
                    val cat = RoadCat.of(o.normCat)
                    val rm = RoadNorm.minRadius(o.normSpeed, cat)
                    Text(if (rm != null) "Norma (INVÍAS): con ${o.normSpeed} km/h en vía ${cat.label.lowercase()}, radio mínimo $rm m. " +
                        "Revísala en «Medir › Revisar vía»." else "Revisa la vía con la norma en «Medir › Revisar vía».",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (k.takesStation) {
                    TextBox(ks, { ks = it }, "Abscisa (opcional)", Limits.STATION, placeholder = "K0+045")
                    if (kErr != null) Text(kErr, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Text(when {
                        calc != null -> "Calculada: $calc"
                        k.multi || k.two -> "Si la escribes, es la de su primer punto. Si hay un eje, la app también la calcula."
                        else -> "Si hay un eje, la app la calcula al ponerlo; escríbela si la sabes."
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (calcK != null) TextButton(onClick = { ks = Geom.abscisa(calcK) }) { Text("Usar la calculada") }
                }
                if (showH) NumField(if (k == Kind.AXIS) "Alto de las abscisas (m)" else "Alto de la letra (m)", h, { h = it }, ch.second)
                if (k.predefined) Text("Estas medidas salen en la marquilla al exportar. Se pueden cambiar después.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onOk(e.copy(name = Limits.cut(name.trim(), if (k == Kind.POINT) pointName else Limits.SKETCH_TEXT), w = cw.first ?: e.w, len = cl.first ?: e.len, d = cd.first ?: e.d,
                    lanes = lanes, berm = berm, bw = cb.first ?: e.bw, rot = cr.first ?: e.rot, step = cs.first ?: e.step, k0 = ck.first ?: e.k0, h = ch.first ?: e.h,
                    ks = if (k.takesStation) kv else e.ks, r = crad.first ?: e.r,
                    solid = Solids.takes(k) && solid, lv = if (k == Kind.POINT) elevV else if (Solids.takes(k) && solid) clv.first else e.lv))
            }) { Text(ok) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** Cómo se llama la tercera medida de cada elemento estructural. */
fun depthLabel(k: Kind) = when (k) { Kind.FOOTING -> "Espesor"; Kind.PIT -> "Profundidad"; else -> "Alto" }

/** Corte de la calzada: bermas, carriles y el ancho total, para ver qué se va a dibujar. */
@Composable
private fun RoadSection(lanes: Int, lw: Double, berm: Boolean, bw: Double) {
    val total = lanes * lw + if (berm) 2 * bw else 0.0
    Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val k = size.width / total.toFloat()
            var x = 0f
            fun part(m: Double, c: Color) { drawRect(c, Offset(x, 0f), Size((m * k).toFloat(), size.height)); x += (m * k).toFloat() }
            if (berm) part(bw, Color(0xFFBDBDBD))
            repeat(lanes) { part(lw, Color(0xFF555555)) }
            if (berm) part(bw, Color(0xFFBDBDBD))
            val x0 = if (berm) (bw * k).toFloat() else 0f
            for (i in 1 until lanes) {
                val lx = x0 + (i * lw * k).toFloat()
                drawLine(Color.White, Offset(lx, 4f), Offset(lx, size.height - 4f), 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            }
        }
        Text("Ancho total: ${Geom.num(total)} m" + if (berm) " (calzada ${Geom.num(lanes * lw)} m)" else "", style = MaterialTheme.typography.bodySmall)
    }
}

/** Sistema de coordenadas del DXF cuando se dibuja sobre el mapa. [suggest]: la zona Gauss-Krüger del sitio. */
@Composable
fun CrsDialog(cur: Int, suggest: Crs?, onPick: (Int) -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel, title = { Text("Sistema de coordenadas") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("El DXF y el LandXML salen en Este y Norte (metros) de este sistema, y el DXF lo lleva asignado. Usa el mismo que tenga el plano en Civil 3D.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                // Las cartesianas de Bogotá van al final: solo sirven en Bogotá (planos del IDU y del Catastro).
                for (c in Proj.KNOWN) {
                    Row(Modifier.fillMaxWidth().selectable(c.epsg == cur, onClick = { onPick(c.epsg) }).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.epsg == cur, onClick = { onPick(c.epsg) })
                        Column {
                            Text(c.short + if (c == Proj.NATIONAL) " (recomendado)" else "", style = MaterialTheme.typography.bodyLarge)
                            Text("EPSG:${c.epsg}" + if (c.epsg == suggest?.epsg) " · la zona de este sitio" else "", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Cerrar") } })
}

/** Ayuda del editor: tarjetas cortas. */
@Composable
fun SketchHelpDialog(onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text("Cómo se usa el editor de planos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((head, steps) in SketchHelp.SECTIONS) {
                    Text(head, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    for ((g, t) in steps) Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                            SketchGlyph(g, Modifier.size(26.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(t, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Entendido") } })
}

/** El texto de la ayuda del editor (0.19.0: todo lo agregado hasta hoy), por partes: (dibujo, texto). */
object SketchHelp {
    val SECTIONS: List<Pair<String, List<Pair<String, String>>>> = listOf(
        "Lo básico" to listOf(
            "hand" to "Un dedo mueve el plano y dos lo acercan o lo giran. Mientras dibujas o escoges, el botón de la mano «Mover» deja " +
                "mover el plano sin poner puntos ni escoger nada.",
            "select" to "Toca algo para escogerlo: el círculo azul lo mueve entero y cada círculo blanco mueve ese punto. «Medidas» cambia su " +
                "tamaño, su abscisa, si va en 3D y el radio de sus curvas.",
            "selmany" to "Escoger varios con una ventana: «Escoger varios» y arrastra. Hacia la derecha (azul) escoge lo que queda entero " +
                "adentro; hacia la izquierda (verde punteado), también lo que toca. Un toque suma o quita uno.",
            "undo" to "Deshacer y rehacer, arriba. Todo se guarda solo; para salir del plano, «Guardar».",
            "cube" to "El cubo: toca una cara (Arriba o un lado: N, S, E, O), una esquina o un borde y la vista va ahí. Dos dedos " +
                "hacia arriba o abajo inclinan la vista.",
            "cube" to "Ver en 3D (planos recibidos: LandXML, DWG o DXF): el cubo de la derecha en «solo ver», o en ⋮. Un dedo gira, dos mueven y " +
                "acercan, un toque dice la cota y dos toques acercan a ese punto. «Altura» exagera el relieve; en «Capas», «Terreno transparente» " +
                "deja ver las tuberías.",
            "road" to "Objetos del diseño (planos LandXML de Civil 3D), en ⋮: ejes con su perfil y sus secciones, superficies, redes, puntos y parcelas. Ahí dices cuál superficie es el " +
                "terreno y cuál el diseño, y sacas el corte y el relleno: entre dos superficies, dentro de un área («Medir › Área › Volumen») o por secciones.",
            "props" to "Cambiar el diseño (planos LandXML): en «solo ver», toca en el plano un pozo, un tubo, un punto o una superficie y luego «Cambiar»; las cotas de un área, en «Medir › Área › Cambiar cotas»; la rasante, en " +
                "«Objetos del diseño › Perfil y secciones». El archivo recibido no se toca: en «Cambios» los ves, los quitas y los envías a Civil 3D en un LandXML.",
            "point" to "Lo construido contra el diseño (planos LandXML): en «Objetos del diseño › Comparar lo construido con el diseño» agregas puntos medidos por abscisa, por coordenadas o de un archivo de " +
                "topografía, y la app dice cuánto quedaron por encima o por debajo y si cumplen la tolerancia. Un punto tocado en el plano: «Medir › Punto › Comparar su cota con el diseño».",
            "layouts" to "Hojas de presentación (planos DWG o DXF que las traen): las pestañas de abajo, como en AutoCAD: «Modelo» y una por hoja. Se ve cada hoja como sale impresa, " +
                "con su rótulo, sus notas y sus tablas. Dos dedos acercan y dos toques acercan a ese punto.",
            "target" to "Sobre el mapa: el dibujo queda con coordenadas reales (MAGNA-SIRGAS) y el DXF se monta directo en Civil 3D. " +
                "«Nuevo plano» pregunta si va sobre el mapa; «Estilo visual › Fondo: mapa» se lo pone a uno que no lo tenía.",
        ),
        "Dibujar con precisión" to listOf(
            "osnap" to "Imanes, como en AutoCAD: el punto se pega a extremos, puntos medios, centros, cruces, perpendiculares, tangentes, " +
                "cuadrantes y nodos (también a las líneas del plano de fondo). La marca verde dice a cuál se pegó. Cuáles se usan: " +
                "«Herramienta › Cuáles imanes…».",
            "aim" to "Cursor separado: al arrastrar, la mira va un poco arriba del dedo, con la lupa, para ver bien dónde cae; suelta para " +
                "poner el punto. Un toque sin arrastrar lo pone donde tocas. Se apaga en «Herramienta › Cursor separado».",
            "units" to "Unidades: «Herramienta › Unidades» (metros, centímetros o milímetros) para las cotas y lo que se mide; puede " +
                "pasar también las cotas ya dibujadas.",
            "scale" to "Escalar con una medida conocida: escoge todo (o nada, para escalar el plano de fondo), «Editar › Escalar › Con una " +
                "medida conocida», toca los dos extremos de una cota y escribe cuánto mide de verdad. Pregunta si escala también el plano de fondo.",
        ),
        "Vías" to listOf(
            "road" to "Calzada, andén y eje: primero las medidas, luego los toques; «Listo» termina. En sus medidas va el radio de las " +
                "curvas en los vértices (0 = en punta): la abscisa y el largo siguen la curva.",
            "measure" to "«Medir › Revisar vía»: compara la vía con el Manual de Diseño Geométrico del INVÍAS (2008) según la categoría, el " +
                "terreno y la velocidad: radio mínimo, ancho de carril y berma, entretangencias, rectas muy largas y distancia de parada. " +
                "«Curvas de R m» pone el radio mínimo. Es una ayuda: el diseño lo firma el ingeniero.",
        ),
        "Bloques" to listOf(
            "column" to "Zapata, columna, viga, pedestal y caja con sus medidas: se ponen varias seguidas y salen sus cortes en el plano.",
            "cube3d" to "2D o 3D: en «Obra», el botón «Poner en 2D / Poner en 3D» decide cómo van los nuevos (y en sus medidas, el interruptor «En 3D»). En 3D se ven con su ancho, largo y alto al " +
                "inclinar la vista; la zapata y la caja quedan bajo el terreno. «Nivel de la base» los sube o baja.",
            "blocknew" to "Bloque propio: escoge lo que va en él, «Obra › Crear bloque», toca el punto base y ponle nombre. Queda en la " +
                "biblioteca para ponerlo en otros planos.",
            "file" to "«Obra › Traer bloques»: escoge un DXF o DWG, marca los bloques que quieres (o todo el dibujo) y en qué unidades está.",
            "blocks" to "«Obra › Biblioteca»: tus bloques (ponerlos, cambiarles el nombre o quitarlos) y los de la app. Un bloque puesto " +
                "se gira, escala, refleja y copia como uno solo; «Descomponer» lo vuelve líneas y textos.",
        ),
        "Planos y ajustes" to listOf(
            "plan" to "DWG, DXF y LandXML (.xml o .zip de Civil 3D): en el inicio, «Archivos» muestra los planos ya abiertos y tus carpetas; " +
                "un archivo que ya abriste se marca para no repetirlo. Los planos muy grandes se dibujan por partes al acercar.",
            "gear" to "Ajustes (⚙): por partes, cada una en su página: sistema de coordenadas, vista, ayudas, imanes y cursor, bloques y 3D, " +
                "norma de vías, exportar y tutorial.",
        ),
    )
}
