import subprocess, sys, os, time, re
sys.stdout.reconfigure(encoding='utf-8')
U = sys.argv[1]; steps = sys.argv[2:]
ADB = os.path.expandvars(r'%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe')
def ok():
    w = subprocess.run([ADB, 'shell', 'dumpsys', 'window'], capture_output=True, text=True, errors='replace').stdout
    f = re.search(r'mCurrentFocus=.*', w); k = 'isKeyguardShowing=true' in w
    return (f and 'co.buildlog.app' in f.group(0) and not k), (f.group(0) if f else '?')
for s in steps:
    good, foc = ok()
    if not good and not s.startswith('allow:'):
        print('PARO: la app no está al frente ->', foc); sys.exit(2)
    cmd, _, arg = s.partition(':')
    if cmd == 'allow': cmd, _, arg = arg.partition(':')
    a = [cmd] + (arg.split('|') if arg else [])
    r = subprocess.run([sys.executable, '-I', U] + a, capture_output=True, text=True, encoding='utf-8')
    print(s, '->', (r.stdout.strip() or r.stderr.strip())[:120])
    if 'NO ENCONTRADO' in r.stdout: sys.exit(3)
    time.sleep(1.3)
