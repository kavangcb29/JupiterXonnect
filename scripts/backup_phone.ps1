param(
    [string]$Serial = ""
)
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$backupRoot = Join-Path $repoRoot "backups"
$dest = Join-Path $backupRoot $stamp
$latest = Join-Path $backupRoot "latest"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $dest "logs") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $dest "synced_photos") | Out-Null

$adbArgs = @()
if ($Serial -ne "") { $adbArgs += @("-s", $Serial) }

function Invoke-AdbRaw([string[]]$ArgsList) {
    $all = $adbArgs + $ArgsList
    $out = & adb @all
    if ($LASTEXITCODE -ne 0) { throw "adb failed: $($all -join ' ')" }
    return $out
}

Write-Host "Backing up JupiterXonnect data to $dest ..."

# 1. Pull SQLite DB & SharedPreferences atomically using run-as + Python binary read
$pyPull = @"
import os, sqlite3, subprocess, sys

serial = sys.argv[1]
dest = sys.argv[2]
prefix = ['adb'] + (['-s', serial] if serial else [])

def exec_out(cmd_args):
    p = subprocess.run(prefix + ['exec-out'] + cmd_args, capture_output=True)
    return p.returncode, p.stdout

for remote_rel, local_name in [
    ('databases/jupiter_xonnect.db', 'jupiter_xonnect.db'),
    ('shared_prefs/jupiter_xonnect_prefs.xml', 'jupiter_xonnect_prefs.xml'),
]:
    rc, data = exec_out(['run-as', 'dev.jupiter.xonnect', 'cat', remote_rel])
    if rc == 0 and len(data) > 0 and not data.startswith(b'cat:'):
        with open(os.path.join(dest, local_name), 'wb') as f:
            f.write(data)

# Synced photos
rc, ls_out = exec_out(['run-as', 'dev.jupiter.xonnect', 'ls', '-1', 'files/synced_photos'])
if rc == 0:
    for line in ls_out.decode('utf-8', 'ignore').splitlines():
        name = line.strip()
        if not name or 'No such file' in name:
            continue
        rc2, pdata = exec_out(['run-as', 'dev.jupiter.xonnect', 'cat', f'files/synced_photos/{name}'])
        if rc2 == 0 and len(pdata) > 0:
            with open(os.path.join(dest, 'synced_photos', name), 'wb') as f:
                f.write(pdata)

# External 1 Hz CSV telemetry logs
rc, csv_ls = exec_out(['ls', '-1', '/storage/emulated/0/Android/data/dev.jupiter.xonnect/files/logs'])
if rc == 0:
    for line in csv_ls.decode('utf-8', 'ignore').splitlines():
        name = line.strip()
        if not name.endswith('.csv'):
            continue
        rc2, cdata = exec_out(['cat', f'/storage/emulated/0/Android/data/dev.jupiter.xonnect/files/logs/{name}'])
        if rc2 == 0 and len(cdata) > 0:
            with open(os.path.join(dest, 'logs', name), 'wb') as f:
                f.write(cdata)

# Summary CSV + verify DB
db_path = os.path.join(dest, 'jupiter_xonnect.db')
if os.path.exists(db_path):
    con = sqlite3.connect(db_path)
    rides = con.execute('SELECT id, title, scooter_name, scooter_address, start_time_ms, end_time_ms, duration_sec, start_odo_km, end_odo_km, distance_km, avg_speed_kph, max_speed_kph, avg_afe_kmpl, avg_ife_kmpl, estimated_cost_inr, csv_log_path FROM rides ORDER BY start_time_ms').fetchall()
    tot_km = sum(r[9] or 0.0 for r in rides)
    import csv
    with open(os.path.join(dest, 'rides_summary.csv'), 'w', newline='', encoding='utf-8') as cf:
        w = csv.writer(cf)
        w.writerow(['id','title','scooter_name','scooter_address','start_time_ms','end_time_ms','duration_sec','start_odo_km','end_odo_km','distance_km','avg_speed_kph','max_speed_kph','avg_afe_kmpl','avg_ife_kmpl','estimated_cost_inr','csv_log_path'])
        w.writerows(rides)
    con.close()
    print(f'Verified DB backup: {len(rides)} rides, {tot_km:.2f} km total')
else:
    print('WARNING: jupiter_xonnect.db was empty or missing on phone')
"@

python -c $pyPull $Serial $dest
if ($LASTEXITCODE -ne 0) { throw "Python phone backup step failed" }

# Update backups/latest mirror safely
if (Test-Path $latest) { Remove-Item -Recurse -Force $latest }
Copy-Item -Recurse -Force $dest $latest
Write-Host "PC backup complete -> $dest (and mirrored to $latest)"
