param([ValidateSet('E_INTEGRAL','E_INCREMENTAL','E_GROUPED','E_HISTORICAL')][string]$Purpose = 'E_INTEGRAL')

$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Set-Location (Join-Path $repo 'backend')
$scopeOptions = @()
$selector = if ($Purpose -ceq 'E_INCREMENTAL') {
    Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force
    'AnalysisIdempotencyServiceIntegrationTest#' + ((Get-EIdempotencyMethods) -join '+')
} elseif ($Purpose -ceq 'E_GROUPED') {
    Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force
    $groupedPlan = Get-EGroupedPlan
    $scopeOptions = @("-Didentipat.e.session.scenario=$($groupedPlan.sessionScenario)")
    $groupedPlan.selector
} elseif ($Purpose -ceq 'E_HISTORICAL') {
    Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force
    $scopeOptions = @('-Didentipat.e.historical=true')
    (Get-EHistoricalPlan).selector
} else {
    'EProvisioningContractIT,EPreV18GuardIT,EMainGateIT,EMainGateNegativeIT,IdentipatIaApplicationTests,StandardSessionIntegrationTest,UserListingIntegrationTest,PersistentConsentIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest'
}
if (-not $env:IDENTIPAT_E_EXPIRES_UTC) { throw 'Approved E scope expiry is required' }
.\mvnw.cmd -o "-Dtest=$selector" '-Djunit.jupiter.execution.parallel.enabled=false' '-Didentipat.e.integral.failFast=true' "-Didentipat.e.scope.expiresUtc=$env:IDENTIPAT_E_EXPIRES_UTC" '-DforkCount=1' '-DreuseForks=true' '-Dsurefire.skipAfterFailureCount=0' @scopeOptions test
exit $LASTEXITCODE
