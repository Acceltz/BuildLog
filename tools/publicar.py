# Publica la versión actual de BuildLog en GitHub Releases del repositorio público de la app (código y versiones juntos).
# Mientras haya teléfonos con la 0.23.0 o antes (buscan en el repositorio viejo de versiones), la publica también allá.
# Antes de publicar: git push (la etiqueta de la versión queda en el último commit de main en GitHub).
# Uso: python tools/publicar.py "Notas de la versión" [--prueba]
#   sin --prueba: versión estable (la ven los canales «Estable» y «Última»)
#   con --prueba: pre-release (solo la ve el canal «Última»)
# Requiere: gh con sesión iniciada y la llave de publicación configurada en ~/.gradle/gradle.properties.
import os, re, subprocess, sys, shutil, tempfile

REPO = "Acceltz/BuildLog"
# Repositorio viejo, solo de APK: quitarlo de aquí cuando todos los teléfonos tengan la 0.23.1 o una más nueva (y luego borrarlo).
OLD = ["Acceltz/BuildLog-releases"]
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
args = [a for a in sys.argv[1:] if not a.startswith("--")]
prueba = "--prueba" in sys.argv
if not args:
    sys.exit(__doc__ or "Falta la nota de la versión")
notes = args[0]

g = open(os.path.join(root, "build.gradle.kts"), encoding="utf-8").read()
name = re.search(r'versionName = "([^"]+)"', g).group(1)
code = re.search(r"versionCode = (\d+)", g).group(1)
tag = f"v{name}"

gradlew = os.path.join(root, "gradlew.bat" if os.name == "nt" else "gradlew")
subprocess.run([gradlew, "-q", "assembleRelease"], cwd=root, check=True)
apk = os.path.join(root, "build", "outputs", "apk", "release", "app-release.apk")
tmp = os.path.join(tempfile.mkdtemp(), f"BuildLog-{name}-{code}.apk")
shutil.copy(apk, tmp)

for repo in [REPO] + OLD:
    cmd = ["gh", "release", "create", tag, tmp, "--repo", repo, "--title", f"BuildLog {name}", "--notes", notes]
    if prueba:
        cmd.append("--prerelease")
    subprocess.run(cmd, check=True)
    print(f"Publicada BuildLog {name} ({code}) {'de prueba' if prueba else 'estable'} en {repo}")
