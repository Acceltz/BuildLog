package co.buildlog.app

/** Titular de los derechos de BuildLog y contacto para privacidad (vacíos: no se muestran). */
const val OWNER = "Accelt"
const val CONTACT = ""

/** Bibliotecas incluidas en la app, su licencia y el archivo con el texto (en assets/licencias). */
internal class Lib(val name: String, val who: String, val license: String, val file: String)

internal val libs = listOf(
    Lib("AndroidX y Jetpack Compose", "The Android Open Source Project (Room, WorkManager, Biometric, Activity, Fragment, Lifecycle, Core, ExifInterface, CameraX, Material 3, Material Icons)",
        "Apache License 2.0", "apache-2.0.txt"),
    Lib("Material Icons (íconos de la cámara)", "Google (flash, linterna, temporizador, cuadrícula, paleta, cambiar de cámara y datos: trazos copiados de material-icons-extended, sin la biblioteca)",
        "Apache License 2.0", "apache-2.0.txt"),
    Lib("Kotlin y kotlinx.coroutines", "JetBrains s.r.o. y colaboradores", "Apache License 2.0", "apache-2.0.txt"),
    Lib("AndroidX Media3 1.6", "The Android Open Source Project (Transformer, Effect y lo que usan: ExoPlayer, Muxer…; la marca de los videos)",
        "Apache License 2.0", "apache-2.0.txt"),
    Lib("Guava 33", "The Guava Authors (usada por Media3)", "Apache License 2.0", "apache-2.0.txt"),
    Lib("PdfBox-Android 2.0.27", "Tom Roush, adaptación de Apache PDFBox (The Apache Software Foundation). Incluye métricas y CMaps de Adobe y tablas de Unicode",
        "Apache License 2.0 y avisos de terceros", "pdfbox-android-LICENSE.txt"),
    Lib("Aviso de Apache PDFBox", "The Apache Software Foundation", "NOTICE", "pdfbox-android-NOTICE.txt"),
    Lib("Liberation Sans 2.1.5", "Google Corporation y Red Hat, Inc. (incluida en PdfBox-Android)", "SIL Open Font License 1.1", "OFL-LiberationSans.txt"),
    Lib("ZXing Android Embedded 4.3", "JourneyApps", "Apache License 2.0", "apache-2.0.txt"),
    Lib("ZXing 3.4", "ZXing authors", "Apache License 2.0", "apache-2.0.txt"),
    Lib("MapLibre Native para Android 13.8", "MapLibre contributors, MapTiler.com y Mapbox (el modo Mapa)", "BSD 2-Clause", "maplibre-native-LICENSE.txt"),
    Lib("MapLibre Java 6.0 (GeoJSON y Turf)", "Mapbox y MapLibre contributors (usada por el mapa)", "MIT", "maplibre-java-LICENSE.txt"),
    Lib("MapLibre Gestures 0.0.4", "Mapbox, MapLibre contributors y Almer Thie (usada por el mapa)", "BSD 2-Clause, con partes Apache 2.0",
        "maplibre-gestures-LICENSE.txt"),
    Lib("OkHttp 4.12 y Okio 3.6", "Square, Inc. (usadas por el mapa)", "Apache License 2.0", "apache-2.0.txt"),
    Lib("Timber 5.0", "Jake Wharton (usada por el mapa)", "Apache License 2.0", "apache-2.0.txt"),
    Lib("Fondo del mapa (modo Mapa, esquemas y cámara)", "© colaboradores de OpenStreetMap, OpenMapTiles y OpenFreeMap (se descarga al abrir el mapa, o por zonas para verlo sin internet)",
        "Datos: Open Database License 1.0", "mapa-datos.txt"),
    Lib("OpenMapTiles", "OpenMapTiles (esquema y diseño de los datos del mapa)", "CC BY 4.0", "openmaptiles-LICENSE.txt"),
    Lib("Estilo Liberty del mapa", "OpenFreeMap, OSM Liberty (Maputnik) y OSM Bright (copia en la app para el mapa sin internet)",
        "BSD 3-Clause (código) y CC BY 4.0 (diseño)", "liberty-LICENSE.txt"),
    Lib("Letras Noto Sans del mapa", "Google y The Noto Project Authors (glifos para el mapa sin internet)", "SIL Open Font License 1.1", "OFL-NotoSans.txt"),
    Lib("Íconos Maki del mapa", "Mapbox (íconos del estilo Liberty, para el mapa sin internet)", "CC0 1.0 (dominio público)", "maki-CC0.txt"),
    Lib("CADCraft (nube de revisión)", "ArtCraft Team y colaboradores de CADCraft (cálculo de la nube del editor de planos)", "MIT", "cadcraft.txt"),
    Lib("Logo de INVÍAS", "Instituto Nacional de Vías (Wikimedia Commons). Marca registrada de INVÍAS; solo para el formato INVIAS",
        "Dominio público", "logo-invias.txt"),
)

/** Política de privacidad (la misma de la documentación del proyecto). */
val privacy = listOf(
    "Qué datos guarda BuildLog" to "Los proyectos, informes, textos, fotos, anotaciones y esquemas que tú creas; la fecha de cada foto y, si activas la opción, su " +
        "ubicación GPS (con la cámara de BuildLog, también la altitud, la dirección y hacia dónde apuntaba la cámara); los " +
        "datos de empresa y el logo que escribas en Configuración. Las fotos de la cámara de BuildLog quedan además en la carpeta " +
        "DCIM/BuildLog del teléfono (ver «Cámara»).",
    "Dónde quedan" to "Todo se guarda en este teléfono: dentro de la app y, las fotos de la cámara de BuildLog, en DCIM/BuildLog. " +
        "El PDF de los informes y el PDF, el DXF y el LandXML de los planos que exportas quedan además en Documents/BuildLog (Android 10 o más). " +
        "El resumen de los contratos de «Gerencial», si te conectas, también (ver «Gerencial»). BuildLog no tiene servidores propios, no usa publicidad " +
        "ni analítica y no envía tus datos a su desarrollador. " +
        "Si en el teléfono está activada la copia de seguridad de Google, Android puede guardar ahí también los informes, los " +
        "textos, las fotos (con su ubicación), los esquemas (con sus coordenadas) y la firma, hasta 25 MB; si pasan de eso, no guarda nada. Se apaga en los " +
        "ajustes de Android, y no reemplaza la copia de seguridad de BuildLog.",
    "Cuándo salen del teléfono" to "Aparte de la copia de Google (ver «Dónde quedan»), solo cuando tú lo decides: al compartir o exportar un PDF, una foto o un esquema, al crear una copia de seguridad, " +
        "si te conectas a «Gerencial» (ver esa parte) o si te unes a un equipo de Dropbox. En ese último caso los informes en PDF (con sus fotos, fechas y ubicación, si está activa), " +
        "los planos emitidos (PDF, DXF y LandXML, con sus coordenadas) y los videos de la cámara se suben a la carpeta de su " +
        "proyecto en el Dropbox del administrador, con el nombre que escribiste. Al abrir el modo Mapa, o un esquema " +
        "sobre el mapa, se descarga el fondo del mapa, y en «Mapas sin internet» se descargan las zonas que elijas; en las dos cosas solo se " +
        "piden archivos públicos, sin enviar tus datos (ver «Mapa»).",
    "Permisos" to "Al abrir BuildLog la primera vez, la app explica para qué sirve cada permiso y Android los pregunta todos juntos; " +
        "puedes negarlos o quitarlos cuando quieras en los ajustes del teléfono. Cámara: para tomar las fotos. Ubicación (opcional): " +
        "para guardar dónde se tomó cada foto (se puede desactivar en Configuración › Cámara y marca) y para mostrar en el mapa dónde estás. " +
        "Micrófono (opcional): para el sonido de los videos de la cámara; sin él se graban sin sonido. " +
        "Fotos y ubicación de las fotos (opcionales): " +
        "para ver en «Fotos» también las fotos de DCIM/BuildLog que no guardó BuildLog (por ejemplo, las copiadas desde el computador) y " +
        "leer dónde se tomaron, para el mapa; BuildLog no lee otras carpetas. Notificaciones (opcional): para los recordatorios de hacer " +
        "el informe. Internet: solo para el equipo de Dropbox, para «Gerencial» si te conectas, para el fondo del mapa (modo Mapa, esquemas y el minimapa de la marca), " +
        "para descargar los mapas sin internet que elijas y para buscar actualizaciones en GitHub: al " +
        "abrir la app y unas cuatro veces al día, aunque esté cerrada, consulta si hay una versión nueva (estable o de prueba) para avisarte, y también cuando lo pides en " +
        "Configuración › Actualizaciones; GitHub ve la dirección IP de la consulta, pero no recibe tus datos. Instalar apps: para " +
        "instalar esas actualizaciones. Huella o PIN (opcional): para bloquear la app; la huella la verifica Android y BuildLog nunca " +
        "la recibe. Dictado por voz (opcional): al tocar el micrófono de un campo, la voz la pasa a texto el reconocedor de voz del " +
        "teléfono (por ejemplo, el de Google), según su propia política; BuildLog recibe solo el texto y no graba audio.",
    "Cámara" to "La marca de las fotos (número, fecha, dirección, proyecto, informe, componente, abscisa, descripción, nota, GPS, " +
        "altitud, rumbo, persona, empresa, un texto tuyo y el logo) se arma con datos que ya están en la app y se queda en " +
        "ella: la foto guardada no la lleva pegada y solo sale del teléfono cuando compartes o exportas la foto o el PDF, o con " +
        "el equipo de Dropbox. La cámara de BuildLog guarda con cada foto la altitud (del GPS) y el rumbo de la brújula, que " +
        "mide el teléfono sin internet, y la dirección: para buscarla, con la ubicación activa y con internet, manda las " +
        "coordenadas al servicio de direcciones del teléfono (en la mayoría, el de Google, que las trata según su propia " +
        "política). Se apaga en Configuración › Cámara y marca («Buscar la dirección de cada foto») y entonces no se manda nada; la " +
        "dirección también se puede quitar de la marca. Cada foto de la cámara de BuildLog (con el botón Foto y, si no lo apagas en " +
        "Configuración › Cámara y marca, también la de los informes) se guarda sin la marca en DCIM/BuildLog/(proyecto) del teléfono, con su " +
        "fecha, su descripción y, si la ubicación está activa, dónde se tomó, la altitud y hacia dónde apuntaba la cámara dentro del " +
        "archivo (datos EXIF). Ahí la pueden ver las apps con acceso a tus fotos (por ejemplo, la galería o Google Fotos) y entra en " +
        "sus copias en la nube si las tienes activas; al compartir el archivo, esos datos van con él. Si activas «Guardar también la " +
        "foto con marca», queda al lado una copia con la marca pegada, que termina en «-marca». Borrarlas allí no las borra del " +
        "informe, que guarda su propia copia. Si activas el minimapa de la marca, mientras la cámara está abierta se descarga de " +
        "OpenFreeMap una imagen pequeña del mapa de donde estás (ese servicio ve la dirección IP del teléfono y esa zona, como en el " +
        "modo Mapa); la imagen se guarda en la app junto a cada foto y no sale del teléfono sino dentro de la marca. Los videos de " +
        "la cámara (botón Foto) quedan en esa misma carpeta de DCIM/BuildLog con la marca pegada y, si lo eliges, con sonido; no van " +
        "a los informes. Con un equipo de Dropbox, los videos de los proyectos vinculados se suben a la carpeta Videos de su proyecto.",
    "Mapa" to "El modo Mapa muestra dónde se tomaron tus fotos con GPS y, con el permiso de ubicación, dónde estás tú. Los puntos " +
        "se arman en el teléfono; el fondo del mapa (calles " +
        "y lugares, con datos de OpenStreetMap) se descarga de OpenFreeMap solo mientras el mapa está abierto. Ese servicio ve la " +
        "dirección IP del teléfono y qué zona del mapa estás mirando (al abrirlo, la de tus fotos o, si no hay, la de donde estás), " +
        "pero no recibe las fotos, sus datos ni tu ubicación. En Configuración › Mapas sin internet puedes descargar el mapa de una " +
        "zona o ciudad para verlo sin internet: es un archivo público del repositorio de versiones de BuildLog en GitHub, que se " +
        "baja solo cuando tú lo pides y sin enviar ningún dato tuyo (GitHub ve la dirección IP y qué zona se baja, como en cualquier " +
        "descarga). Las zonas quedan solo en el teléfono, no van en las copias de seguridad y se borran en esa misma pantalla. " +
        "Dentro de una zona descargada el fondo sale del teléfono, aunque haya internet; fuera de ella, de OpenFreeMap. Sin " +
        "internet y sin zona descargada se ven los puntos sin el fondo. La imagen del mapa que " +
        "agregas a un informe queda en él como una foto más. Los esquemas sobre el mapa usan el mismo fondo; el dibujo se " +
        "guarda en el teléfono y, aparte de la copia de Google (ver «Dónde quedan») y de los planos que emitas con un equipo de Dropbox, " +
        "sale únicamente si exportas o compartes el DXF, el LandXML o la imagen.",
    "Equipo de Dropbox" to "El código del equipo se guarda cifrado en el teléfono. Con él la app solo sube archivos (informes en PDF, " +
        "planos emitidos y videos) y lee los nombres de las carpetas de proyecto: la app no cambia ni borra nada en Dropbox. El código " +
        "no deja abrir ni descargar archivos, pero quien lo tenga podría, por fuera de la app, borrar o reemplazar archivos de la " +
        "carpeta del equipo (Dropbox guarda lo borrado al menos 30 días); por eso se comparte solo con el equipo, en privado, y el " +
        "administrador lo cambia cuando alguien sale. Dropbox trata esos archivos según su propia política de privacidad.",
    "Directorio del equipo" to "Si el equipo usa un directorio, lo prepara el administrador del equipo: la lista de personas (cédula, nombre, " +
        "cargo, rol, empresa y proyectos) y los datos generales de los proyectos. Llega al teléfono en un archivo cifrado y así se guarda: " +
        "la app solo abre lo de cada persona con su número de cédula. Quien tenga el código del equipo y el archivo podría leer todo el " +
        "directorio probando números de cédula; por eso lleva solo datos de trabajo. Tu cédula se guarda cifrada en este teléfono " +
        "para no pedirla cada vez. Ni la cédula ni el directorio van en las copias de seguridad, y los ingenieros nunca los suben: " +
        "solo el administrador sube el directorio a su Dropbox.",
    "Gerencial" to "Si tu empresa te invita, «Gerencial» baja a este teléfono el resumen de los contratos que te dejan ver: estado, " +
        "avance, fechas, pólizas, actas, oficios y hallazgos y, si tu cargo los ve, los valores. Lo arma tu empresa en " +
        "BuildDesk y lo guarda en un servidor que ella contrata; BuildLog te muestra cuál es antes de conectarte. A ese " +
        "servidor le llegan tu correo, tu contraseña (para entrar; no se guarda en el teléfono), un número al azar de esta " +
        "instalación, la versión de BuildLog y la dirección IP. No le llegan tus proyectos, informes, fotos ni ubicación. Se " +
        "consulta al abrir la pestaña, cuando la actualizas y unas cuatro veces al día. Lo bajado queda cifrado en el teléfono " +
        "y no va en las copias de seguridad. «Salir de Gerencial», en Configuración › Gerencial, lo borra; si tu empresa te " +
        "quita el acceso, se borra en la siguiente consulta. La cuenta y los contratos que hay en ese servidor los administra " +
        "tu empresa. Si activas el aviso de un contrato en rojo, la notificación muestra su nombre. Con los datos de ejemplo " +
        "no se usa internet.",
    "Datos de los ingenieros (Ley 1581 de 2012)" to "Cuando una empresa usa BuildLog con un equipo, la empresa es la responsable de los datos " +
        "personales que recibe (nombre, fotos, fechas y ubicación). Debe informar a sus ingenieros para qué los usa y obtener su autorización. " +
        "Cada persona puede conocer, actualizar, rectificar y pedir la supresión de sus datos ante esa empresa.",
    "Reportar un problema" to "En «Reportar un problema» (Configuración o el menú de Inicio) puedes armar un reporte con lo que escribas, la versión de" +
        " BuildLog, el modelo del teléfono, la versión de Android y, si quieres, el último error de la app (que se guarda solo en este teléfono). Se abre en tu navegador, en GitHub, y no se envía nada hasta que tú lo publicas; queda público, así que no escribas datos personales, de la obra ni del equipo.",
    "Borrar tus datos" to "Puedes borrar proyectos, informes y fotos dentro de la app (pasan 30 días en la papelera antes de borrarse del todo; " +
        "desde la papelera los puedes borrar de una vez), salir del equipo en «Equipo Dropbox», salir de «Gerencial» en Configuración, o desinstalar " +
        "BuildLog, que borra lo guardado dentro de la app. Las fotos y videos de DCIM/BuildLog y las copias de PDF, DXF y LandXML de " +
        "Documents/BuildLog quedan en el teléfono: se borran desde la galería o el administrador de archivos. Lo ya subido a Dropbox " +
        "lo administra el dueño de esa cuenta.",
)
