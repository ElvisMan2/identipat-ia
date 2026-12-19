param(
    [Parameter(Mandatory = $true)][string]$ExternalQueueCsv,
    [Parameter(Mandatory = $true)][string]$ApprovalRoot,
    [Parameter(Mandatory = $true)][string]$DigestRoot,
    [ValidateRange(0, 1440)][int]$WatchMinutes = 0
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\', '/')
$queue = Get-Item -LiteralPath $ExternalQueueCsv -ErrorAction Stop
if ($queue.PSIsContainer -or ($queue.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
    throw 'Queue must be a regular external CSV file.'
}
$queuePath = [System.IO.Path]::GetFullPath($queue.FullName)
if ($queuePath.StartsWith($repoRoot + [System.IO.Path]::DirectorySeparatorChar,
        [System.StringComparison]::OrdinalIgnoreCase) -or
    $queuePath.Equals($repoRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw 'Queue must be outside the repository.'
}
$rows = @(Import-Csv -LiteralPath $queuePath)
if ($rows.Count -eq 0) { throw 'External queue is empty.' }
$keys = @{}
foreach ($row in $rows) {
    if ($row.Scenario -cnotmatch '^[a-z0-9_]{1,32}$' -or
        $row.Phase -cnotin @('target', 'manifest', 'open') -or
        [string]::IsNullOrWhiteSpace($row.ApprovedDocument) -or
        [string]::IsNullOrWhiteSpace($row.ApprovedDigest) -or
        ($row.Phase -eq 'manifest' -and
            [string]::IsNullOrWhiteSpace($row.ApprovedAdminSecret))) {
        throw 'External queue contains an invalid row.'
    }
    $key = "$($row.Scenario)/$($row.Phase)"
    if ($keys.ContainsKey($key)) { throw "Duplicate approval queue entry: $key" }
    $keys[$key] = $true
}
$observationNames = @{
    target = '01-target-observation.json'
    manifest = '02-provisioned-observation.json'
    open = '03-open-observation.json'
}
$deadline = (Get-Date).AddMinutes($WatchMinutes)
do {
    $pending = 0
    foreach ($row in $rows) {
        $scenarioDir = Join-Path $ApprovalRoot $row.Scenario
        $digestDir = Join-Path $DigestRoot $row.Scenario
        $documentDest = Join-Path $scenarioDir "$($row.Phase).json"
        $digestDest = Join-Path $digestDir "$($row.Phase).sha256"
        $secretDest = Join-Path $scenarioDir 'admin-password.txt'
        $complete = (Test-Path -LiteralPath $documentDest -PathType Leaf) -and
            (Test-Path -LiteralPath $digestDest -PathType Leaf) -and
            ($row.Phase -ne 'manifest' -or (Test-Path -LiteralPath $secretDest -PathType Leaf))
        if ($complete) { continue }
        $observation = Join-Path $scenarioDir $observationNames[$row.Phase]
        $ready = (Test-Path -LiteralPath $observation -PathType Leaf) -and
            (Test-Path -LiteralPath $row.ApprovedDocument -PathType Leaf) -and
            (Test-Path -LiteralPath $row.ApprovedDigest -PathType Leaf) -and
            ($row.Phase -ne 'manifest' -or
                (Test-Path -LiteralPath $row.ApprovedAdminSecret -PathType Leaf))
        if (-not $ready) { $pending++; continue }
        & (Join-Path $PSScriptRoot 'e-approval-install.ps1') `
            -Scenario $row.Scenario -Phase $row.Phase `
            -ApprovedDocument $row.ApprovedDocument -ApprovedDigest $row.ApprovedDigest `
            -ApprovalRoot $ApprovalRoot -DigestRoot $DigestRoot `
            -ApprovedAdminSecret $row.ApprovedAdminSecret
    }
    if ($pending -eq 0 -or (Get-Date) -ge $deadline) { break }
    Start-Sleep -Seconds 2
} while ($true)
Write-Output "External approval queue: $pending pending of $($rows.Count)."
if ($pending -gt 0) { exit 2 }
