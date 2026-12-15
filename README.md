# BuildLog

App Android para hacer informes fotográficos de obra en campo: fotos con marca, anotaciones, abscisa y ubicación, hallazgos
con seguimiento antes/después, planos 2D georreferenciados (también sobre planos DXF y DWG recibidos), mapa sin internet y
PDF listo para entregar. Los ingenieros pueden enviar sus informes a una carpeta compartida de Dropbox del equipo.
Android 8.0 o superior.

**Versión estable actual: [0.16.0](https://github.com/Acceltz/BuildLog/releases/latest).** Todas las versiones, con su
APK, están en [Releases](https://github.com/Acceltz/BuildLog/releases).

## Instalar por primera vez
1. En el teléfono, abre la [última versión estable](https://github.com/Acceltz/BuildLog/releases/latest) y descarga el
   archivo `BuildLog-<versión>-<número>.apk`.
2. Ábrelo. Android pedirá permitir la instalación desde el navegador o el gestor de archivos; acéptalo solo para esta instalación.
3. Si vienes de otro teléfono, restaura tu copia en Configuración › Copia de seguridad › Restaurar copia.

## Actualizar
Dentro de la app: **Configuración › Actualizaciones**.
- **Estable**: la versión recomendada para el trabajo diario.
- **Última**: incluye las versiones de prueba (marcadas aquí como *Pre-release*). Pueden tener fallos.

La app verifica antes de instalar que la actualización sea de BuildLog, más nueva que la instalada y firmada con la misma llave.
Las versiones se numeran 0.x.y (arreglos en el tercer número, funciones nuevas en el segundo). Hasta el 13 de diciembre de 2026
se llamaban 2.x: 2.0 = 0.7.0, 2.0.1 = 0.7.1, 2.0.2 = 0.7.2, 2.1 = 0.8.0, 2.2 = 0.9.0, 2.3 = 0.10.0, 2.4 = 0.11.0, 2.6 = 0.13.0,
2.7 = 0.14.0, 2.8 = 0.15.0, 2.9 = 0.16.0. Hasta la 0.23.0 las versiones se publicaban en un repositorio aparte,
`Acceltz/BuildLog-releases`; desde la 0.23.1 todo está aquí.

## Comprobar que el APK es auténtico
Todos los APK van firmados con el mismo certificado (`CN=BuildLog`). Huella SHA-256:

```
c6ce62d0d26abf6d589388b99beefe6d1da0690d87db866ffc7c1e8583cdea88
```

Con las herramientas de Android: `apksigner verify --print-certs BuildLog-<versión>-<número>.apk`.
Un APK con otra huella no es de BuildLog: no lo instales.

## Mapas sin internet
La publicación [`mapas`](https://github.com/Acceltz/BuildLog/releases/tag/mapas) trae las zonas que la app descarga
(recortes del mapa de OpenFreeMap; datos © colaboradores de OpenStreetMap, ODbL).

## Reportar un problema
Desde la app: **Reportar un problema** arma el reporte y lo abre como issue en este repositorio. Nada sale del teléfono hasta
que lo publicas.

## Compilar
Requisitos: JDK 17 y Android SDK 36.

```
./gradlew assembleDebug        # «BuildLog pruebas» (co.buildlog.app.debug), se instala aparte de la real
./gradlew testDebugUnitTest    # pruebas en el PC
./gradlew assembleRelease      # necesita la llave de publicación (ver abajo)
```

La versión de publicación se firma con una llave que **no está en el repositorio**. Gradle la busca en
`~/.gradle/gradle.properties` (`BUILDLOG_KEYSTORE`, `BUILDLOG_KEYSTORE_PASSWORD`, `BUILDLOG_KEY_ALIAS`). Sin ella no se pueden
publicar actualizaciones: los teléfonos rechazan un APK firmado con otra llave. `python tools/publicar.py "notas" [--prueba]`
compila, firma y publica la versión en Releases.

## Privacidad
BuildLog no tiene servidores propios, no usa publicidad ni analítica y no envía los datos a su desarrollador: los informes y
las fotos se quedan en el teléfono y solo salen a la carpeta de Dropbox del equipo o a donde la persona los comparta.
La política completa está en la app: Configuración › Privacidad.

## Licencias
Las bibliotecas, letras y datos de terceros que usa la app llevan su licencia en
[`src/main/assets/licencias/`](src/main/assets/licencias/) y en la app (Configuración › Acerca de y licencias). El código de
BuildLog es de su titular, Accelt: todos los derechos reservados (se puede leer, pero no copiar ni redistribuir sin permiso).
