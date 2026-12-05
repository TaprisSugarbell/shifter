<#
Publica la version que marca android/app/build.gradle.kts: commit, etiqueta y push.

    .\publicar.ps1 "App 1.21: la cabecera de la imagen y dos arreglos"

La etiqueta es v<versionName> (v1.21) y se comprueba que no exista ya: para publicar otra version
hay que subir antes versionName y versionCode en android/app/build.gradle.kts. El cuerpo del commit
son las novedades de esa version tal como estan escritas en Changelog.kt, asi que no hay que
repetirlas aqui.

Opciones:
    -SoloCommit   deja el commit y la etiqueta hechos, sin push
    -Claude       anade la linea de coautoria de Claude Code (la usa Claude, no tu)
#>
param(
    [Parameter(Mandatory = $true)][string]$Titulo,
    [switch]$SoloCommit,
    [switch]$Claude
)

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# --- la version manda: de ahi sale la etiqueta ---
$gradle = Get-Content 'android/app/build.gradle.kts' -Raw
if ($gradle -notmatch 'versionName\s*=\s*"([^"]+)"') { throw 'No encuentro versionName en build.gradle.kts' }
$version = $Matches[1]
$tag = "v$version"
if (git tag --list $tag) {
    throw "La etiqueta $tag ya existe. Sube versionName y versionCode en android/app/build.gradle.kts."
}
if (-not (git status --porcelain)) { throw 'No hay nada que publicar.' }

# --- las novedades de esa version, de Changelog.kt ---
$notas = @()
$buf = ''
$dentro = $false
foreach ($line in Get-Content 'android/app/src/main/java/dev/shifter/mobile/Changelog.kt' -Encoding UTF8) {
    $t = $line.Trim()
    if ($t -match '^Release\("([^"]+)"') {
        if ($dentro) { break }          # empieza la version anterior: ya esta
        $dentro = ($Matches[1] -eq $version)
        continue
    }
    if (-not $dentro) { continue }
    if ($t -match '^"(.*)"\s*\+$') { $buf += $Matches[1]; continue }   # sigue en la linea siguiente
    if ($t -match '^"(.*)",?$') { $notas += "- $($buf + $Matches[1])"; $buf = ''; continue }
}
if (-not $notas) { Write-Warning "Changelog.kt no trae novedades de la $version." }

# --- commit, etiqueta y push ---
$mensaje = $Titulo
if ($notas) { $mensaje += "`n`n" + ($notas -join "`n") }
if ($Claude) { $mensaje += "`n`nCo-Authored-By: Claude Opus 5 <noreply@anthropic.com>" }

$tmp = Join-Path ([IO.Path]::GetTempPath()) "shifter-commit-$version.txt"
[IO.File]::WriteAllText($tmp, $mensaje, (New-Object Text.UTF8Encoding $false))

git add -A
git -c i18n.commitEncoding=utf-8 commit -F $tmp
if ($LASTEXITCODE -ne 0) { throw 'El commit fallo.' }
Remove-Item $tmp -Force
git tag $tag

if ($SoloCommit) {
    Write-Host "Hecho el commit y la etiqueta $tag. Falta el push." -ForegroundColor Yellow
    return
}
git push origin HEAD
if ($LASTEXITCODE -ne 0) { throw 'El push fallo (la etiqueta se queda puesta en local).' }
git push origin $tag
if ($LASTEXITCODE -ne 0) { throw 'El push de la etiqueta fallo.' }
Write-Host "Publicada la $version como $tag." -ForegroundColor Green
