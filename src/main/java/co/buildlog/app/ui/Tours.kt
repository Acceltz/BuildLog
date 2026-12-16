package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.Context

/** Los recorridos de instrucciones: un título corto y una o dos frases por paso. */
object Tours {
    private fun hasTeam(c: Context) = TeamStore.load(c) != null
    private fun noTeam(c: Context) = !hasTeam(c)
    private fun linked(c: Context) = TeamStore.load(c)?.member?.isNotBlank() == true
    private fun admin(c: Context) = linked(c) && TeamStore.load(c)?.admin == true

    /** Abre el informe más reciente (para mostrar sus botones); si no hay, el recorrido lo explica sin abrir nada. */
    private fun openLatestReport(vm: MainVm) {
        vm.home()
        val r = vm.reports.value.firstOrNull() ?: return
        vm.go(Screen.Group(r.groupId)); vm.go(Screen.Report(r.id))
    }
    private fun hasReport(vm: MainVm) = vm.reports.value.isNotEmpty()

    fun all(vm: MainVm): List<Tour> = listOf(
        Tour("inicio", "Primeros pasos", "Proyectos, informes y dónde está cada opción.", listOf(
            CoachStep(null, "Bienvenido a BuildLog", "Este recorrido muestra lo básico de la app. Puedes omitirlo y repetirlo cuando quieras desde Configuración › Tutorial.",
                go = { it.home() }),
            CoachStep("home_new_group", "Crear un proyecto", "Crea un proyecto por cada obra o frente de trabajo, por ejemplo «Cra 9 con calle 45»."),
            CoachStep(null, "Informes", "Dentro de cada proyecto se crean los informes, normalmente uno por visita o por día. Cada informe reúne fotos y textos."),
            CoachStep("home_settings", "Ajustes", "Datos y logo de la empresa, formato del PDF, cámara, marca de las fotos y tema claro u oscuro."),
            CoachStep("home_menu", "Menú", "Mis exportaciones, plantillas, papelera, Equipo Dropbox y subidas, copia de seguridad y tutorial."),
        )),
        Tour("informe", "Fotos, anotaciones y PDF", "Cámara, abscisa, hallazgos, seguimiento y exportación.", listOf(
            CoachStep(null, "Primero crea un informe", "Para ver este recorrido necesitas al menos un proyecto con un informe.", go = { it.home() },
                show = { !hasReport(vm) }),
            CoachStep(null, "Un informe de ejemplo", "Se abre tu informe más reciente para señalar sus botones. No se modifica nada.",
                go = { openLatestReport(it) }, show = { hasReport(vm) }),
            CoachStep("app_bar", "Tomar foto", "«Foto», en la barra de abajo, toma fotos para este informe con la cámara de BuildLog: escribe la descripción y la abscisa al tomarla y ve la marca en vivo. Queda con fecha y, si diste el permiso de ubicación, con GPS.", show = { hasReport(vm) }),
            CoachStep("rep_text", "Agregar", "Un texto con hasta 4 fotos, fotos del proyecto o del teléfono, una tabla o lista de chequeo, una sección prearmada, el mapa o un plano. Lo nuevo va al final o debajo del elemento que escojas.", show = { hasReport(vm) }),
            CoachStep("item_edit", "Editar", "Título, nota y abscisa de la foto. Aquí también se marca como hallazgo: abierto, en proceso o cerrado.",
                show = { hasReport(vm) }),
            CoachStep("item_annotate", "Anotar", "Flechas, círculos, líneas y notas sobre la foto. Con la herramienta «Editar» se mueven o borran.",
                show = { hasReport(vm) }),
            CoachStep("item_more", "Más opciones", "Compartir como PDF o texto, marcar como hallazgo, tomar la foto de después (con la de antes de guía) o ponerla en página completa.",
                show = { hasReport(vm) }),
            CoachStep("rep_menu", "Menú del informe", "Copiar los datos comunes de otro informe, tipo de informe, portada, hallazgos del proyecto, guardar como plantilla y cerrar el informe para no cambiarlo sin querer.",
                show = { hasReport(vm) }),
            CoachStep("rep_export", "PDF del informe", "Genera el PDF para compartirlo por correo, WhatsApp o guardarlo en la nube.", show = { hasReport(vm) }),
        )),
        Tour("modos", "Barra de abajo", "La barra de abajo: cámara sin informe, informes, mapa de las fotos y planos.", listOf(
            CoachStep("app_bar", "La barra de abajo", "Abajo está la barra: Inicio, Mapa, Foto, Planos e Informe. Foto abre la cámara; mantenerla, el video.",
                go = { it.home() }),
            CoachStep(null, "Foto", "La cámara de BuildLog sin abrir un informe, para tomar muchas fotos seguidas. Arriba eliges el proyecto: " +
                "cada foto queda en DCIM/BuildLog/(proyecto) y, si lo activas, también una copia con la marca."),
            CoachStep(null, "Fotos", "Desde la cámara, la miniatura abre «Fotos»: lo de DCIM/BuildLog por proyecto. Deja el dedo sobre una para elegirla y " +
                "moverla a otro proyecto, agregarla a un informe, editar sus datos, compartirla o borrarla."),
            CoachStep(null, "Informe", "Lo de siempre: proyectos, informes y PDF. Las fotos tomadas desde un informe también quedan en DCIM/BuildLog (se puede apagar en Configuración › Cámara y marca)."),
            CoachStep(null, "Mapa", "Dónde se tomó cada foto con GPS, con su proyecto y su informe. El fondo se descarga de internet; sin señal se ven solo los puntos."),
            CoachStep(null, "Planos", "Dibujos sencillos en 2D (calzadas, andenes, ejes con abscisas) que se envían en DXF para AutoCAD o Civil 3D, " +
                "en coordenadas si se dibujan sobre el mapa."),
        )),
        co.buildlog.app.sketch.sketchTour(),
        Tour("dropbox_admin", "Vincular con Dropbox (administrador)",
            "Configura tu Dropbox para recibir los informes de los ingenieros.", listOf(
            CoachStep(null, "Cómo funciona", "El administrador vincula su Dropbox una sola vez y comparte un código con los ingenieros. " +
                "Con ese código la app solo sube archivos (informes, planos y videos). Pero fuera de la app, quien lo tenga podría borrar " +
                "o reemplazar archivos de la carpeta del equipo: compártelo solo en privado y cámbialo si alguien sale del equipo.", go = { it.home() }),
            CoachStep(null, "Paso 1: crear la app en Dropbox", "En el computador entra a dropbox.com/developers › Create app › Scoped access › App folder. " +
                "El nombre que elijas será la carpeta Aplicaciones › (nombre) en tu Dropbox."),
            CoachStep(null, "Paso 2: permisos y App key", "En la pestaña Permissions marca files.content.write y files.metadata.read y toca Submit. " +
                "En Settings copia el App key. Si habrá varios ingenieros, toca Enable additional users."),
            CoachStep("home_menu", "Paso 3: abrir Equipo Dropbox", "En el teléfono: ⋮ › Equipo Dropbox y subidas."),
            CoachStep(null, "Equipo ya vinculado", "Este teléfono ya pertenece a un equipo. Se muestran las opciones disponibles.",
                go = { it.go(Screen.Team) }, show = { hasTeam(it) }),
            CoachStep("team_admin", "Crear el equipo", "Toca «Crear un equipo».", go = { it.teamMode = ""; it.go(Screen.Team) }, show = { noTeam(it) }),
            CoachStep("team_appkey", "App key", "Pega el App key que copiaste de Dropbox.", go = { it.teamMode = "admin" }, show = { noTeam(it) }),
            CoachStep("team_authorize", "Autorizar", "Se abre Dropbox. Entra con la cuenta donde quieres recibir los informes y acepta. " +
                "Al final Dropbox muestra un código: cópialo.", show = { noTeam(it) }),
            CoachStep("team_code", "Vincular", "Pega el código de Dropbox, escribe el nombre del equipo y toca «Vincular».", show = { noTeam(it) }),
            CoachStep(null, "Paso 4: carpetas de proyecto", "En tu Dropbox, dentro de Aplicaciones › (tu app), crea una carpeta por proyecto, " +
                "por ejemplo «PROYECTO CRA 9». Los ingenieros solo pueden subir a carpetas que ya existan."),
            CoachStep("team_show_code", "Paso 5: código del equipo", "Comparte este código (o su QR) solo con tus ingenieros, por un medio privado. " +
                "Solo este teléfono, el del administrador, puede mostrarlo.", show = { admin(it) }),
            CoachStep("team_renew", "Cambiar el código", "Si un ingeniero sale del equipo o el código llega a quien no debía, anúlalo aquí y envía el nuevo a los demás.",
                show = { admin(it) }),
            CoachStep("team_projects", "Carpetas y proyectos", "Cada carpeta de Dropbox se asocia a un proyecto de la app. Si tienen el mismo nombre se asocian solas; si no, usa «Cambiar».",
                show = { linked(it) }),
            CoachStep("team_sync", "Subir ahora", "Los informes se suben solos cada cierto número de horas, o de inmediato con este botón. " +
                "Debajo está la cola: lo que falta, lo que va subiendo y lo último que subió. Cada cambio sube un PDF nuevo; los anteriores se conservan.",
                show = { linked(it) }),
            CoachStep(null, "Resultado", "En tu Dropbox, dentro de la carpeta de cada proyecto: Informes › ingeniero › informe con fecha y hora; " +
                "Planos › ingeniero › plano emitido (PDF, DXF y LandXML) con su revisión; Videos › ingeniero › videos de la cámara."),
        )),
        Tour("dropbox_join", "Unirme al equipo (ingeniero)", "Con el código del administrador; no necesitas cuenta de Dropbox.", listOf(
            CoachStep(null, "Antes de empezar", "No necesitas cuenta de Dropbox. Pide al administrador el código del equipo o su QR.",
                go = { it.home() }),
            CoachStep("home_menu", "Abrir Equipo Dropbox", "⋮ › Equipo Dropbox y subidas."),
            CoachStep(null, "Equipo ya vinculado", "Este teléfono ya pertenece a un equipo. Se muestran las opciones disponibles.",
                go = { it.go(Screen.Team) }, show = { hasTeam(it) }),
            CoachStep("team_scan", "Escanear el QR", "Escanea el QR que te compartió el administrador…", go = { it.teamMode = "join"; it.go(Screen.Team) }, show = { noTeam(it) }),
            CoachStep("team_paste", "…o pegar el código", "Pega el código (empieza con AVC1:) y toca «Unirme».", show = { noTeam(it) }),
            CoachStep(null, "Tu nombre", "Luego escribe tu nombre: en la carpeta de cada proyecto se crean carpetas con él.", show = { noTeam(it) }),
            CoachStep("team_projects", "Carpetas y proyectos", "Tus proyectos se asocian a las carpetas del equipo con el mismo nombre. Si alguna no se asocia, usa «Cambiar».",
                show = { linked(it) }),
            CoachStep("team_sync", "Subir ahora", "Tus informes, planos emitidos y videos se suben solos. Para subirlos de inmediato, " +
                "toca aquí. Con «Subir solo con Wi‑Fi», los videos esperan Wi‑Fi.", show = { linked(it) }),
            CoachStep(null, "Proyectos disponibles", "Solo se sube a proyectos que existan en el Dropbox del administrador. Si falta uno, pídele que lo cree."),
        )),
    )
}
