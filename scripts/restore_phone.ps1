param(
    [string]$BackupDir = "",
    [string]$Serial = ""
)
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
if ($BackupDir -eq "") {
    $BackupDir = Join-Path (Join-Path $repoRoot "backups") "latest"
}
if (-not (Test-Path $BackupDir)) {
    throw "Backup folder not found: $BackupDir"
}

$pyRestore = @"
import glob, os, sqlite3, subprocess, sys

serial = sys.argv[1]
src_dir = sys.argv[2]
prefix = ['adb'] + (['-s', serial] if serial else [])

def adb(*args):
    subprocess.run(prefix + list(args), check=True)

adb('shell', 'am', 'force-stop', 'dev.jupiter.xonnect')
adb('shell', 'mkdir', '-p', '/data/local/tmp/jx_restore/logs', '/data/local/tmp/jx_restore/photos')

db_file = os.path.join(src_dir, 'jupiter_xonnect.db')
if not os.path.exists(db_file):
    raise FileNotFoundError(f'Missing {db_file}')

con = sqlite3.connect(db_file)
cnt, km = con.execute('SELECT COUNT(*), COALESCE(SUM(distance_km),0) FROM rides').fetchone()
con.close()
print(f'Restoring {cnt} rides ({km:.2f} km) from {db_file}...')

adb('push', db_file, '/data/local/tmp/jx_restore/jupiter_xonnect.db')

prefs_file = os.path.join(src_dir, 'jupiter_xonnect_prefs.xml')
has_prefs = os.path.exists(prefs_file)
if has_prefs:
    adb('push', prefs_file, '/data/local/tmp/jx_restore/prefs.xml')

cmd_core = (
    "run-as dev.jupiter.xonnect sh -c '"
    "mkdir -p databases shared_prefs files/synced_photos /storage/emulated/0/Android/data/dev.jupiter.xonnect/files/logs && "
    "rm -f databases/jupiter_xonnect.db* && "
    "cp /data/local/tmp/jx_restore/jupiter_xonnect.db databases/jupiter_xonnect.db && "
    "chmod 660 databases/jupiter_xonnect.db"
)
if has_prefs:
    cmd_core += " && cp /data/local/tmp/jx_restore/prefs.xml shared_prefs/jupiter_xonnect_prefs.xml && chmod 660 shared_prefs/jupiter_xonnect_prefs.xml"
cmd_core += "'"
adb('shell', cmd_core)

for csv_p in sorted(glob.glob(os.path.join(src_dir, 'logs', '*.csv'))):
    bn = os.path.basename(csv_p)
    adb('push', csv_p, f'/data/local/tmp/jx_restore/logs/{bn}')
adb('shell', "run-as dev.jupiter.xonnect sh -c 'cp /data/local/tmp/jx_restore/logs/*.csv /storage/emulated/0/Android/data/dev.jupiter.xonnect/files/logs/ 2>/dev/null || true'")

for img_p in sorted(glob.glob(os.path.join(src_dir, 'synced_photos', '*'))):
    if os.path.isfile(img_p):
        bn = os.path.basename(img_p)
        adb('push', img_p, f'/data/local/tmp/jx_restore/photos/{bn}')
adb('shell', "run-as dev.jupiter.xonnect sh -c 'cp /data/local/tmp/jx_restore/photos/* files/synced_photos/ 2>/dev/null || true'")

adb('shell', 'rm', '-rf', '/data/local/tmp/jx_restore')
print('Restore finished cleanly.')
"@

python -c $pyRestore $Serial $BackupDir
if ($LASTEXITCODE -ne 0) { throw "Restore failed" }
