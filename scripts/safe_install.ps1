param(
    [string]$Serial = ""
)
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
Push-Location $repoRoot
try {
    Write-Host "Step 1/4: Creating pre-upgrade PC backup from phone..."
    if ($Serial -ne "") {
        & (Join-Path $PSScriptRoot "backup_phone.ps1") -Serial $Serial
    } else {
        & (Join-Path $PSScriptRoot "backup_phone.ps1")
    }

    Write-Host "Step 2/4: Running unit tests & building APK (never runs connectedDebugAndroidTest uninstall)..."
    & .\gradlew.bat testDebugUnitTest assembleDebug --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle build/test failed" }

    Write-Host "Step 3/4: Installing updated APK in-place (adb install -r -d preserves DB & permissions)..."
    $apk = Join-Path $repoRoot "app\build\outputs\apk\debug\app-debug.apk"
    $adbArgs = if ($Serial -ne "") { @("-s", $Serial) } else { @() }
    & adb @adbArgs install -r -d $apk
    if ($LASTEXITCODE -ne 0) { throw "adb install failed" }

    Write-Host "Step 4/4: Taking post-install verification snapshot..."
    if ($Serial -ne "") {
        & (Join-Path $PSScriptRoot "backup_phone.ps1") -Serial $Serial
    } else {
        & (Join-Path $PSScriptRoot "backup_phone.ps1")
    }
} finally {
    Pop-Location
}
