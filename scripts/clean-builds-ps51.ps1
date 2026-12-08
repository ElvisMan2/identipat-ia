$ErrorActionPreference = "Stop"

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))

Write-Host "Actualizando repositorio..."
Push-Location $repoRoot
try {
    & git fetch
    if ($LASTEXITCODE -ne 0) {
        throw "git fetch falló (código $LASTEXITCODE)."
    }

    & git pull
    if ($LASTEXITCODE -ne 0) {
        throw "git pull falló (código $LASTEXITCODE)."
    }
} finally {
    Pop-Location
}

$buildDirectories = @(
    [pscustomobject]@{
        Name = "Backend"
        Path = Join-Path $repoRoot "backend\target"
    },
    [pscustomobject]@{
        Name = "Frontend"
        Path = Join-Path $repoRoot "frontend\dist"
    },
    [pscustomobject]@{
        Name = "Cache de Angular"
        Path = Join-Path $repoRoot "frontend\.angular\cache"
    }
)

foreach ($directory in $buildDirectories) {
    if (Test-Path -LiteralPath $directory.Path -PathType Container) {
        Remove-Item -LiteralPath $directory.Path -Recurse -Force
        Write-Host "$($directory.Name): compilaciones eliminadas."
    } else {
        Write-Host "$($directory.Name): no hay compilaciones para limpiar."
    }
}

Write-Host "Limpieza completada."
