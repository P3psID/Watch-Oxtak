# Installe l'appli watchface (avec l'onboarding) comme APPLICATION SYSTEME, puis redemarre la montre.
# Il faut une ROM userdebug deverrouillee. Une seule montre branchee.
# Compiler d'abord : .\gradlew.bat assembleDebug
# Usage : powershell -ExecutionPolicy Bypass -File .\system\installer.ps1
param(
    [string]$Serial = "0123456789",
    [string]$Apk = "$PSScriptRoot\..\app\build\outputs\apk\debug\app-debug.apk",
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)
$ErrorActionPreference = 'Continue'
function Stop-Install($msg) { Write-Host "ARRET : $msg" -ForegroundColor Red; exit 1 }
function Wait-Boot {
    Start-Sleep 25
    for ($i = 0; $i -lt 90; $i++) {
        if ((& $Adb -s $Serial shell getprop sys.boot_completed 2>$null | Out-String).Trim() -eq '1') { return }
        Start-Sleep 5
    }
    Stop-Install "la montre ne repond plus. Souvent le cable USB apres un redemarrage : la rebrancher, puis relancer ce script."
}

if (-not (Test-Path $Apk)) { Stop-Install "APK introuvable : $Apk (lancer .\gradlew.bat assembleDebug)" }
if ((& $Adb -s $Serial get-state 2>$null) -ne 'device') { Stop-Install "montre $Serial introuvable." }
if ((& $Adb -s $Serial shell getprop ro.build.type | Out-String).Trim() -ne 'userdebug') { Stop-Install "il faut une ROM userdebug." }

& $Adb -s $Serial root | Out-Null; Start-Sleep 4
& $Adb -s $Serial remount | Out-Null
& $Adb -s $Serial shell "touch /system/.test && rm /system/.test"
if ($LASTEXITCODE -ne 0) {
    # Premiere fois sur cette montre : desactiver la verification du systeme, puis redemarrer.
    & $Adb -s $Serial disable-verity
    & $Adb -s $Serial reboot; Wait-Boot
    & $Adb -s $Serial root | Out-Null; Start-Sleep 4
    & $Adb -s $Serial remount | Out-Null
    & $Adb -s $Serial shell "touch /system/.test && rm /system/.test"
    if ($LASTEXITCODE -ne 0) { Stop-Install "la partition systeme n'est pas modifiable." }
}

$dir = "/system/priv-app/WatchFace"
& $Adb -s $Serial shell "mkdir -p $dir"
# Les permissions d'abord : une appli privilegiee sans sa liste blanche peut bloquer le demarrage.
& $Adb -s $Serial push "$PSScriptRoot\privapp-permissions-com.watchai.watchface.xml" /system/etc/permissions/
if ($LASTEXITCODE -ne 0) { Stop-Install "liste de permissions non copiee. NE PAS redemarrer." }
& $Adb -s $Serial push "$PSScriptRoot\sysconfig-com.watchai.watchface.xml" /system/etc/sysconfig/
# Une copie ordinaire (installee par adb install) passerait devant la version systeme : on la retire.
if ((& $Adb -s $Serial shell pm path com.watchai.watchface | Out-String) -match '/data/app/') {
    & $Adb -s $Serial uninstall com.watchai.watchface | Out-Null
}
& $Adb -s $Serial push $Apk "$dir/WatchFace.apk"
if ($LASTEXITCODE -ne 0) { Stop-Install "APK non copie." }
& $Adb -s $Serial shell "chmod 755 $dir && chmod 644 $dir/WatchFace.apk /system/etc/permissions/privapp-permissions-com.watchai.watchface.xml /system/etc/sysconfig/sysconfig-com.watchai.watchface.xml && restorecon -R $dir /system/etc/permissions /system/etc/sysconfig"
if ($LASTEXITCODE -ne 0) { Stop-Install "droits non appliques. NE PAS redemarrer." }

& $Adb -s $Serial reboot; Wait-Boot
# Android 13 memorise a part « l'appli d'accueil par defaut » (role HOME), que lit le glissement depuis le bas.
# Sans ce reglage, ce geste mene au bureau Android d'origine au lieu de la watchface. Une seule fois suffit.
& $Adb -s $Serial shell cmd role add-role-holder android.app.role.HOME com.watchai.watchface
if ($LASTEXITCODE -ne 0) { Stop-Install "watchface non definie comme accueil par defaut : relancer ce script." }
Write-Host "Installe : $((& $Adb -s $Serial shell pm path com.watchai.watchface | Out-String).Trim())" -ForegroundColor Green
Write-Host "Rappel : si les services Google sont installes, relancer leurs correctifs apres ce redemarrage."
