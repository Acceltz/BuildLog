# BuildLog

App Android para hacer informes fotográficos de obra en campo: obras, informes, fotos con anotaciones, abscisa y ubicación,
hallazgos y seguimiento antes/después, planos 2D georreferenciados (también sobre planos DXF y DWG recibidos) y PDF listo
para entregar. Los ingenieros pueden enviar sus informes a una carpeta compartida de Dropbox del equipo. Android 8.0 o superior.

- **Instalar y actualizar:** los APK firmados están en [Releases](https://github.com/Acceltz/BuildLog/releases). La app avisa
  sola cuando hay una versión nueva: el canal «Estable» ve solo las estables; «Última» también las de prueba.
- **Mapas sin internet:** la publicación [`mapas`](https://github.com/Acceltz/BuildLog/releases/tag/mapas) trae las zonas
  que la app descarga.
- **Reportar un problema:** desde la app («Reportar un problema»), que abre un issue en este repositorio.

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
las fotos se quedan en el teléfono y solo salen a la carpeta de Dropbox del equipo o a donde la persona los comparta. La política completa está en la app («Acerca de y licencias»).

## Licencias
Las bibliotecas, letras y datos de terceros que usa la app llevan su licencia en
[`src/main/assets/licencias/`](src/main/assets/licencias/). El código de BuildLog es de su titular, Accelt: todos los derechos
reservados (se puede leer, pero no copiar ni redistribuir sin permiso).
