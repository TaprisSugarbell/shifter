<#
Compila las dos APK (la completa y la receptora) y las deja en APK\ con el nombre de la version.

    .\compilar.ps1              compila y pasa los tests
    .\compilar.ps1 -SinTests    solo compila (mas rapido)
    .\compilar.ps1 -Instalar    ademas las instala en el movil conectado (adb)

La version sale de android\app\build.gradle.kts, asi que los APK quedan como
APK\Shifter-<version>.apk y APK\Shifter-Receptor-<version>.apk.
#>
param(
    [switch]$SinTests,
    [switch]$Instalar
)

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

$gradle = Get-Content 'android/app/build.gradle.kts' -Raw
if ($gradle -notmatch 'versionName\s*=\s*"([^"]+)"') { throw 'No encuentro versionName en build.gradle.kts' }
$version = $Matches[1]

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $jdk = Get-ChildItem "$env:USERPROFILE\.jdks" -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path "$($_.FullName)\bin\java.exe" } | Sort-Object Name -Descending | Select-Object -First 1
    if (-not $jdk) { throw 'No encuentro un JDK: pon JAVA_HOME a mano.' }
    $env:JAVA_HOME = $jdk.FullName
}

$tareas = @()
if (-not $SinTests) { $tareas += 'testCompletaDebugUnitTest' }
$tareas += 'assembleCompletaRelease', 'assembleReceptoraRelease'

Write-Host "Compilando la $version ($($tareas -join ' '))..." -ForegroundColor Cyan
Push-Location android
$log = Join-Path $env:TEMP "shifter-build-$version.log"
& .\gradlew.bat --offline -q @tareas *> $log
$codigo = $LASTEXITCODE
Pop-Location
if ($codigo -ne 0) {
    Get-Content $log -Tail 40
    throw "La compilacion fallo (el registro completo esta en $log)."
}

New-Item -ItemType Directory -Force APK | Out-Null
$salidas = @(
    @{ src = 'android/app/build/outputs/apk/completa/release/app-completa-release.apk';   dst = "APK/Shifter-$version.apk" }
    @{ src = 'android/app/build/outputs/apk/receptora/release/app-receptora-release.apk'; dst = "APK/Shifter-Receptor-$version.apk" }
)
foreach ($s in $salidas) {
    Copy-Item $s.src $s.dst -Force
    Write-Host ("  {0}  ({1:N0} KB)" -f $s.dst, ((Get-Item $s.dst).Length / 1KB)) -ForegroundColor Green
}

if ($Instalar) {
    $adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    if (-not (Test-Path $adb)) { throw "No encuentro adb en $adb" }
    foreach ($s in $salidas) { & $adb install -r $s.dst }
}
Write-Host "Listo: la $version esta en APK\." -ForegroundColor Green
