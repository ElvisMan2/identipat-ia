$ErrorActionPreference = "Stop"

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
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
