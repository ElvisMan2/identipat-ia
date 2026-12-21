param([Parameter(Mandatory)][string]$OutputPath)

$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $OutputPath) { throw 'Fixture destination already exists' }
if ($OutputPath -notmatch '^(?:[A-Za-z]:[\\/]|[\\/]{2}[^\\/]+[\\/][^\\/]+[\\/]|/(?![\\/]))') { throw 'Fixture path must be absolute' }
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\', '/')
$path = [IO.Path]::GetFullPath($OutputPath)
if ($path.StartsWith($root + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase) -or $path.Equals($root, [StringComparison]::OrdinalIgnoreCase)) { throw 'Fixture must remain outside repository' }
function Get-FixtureSha256([byte[]]$Bytes) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try { return [BitConverter]::ToString($sha.ComputeHash($Bytes)).Replace('-', '').ToLowerInvariant() }
    finally { $sha.Dispose() }
}

$types = @('INVENTION_PATENT','UTILITY_MODEL','INDUSTRIAL_DESIGN','COPYRIGHT','DISTINCTIVE_SIGN','PLANT_BREEDER_CERTIFICATE','TRADE_SECRET')
$guides = @()
for ($i = 0; $i -lt $types.Count; $i++) {
    $type = $types[$i]
    $description = 'Guía ficticia para validación local.'
    $html = '<p>Contenido sintético de prueba. No constituye asesoría.</p>'
    $hash = Get-FixtureSha256 ([Text.Encoding]::UTF8.GetBytes("$type`n$description`n$html"))
    $guides += [ordered]@{ id=([guid]::Parse("11111111-1111-4111-8111-$('{0:d12}' -f ($i+1))")).ToString(); type=$type; version=1; status='ACTIVE'; description=$description; html=$html; sha256=$hash; lastVerifiedAt='2026-12-18T00:01:00Z'; activatedAt='2026-12-18T00:00:00Z' }
}
$disclaimerTitle = 'Aviso ficticio de prueba'
$disclaimerContent = 'Resultado orientativo de validación sintética.'
$legalTitle = 'Términos ficticios de prueba'
$legalHtml = '<p>Documento sintético para validación local.</p>'
$fixture = [ordered]@{
    sourceReference='F2-BD-01E synthetic fixture'; sourceVersion='1.0'
    guides=$guides
    disclaimer=[ordered]@{ id='22222222-2222-4222-8222-222222222222'; version=3; title=$disclaimerTitle; content=$disclaimerContent; sha256=(Get-FixtureSha256 ([Text.Encoding]::UTF8.GetBytes($disclaimerContent))); activatedAt='2026-12-18T00:00:00Z' }
    legal=[ordered]@{ id='33333333-3333-4333-8333-333333333333'; title=$legalTitle; html=$legalHtml; sha256=(Get-FixtureSha256 ([Text.Encoding]::UTF8.GetBytes("$legalTitle`n$legalHtml"))); effectiveAt='2026-12-18T00:00:00Z'; capturedAt='2026-12-18T00:00:00Z' }
    admin=[ordered]@{ firstName='Admin'; paternalLastName='Prueba'; maternalLastName='Sintetica'; documentType='DNI'; document='99999999'; birthDate='1990-01-01'; gender='F'; email='admin.synthetic@example.invalid'; phone='900000000'; profession='Prueba' }
}
$bytes = [Text.Encoding]::UTF8.GetBytes(($fixture | ConvertTo-Json -Depth 20 -Compress))
$stream = [IO.File]::Open($path,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
try { $stream.Write($bytes,0,$bytes.Length); $stream.Flush($true) } finally { $stream.Dispose() }
Write-Output (Get-FixtureSha256 $bytes)
