param(
    [Parameter(Mandatory = $true)][ValidatePattern('^[a-z0-9_]{1,32}$')][string]$Scenario,
    [Parameter(Mandatory = $true)][ValidateSet('target','manifest','open')][string]$Phase,
    [Parameter(Mandatory = $true)][string]$ApprovedDocument,
    [Parameter(Mandatory = $true)][string]$ApprovedDigest,
    [Parameter(Mandatory = $true)][string]$ApprovalRoot,
    [Parameter(Mandatory = $true)][string]$DigestRoot,
    [string]$ApprovedAdminSecret
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\', '/')

function Resolve-ExternalFile([string]$value) {
    $item = Get-Item -LiteralPath $value -ErrorAction Stop
    if (-not $item.PSIsContainer -and -not ($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
        $path = [System.IO.Path]::GetFullPath($item.FullName)
        if ($path.StartsWith($repoRoot + [System.IO.Path]::DirectorySeparatorChar,
                [System.StringComparison]::OrdinalIgnoreCase) -or
            $path.Equals($repoRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
            throw 'Approval input must be outside the repository.'
        }
        return $path
    }
    throw 'Approval input must be a regular external file.'
}

function Resolve-ExternalDirectory([string]$value) {
    $item = Get-Item -LiteralPath $value -ErrorAction Stop
    if (-not $item.PSIsContainer -or ($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
        throw 'Approval destination must be a regular directory.'
    }
    $path = [System.IO.Path]::GetFullPath($item.FullName).TrimEnd('\', '/')
    if ($path.StartsWith($repoRoot + [System.IO.Path]::DirectorySeparatorChar,
            [System.StringComparison]::OrdinalIgnoreCase) -or
        $path.Equals($repoRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw 'Approval destination must be outside the repository.'
    }
    return $path
}

$document = Resolve-ExternalFile $ApprovedDocument
$digest = Resolve-ExternalFile $ApprovedDigest
$approvalBase = Resolve-ExternalDirectory $ApprovalRoot
$digestBase = Resolve-ExternalDirectory $DigestRoot
if ($approvalBase.Equals($digestBase, [System.StringComparison]::OrdinalIgnoreCase) -or
    $approvalBase.StartsWith($digestBase + [System.IO.Path]::DirectorySeparatorChar,
        [System.StringComparison]::OrdinalIgnoreCase) -or
    $digestBase.StartsWith($approvalBase + [System.IO.Path]::DirectorySeparatorChar,
        [System.StringComparison]::OrdinalIgnoreCase)) {
    throw 'Approval and digest custody must use separate directories.'
}
$expected = ([System.IO.File]::ReadAllText($digest, [System.Text.Encoding]::ASCII)).Trim().ToLowerInvariant()
if ($expected -notmatch '^[0-9a-f]{64}$') { throw 'Externally supplied SHA-256 is invalid.' }
$actual = (Get-FileHash -LiteralPath $document -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actual -ne $expected) { throw 'Approved document and digest differ.' }

$observation = @{
    target = '01-target-observation.json'
    manifest = '02-provisioned-observation.json'
    open = '03-open-observation.json'
}[$Phase]
$approvalScenario = Join-Path $approvalBase $Scenario
$digestScenario = Join-Path $digestBase $Scenario
if (-not (Test-Path -LiteralPath (Join-Path $approvalScenario $observation) -PathType Leaf)) {
    throw "Required scenario observation is missing for phase $Phase."
}
if ((Get-Item -LiteralPath $approvalScenario).Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
    throw 'Scenario approval directory must not be a link.'
}
if (-not (Test-Path -LiteralPath $digestScenario -PathType Container)) {
    New-Item -ItemType Directory -Path $digestScenario | Out-Null
}
if ((Get-Item -LiteralPath $digestScenario).Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
    throw 'Scenario digest directory must not be a link.'
}
$secret = $null
if ($Phase -eq 'manifest') {
    if ([string]::IsNullOrWhiteSpace($ApprovedAdminSecret)) {
        throw 'An externally supplied ADMIN secret file is required for manifest phase.'
    }
    $secret = Resolve-ExternalFile $ApprovedAdminSecret
}

function Install-Atomic([string]$source, [string]$destination) {
    if (Test-Path -LiteralPath $destination) { throw "Approval file already exists: $destination" }
    $temporary = "$destination.$([guid]::NewGuid().ToString('N')).tmp"
    try {
        Copy-Item -LiteralPath $source -Destination $temporary -ErrorAction Stop
        Move-Item -LiteralPath $temporary -Destination $destination -ErrorAction Stop
    } finally {
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
    }
}

Install-Atomic $document (Join-Path $approvalScenario "$Phase.json")
if ($null -ne $secret) { Install-Atomic $secret (Join-Path $approvalScenario 'admin-password.txt') }
Install-Atomic $digest (Join-Path $digestScenario "$Phase.sha256")
Write-Output "Installed externally approved $Phase inputs for $Scenario."
