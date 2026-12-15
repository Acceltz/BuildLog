#!/usr/bin/env python3
"""
Mapas sin internet de BuildLog (tarea 1.11): prepara en el PC lo que la app descarga o trae.

Hace tres cosas (solo con la biblioteca estándar de Python):
  1. Comprueba que está la herramienta `pmtiles` (go-pmtiles). No la baja: si falta, dice de dónde sacarla.
  2. Recorta cada zona del planeta PMTiles semanal de OpenFreeMap (sin bajar el planeta: lee solo los pedazos de la zona)
     y escribe `zonas.json` con tamaño, SHA-256 y fecha de los datos. Salen FUERA del repo (por defecto
     local/pruebas/mapas dentro del repositorio, carpeta ignorada por git), listos para subirlos como archivos de la publicación «mapas».
     Una copia de `zonas.json` va al APK (src/main/assets/mapa/zonas.json), para ver la lista sin internet.
  3. Baja el estilo Liberty tal cual, los glifos de las letras (solo los rangos que bastan para el español) y los
     íconos (sprites) a src/main/assets/mapa/. La app arma el estilo sin internet a partir de esa copia (OfflineStyle.kt).

Uso (desde la raíz del repo; con -I para que Python no cargue nada de otras carpetas):
  python -I tools/mapas/recortar.py                       todo
  python -I tools/mapas/recortar.py --solo-recursos       solo estilo, letras e íconos (para el APK)
  python -I tools/mapas/recortar.py --solo-zonas --zonas barranquilla,cartagena
Opciones: --pmtiles RUTA (el ejecutable), --salida CARPETA, --version 20261122_124456_pt (del planeta), --rehacer.

Cada 3-6 meses: correrlo otra vez, subir los .pmtiles nuevos y el zonas.json a la publicación «mapas» de
Acceltz/BuildLog (ver OfflineMaps.CATALOG_URL en la app) y, si se quiere, sacar versión con el zonas.json nuevo.
Términos de OpenFreeMap: User-Agent propio y pocas conexiones a la vez (--download-threads=4).
"""
import argparse
import datetime
import hashlib
import json
import re
import shutil
import subprocess
import sys
import urllib.parse
import urllib.request
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
ASSETS = RAIZ / "src" / "main" / "assets" / "mapa"
SALIDA = RAIZ / "local" / "pruebas" / "mapas"
PMTILES = RAIZ / "local" / "herramientas" / "pmtiles" / "pmtiles.exe"
INDICE = "https://btrfs.openfreemap.com/files.txt"
PLANETA = "https://btrfs.openfreemap.com/areas/planet/{v}/"
ESTILO = "https://tiles.openfreemap.org/styles/liberty"
# Rangos Unicode de las letras: latín básico y Latin-1 (tildes, ñ, ¿¡), latín extendido A, y comillas y rayas.
RANGOS = ["0-255", "256-511", "8192-8447"]
# La app usa esta letra para el número de fotos de cada grupo en el mapa (MapLayers.add).
LETRA_APP = "Noto Sans Bold"
UA = "BuildLog-mapas/1.0 (tools/mapas/recortar.py)"

# Zonas: recuadro oeste, sur, este, norte (grados). Medidas de la investigación de mapas sin internet (B.2).
# «buscar»: otras palabras para el filtro de la app. «max_mb»: tope; si se pasa, se baja un zoom (solo la base).
ZONAS = [
    dict(id="bogota", nombre="Bogotá", lugar="Bogotá D.C.", buscar="Cundinamarca",
         recuadro=[-74.23, 4.46, -73.99, 4.84], zoom=14),
    dict(id="barranquilla", nombre="Barranquilla y su área metropolitana", lugar="Atlántico",
         buscar="Soledad Malambo Puerto Colombia Galapa", recuadro=[-74.95, 10.85, -74.72, 11.10], zoom=14),
    dict(id="cartagena", nombre="Cartagena", lugar="Bolívar", buscar="Cartagena de Indias",
         recuadro=[-75.57, 10.30, -75.43, 10.46], zoom=14),
    dict(id="santa-marta", nombre="Santa Marta y El Rodadero", lugar="Magdalena", buscar="Rodadero Taganga",
         recuadro=[-74.24, 11.17, -74.15, 11.27], zoom=14),
    dict(id="atlantico", nombre="Atlántico (todo el departamento)", lugar="Atlántico",
         buscar="Barranquilla Soledad Malambo Puerto Colombia Sabanalarga Baranoa", recuadro=[-75.28, 10.26, -74.70, 11.11], zoom=14),
    dict(id="colombia", nombre="Colombia (vista general, de lejos)", lugar="Colombia", buscar="país base",
         recuadro=[-82.0, -4.3, -66.8, 13.6], zoom=9, max_mb=15),
]


def say(*a):
    print(*a, flush=True)


def bajar(url, limite=30 * 1024 * 1024):
    """Baja [url] a memoria (con tope de tamaño). Lo bajado son datos: nunca se ejecuta."""
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=60) as r:
        data = r.read(limite + 1)
    if len(data) > limite:
        raise SystemExit(f"{url} pesa más de {limite} bytes: se para por si acaso.")
    return data


def sha256(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def cabecera(p):
    """Zoom mínimo y máximo de un PMTiles v3 (y comprueba que lo sea)."""
    with open(p, "rb") as f:
        h = f.read(127)
    if len(h) < 127 or h[:7] != b"PMTiles" or h[7] != 3:
        raise SystemExit(f"{p} no es un PMTiles v3.")
    return h[100], h[101]


# ---------- 1. la herramienta ----------
def herramienta(ruta):
    for c in [ruta, shutil.which("pmtiles"), str(PMTILES)]:
        if c and Path(c).is_file():
            out = subprocess.run([c, "version"], capture_output=True, text=True)
            if out.returncode == 0:
                say("Herramienta:", out.stdout.strip().splitlines()[0])
                return c
    raise SystemExit(
        "Falta la herramienta «pmtiles» (go-pmtiles, un solo ejecutable).\n"
        "Bájala de su publicación oficial: https://github.com/protomaps/go-pmtiles/releases\n"
        "(en Windows, go-pmtiles_<versión>_Windows_x86_64.zip), comprueba que su SHA-256 sea el que muestra esa página,\n"
        f"descomprímela en una carpeta propia (por ejemplo {PMTILES.parent}) y pásala con --pmtiles RUTA.")


# ---------- 2. las zonas ----------
def version_planeta(forzada):
    """La versión más nueva del planeta que ya está completa («done») y tiene tiles.pmtiles."""
    lineas = bajar(INDICE).decode("utf-8").splitlines()
    vs = {}
    for l in lineas:
        m = re.match(r"^areas/planet/(\d{8}_\d{6}_pt)/(.+)$", l.strip())
        if m:
            vs.setdefault(m.group(1), set()).add(m.group(2))
    listas = sorted(v for v, fs in vs.items() if "tiles.pmtiles" in fs and "done" in fs)
    if forzada:
        if forzada not in listas:
            raise SystemExit(f"La versión {forzada} no está completa en {INDICE}. Hay: {', '.join(listas[-4:])}")
        return forzada
    if not listas:
        raise SystemExit(f"No encontré ningún planeta PMTiles completo en {INDICE}.")
    return listas[-1]


def fecha_datos(v):
    """Fecha de los datos de OpenStreetMap de esa versión (archivo osm_date); si no está, la del nombre."""
    try:
        t = bajar(PLANETA.format(v=v) + "osm_date", 1000).decode("utf-8").strip()
        return datetime.date.fromisoformat(t[:10]).isoformat()
    except Exception:
        return f"{v[0:4]}-{v[4:6]}-{v[6:8]}"


def tamano_previsto(pm, url, z, maxzoom, salida):
    """MB que pesaría el recorte (con --dry-run, sin bajar las teselas); None si no se pudo leer."""
    bbox = ",".join(str(x) for x in z["recuadro"])
    out = subprocess.run([pm, "extract", url, str(salida / "no-se-crea.pmtiles"), f"--bbox={bbox}", f"--maxzoom={maxzoom}",
                          "--dry-run", "--download-threads=4"], capture_output=True, text=True)
    m = re.search(r"archive size of ([\d.]+) (B|KB|MB|GB)", out.stdout + out.stderr)
    if not m:
        return None
    return float(m.group(1)) * {"B": 1e-6, "KB": 1e-3, "MB": 1, "GB": 1000}[m.group(2)]


def recortar(pm, v, fecha, z, salida, rehacer):
    url = PLANETA.format(v=v) + "tiles.pmtiles"
    dest = salida / f"{z['id']}-{fecha.replace('-', '')}.pmtiles"
    if dest.is_file() and dest.stat().st_size > 0 and not rehacer:
        say(f"  {dest.name}: ya estaba (usa --rehacer para volver a recortarla)")
        return dest
    maxzoom = z["zoom"]
    if "max_mb" in z:
        while maxzoom > 4:
            mb = tamano_previsto(pm, url, z, maxzoom, salida)
            say(f"  {z['id']}: hasta zoom {maxzoom} pesaría {mb if mb is not None else '?'} MB")
            if mb is not None and mb <= z["max_mb"]:
                break
            maxzoom -= 1
    tmp = dest.with_suffix(".pmtiles.tmp")
    tmp.unlink(missing_ok=True)
    bbox = ",".join(str(x) for x in z["recuadro"])
    say(f"  recortando {z['id']} (zoom 0-{maxzoom}, {bbox})…")
    out = subprocess.run([pm, "extract", url, str(tmp), f"--bbox={bbox}", f"--maxzoom={maxzoom}", "--download-threads=4"],
                         capture_output=True, text=True)
    log = (out.stdout + out.stderr).splitlines()
    if out.returncode != 0:
        tmp.unlink(missing_ok=True)
        raise SystemExit(f"pmtiles extract falló con {z['id']}:\n" + "\n".join(log[-15:]))
    for l in log:
        if "transferred" in l or "Completed" in l:
            say("   ", l.split(": ", 1)[-1])
    cabecera(tmp)
    if "max_mb" in z and tmp.stat().st_size > z["max_mb"] * 1024 * 1024 * 1.1:
        raise SystemExit(f"{z['id']} quedó de {tmp.stat().st_size} bytes, más que su tope de {z['max_mb']} MB.")
    tmp.replace(dest)
    return dest


def ultimo(salida, zid):
    """El paquete más nuevo de la zona en la carpeta de salida (el nombre lleva la fecha de los datos)."""
    fs = sorted(p for p in salida.glob(f"{zid}-*.pmtiles") if re.fullmatch(rf"{re.escape(zid)}-\d{{8}}\.pmtiles", p.name))
    return fs[-1] if fs else None


def catalogo(salida):
    """zonas.json con todas las zonas que tengan paquete en la carpeta de salida. La url es relativa al catálogo."""
    zonas = []
    for z in ZONAS:
        p = ultimo(salida, z["id"])
        if not p:
            continue
        minz, maxz = cabecera(p)
        d = re.search(r"-(\d{8})\.pmtiles$", p.name).group(1)
        zonas.append({"id": z["id"], "nombre": z["nombre"], "lugar": z["lugar"], "buscar": z["buscar"], "recuadro": z["recuadro"],
                      "zoom": [minz, maxz], "bytes": p.stat().st_size, "sha256": sha256(p),
                      "datos": f"{d[0:4]}-{d[4:6]}-{d[6:8]}", "url": p.name})
    cat = {"version": 1, "generado": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), "zonas": zonas}
    texto = json.dumps(cat, ensure_ascii=False, indent=1) + "\n"
    (salida / "zonas.json").write_bytes(texto.encode("utf-8"))
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS / "zonas.json").write_bytes(texto.encode("utf-8"))
    for z in zonas:
        say(f"  {z['id']:<13} {z['bytes'] / 1048576:6.1f} MB  zoom {z['zoom'][0]}-{z['zoom'][1]}  sha256 {z['sha256']}")
    say(f"Catálogo: {salida / 'zonas.json'} (y copia en {ASSETS / 'zonas.json'})")


def leeme(salida):
    (salida / "LEEME.txt").write_text(
        "Mapas sin internet de BuildLog: zonas recortadas del mapa de OpenFreeMap (https://openfreemap.org).\n\n"
        "Datos: © colaboradores de OpenStreetMap, licencia ODbL 1.0 (https://www.openstreetmap.org/copyright).\n"
        "Esquema: © OpenMapTiles, CC BY 4.0 (https://openmaptiles.org). Paquetes PMTiles sin cambios en los datos.\n"
        "Crédito: «OpenFreeMap © OpenMapTiles Data from OpenStreetMap».\n"
        "zonas.json: catálogo que lee la app (nombre, recuadro, tamaño, SHA-256, fecha de los datos).\n",
        encoding="utf-8")


# ---------- 3. estilo, letras e íconos para el APK ----------
def fuentes(estilo):
    """Las letras que usa el estilo (cada text-font es una lista de nombres) más la que usa la app."""
    pilas = set()
    for l in estilo.get("layers", []):
        f = l.get("layout", {}).get("text-font")
        if isinstance(f, list) and f and all(isinstance(x, str) for x in f) and f[0] not in ("literal", "get", "case", "match", "step"):
            pilas.add(",".join(f))
        elif isinstance(f, list):  # expresión: se toman los nombres de letra que aparezcan
            for x in json.dumps(f).split('"'):
                if x.startswith("Noto ") or x.startswith("Open Sans"):
                    pilas.add(x)
    pilas.add(LETRA_APP)
    return sorted(pilas)


def recursos():
    crudo = bajar(ESTILO, 5 * 1024 * 1024)
    estilo = json.loads(crudo)
    srcs = estilo.get("sources", {})
    say("Estilo Liberty:", len(crudo), "bytes;", len(estilo.get("layers", [])), "capas; fuentes de datos:",
        ", ".join(f"{k} ({v.get('type')})" for k, v in srcs.items()))
    if "openmaptiles" not in srcs:
        say("  OJO: el estilo ya no tiene la fuente «openmaptiles»; la app usará su primera fuente vectorial.")
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS / "liberty.json").write_bytes(crudo)
    # Íconos: el nombre local es lo último de la dirección (igual que en OfflineStyle.build).
    sp = estilo.get("sprite")
    urls = [sp] if isinstance(sp, str) else [s["url"] for s in (sp or [])]
    dsp = ASSETS / "sprites"
    shutil.rmtree(dsp, ignore_errors=True)
    dsp.mkdir(parents=True)
    total = 0
    for u in urls:
        base = u.rsplit("/", 1)[1]
        for suf in [".json", ".png", "@2x.json", "@2x.png"]:
            b = bajar(u + suf, 5 * 1024 * 1024)
            (dsp / (base + suf)).write_bytes(b)
            total += len(b)
    say(f"Íconos: {len(urls) * 4} archivos, {total} bytes")
    # Letras: {fontstack} va con %20 en la dirección; en el APK, la carpeta con espacios (MapLibre la decodifica).
    plantilla = estilo["glyphs"]
    dfu = ASSETS / "fuentes"
    shutil.rmtree(dfu, ignore_errors=True)
    total = n = 0
    for pila in fuentes(estilo):
        (dfu / pila).mkdir(parents=True, exist_ok=True)
        for r in RANGOS:
            u = plantilla.replace("{fontstack}", urllib.parse.quote(pila)).replace("{range}", r)
            b = bajar(u, 2 * 1024 * 1024)
            (dfu / pila / f"{r}.pbf").write_bytes(b)
            total += len(b); n += 1
    say(f"Letras: {', '.join(fuentes(estilo))}; {n} archivos, {total} bytes")
    todo = sum(p.stat().st_size for p in ASSETS.rglob("*") if p.is_file())
    say(f"assets/mapa en total: {todo} bytes ({todo / 1048576:.2f} MB, sin comprimir)")


def main():
    for st in (sys.stdout, sys.stderr):
        if hasattr(st, "reconfigure"):
            st.reconfigure(encoding="utf-8", errors="replace")
    a = argparse.ArgumentParser(description="Mapas sin internet de BuildLog: recorta zonas y prepara los recursos del APK.")
    a.add_argument("--pmtiles", help="ruta del ejecutable pmtiles")
    a.add_argument("--salida", default=str(SALIDA), help="carpeta de los paquetes (fuera del repo)")
    a.add_argument("--zonas", help="ids separados por coma (por defecto, todas)")
    a.add_argument("--version", help="versión del planeta de OpenFreeMap (por defecto, la más nueva completa)")
    a.add_argument("--solo-recursos", action="store_true", help="solo estilo, letras e íconos")
    a.add_argument("--solo-zonas", action="store_true", help="solo las zonas y zonas.json")
    a.add_argument("--rehacer", action="store_true", help="volver a recortar aunque el paquete ya esté")
    o = a.parse_args()
    if not o.solo_recursos:
        pm = herramienta(o.pmtiles)
        salida = Path(o.salida)
        salida.mkdir(parents=True, exist_ok=True)
        v = version_planeta(o.version)
        fecha = fecha_datos(v)
        say(f"Planeta de OpenFreeMap: {v} (datos de OpenStreetMap del {fecha})")
        pedidas = set(o.zonas.split(",")) if o.zonas else None
        for z in ZONAS:
            if pedidas is None or z["id"] in pedidas:
                recortar(pm, v, fecha, z, salida, o.rehacer)
        catalogo(salida)
        leeme(salida)
    if not o.solo_zonas:
        recursos()


if __name__ == "__main__":
    main()
