param(
    [Parameter(Mandatory)]
    [ValidateSet('pilot_p01','pilot_p02','pilot_p03','pilot_p04')]
    [string]$Scenario
)

$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force
Set-Location (Join-Path $repo 'backend')

if ($Scenario -cnotin (Get-EPilotScenarios)) { throw 'Pilot method is outside the approved inventory' }
$selector = "FlywayLockPilotIT#$(Get-EPilotTestMethod $Scenario)"
$output = @(& .\mvnw.cmd -o '-Djunit.jupiter.execution.parallel.enabled=false' "-Dtest=$selector" test 2>&1)
$exitCode = $LASTEXITCODE
foreach ($line in $output) { [Console]::Out.WriteLine([string]$line) }
if ($exitCode -eq 0) { [Console]::Out.WriteLine("PILOT_SCENARIO_EXIT_ZERO=$Scenario") }
else { [Console]::Error.WriteLine("PILOT_SCENARIO_FAILED=$Scenario EXIT=$exitCode") }
exit $exitCode
