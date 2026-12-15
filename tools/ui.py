# Uso: ui.py dump | tap "<texto>" [n] | type "<texto>" | key <code> | shot <ruta>
import subprocess, sys, re, os, time, xml.etree.ElementTree as ET
sys.stdout.reconfigure(encoding='utf-8')
ADB = os.path.expandvars(r'%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe')
def adb(*a, binary=False):
    r = subprocess.run([ADB, *a], capture_output=True)
    return r.stdout if binary else r.stdout.decode('utf-8', 'replace')
def nodes():
    adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml')
    x = adb('shell', 'cat', '/sdcard/ui.xml')
    x = x[x.find('<?xml'):]
    root = ET.fromstring(x)
    out = []
    for n in root.iter('node'):
        t = n.get('text') or n.get('content-desc') or ''
        b = re.findall(r'\d+', n.get('bounds', ''))
        if t and len(b) == 4:
            x1, y1, x2, y2 = map(int, b)
            out.append((t, (x1 + x2) // 2, (y1 + y2) // 2, n.get('clickable')))
    return out
cmd = sys.argv[1]
if cmd == 'dump':
    for t, x, y, c in nodes(): print(f'{x:5},{y:5} {"C" if c=="true" else " "} {t[:70]}')
elif cmd == 'tap':
    want = sys.argv[2]; idx = int(sys.argv[3]) if len(sys.argv) > 3 else 0
    m = [n for n in nodes() if n[0] == want] or [n for n in nodes() if want.lower() in n[0].lower()]
    if len(m) <= idx: print('NO ENCONTRADO:', want); sys.exit(1)
    t, x, y, _ = m[idx]; adb('shell', 'input', 'tap', str(x), str(y)); print('tap', t, x, y)
elif cmd == 'xy':
    adb('shell', 'input', 'tap', sys.argv[2], sys.argv[3]); print('tap', sys.argv[2], sys.argv[3])
elif cmd == 'swipe':
    adb('shell', 'input', 'swipe', *sys.argv[2:7]); print('swipe')
elif cmd == 'type':
    adb('shell', 'input', 'text', sys.argv[2].replace(' ', '%s')); print('typed')
elif cmd == 'key':
    adb('shell', 'input', 'keyevent', sys.argv[2]); print('key')
elif cmd == 'shot':
    adb('shell', 'screencap', '-p', '/sdcard/s.png'); adb('pull', '/sdcard/s.png', sys.argv[2]); print('shot', sys.argv[2])
