param([switch]$SkipBuild)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'dev-v18-launcher.ps1')
Invoke-DevLauncher -RepoRoot ([IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))) -HotReload -SkipBuild:$SkipBuild
