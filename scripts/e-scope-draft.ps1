param(
    [Parameter(Mandatory)][string]$FixturePath,
    [Parameter(Mandatory)][ValidatePattern('^sha256:[0-9a-f]{64}$')][string]$ImageId,
    [Parameter(Mandatory)][string]$Authority,
    [Parameter(Mandatory)][ValidatePattern('^S-1-5-21-[0-9-]+$')][string]$OperatorSid,
    [ValidateSet('E_INTEGRAL','E_INCREMENTAL','E_GROUPED','FLYWAY_LOCK_PILOT','E_HISTORICAL')][string]$Purpose = 'E_INTEGRAL',
    [ValidateRange(1,24)][int]$ValidHours = 8,
    [ValidateRange(1024,65535)][int]$Port = 55432
)

$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\', '/')
$fixture = Get-Item -LiteralPath $FixturePath -ErrorAction Stop
if ($fixture.PSIsContainer -or ($fixture.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Fixture must be a regular file' }
$fixtureFull = [IO.Path]::GetFullPath($fixture.FullName)
if ($fixtureFull.StartsWith($repo + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Fixture must be external' }
if ($Authority.Length -lt 8 -or $Authority.Length -gt 120) { throw 'Nominated authority required' }
$runId = 'e01e_' + ([guid]::NewGuid().ToString('N').Substring(0,16))
$approvalId = 'E01E-' + ([guid]::NewGuid().ToString('N').Substring(0,20))
$runRoot = Join-Path ([IO.Path]::GetTempPath()) ('identipat-' + $runId)
if (Test-Path -LiteralPath $runRoot) { throw 'Run root already exists' }
[IO.Directory]::CreateDirectory($runRoot) | Out-Null

$acl = Get-Acl -LiteralPath $runRoot
$acl.SetAccessRuleProtection($true,$false)
$inherit = [Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit'
$propagate = [Security.AccessControl.PropagationFlags]::None
foreach ($sid in @([Security.Principal.WindowsIdentity]::GetCurrent().User.Value,'S-1-5-18','S-1-5-32-544') | Select-Object -Unique) {
    $identity = [Security.Principal.SecurityIdentifier]::new($sid)
    $rule = [Security.AccessControl.FileSystemAccessRule]::new($identity,[Security.AccessControl.FileSystemRights]::FullControl,$inherit,$propagate,[Security.AccessControl.AccessControlType]::Allow)
    $acl.AddAccessRule($rule)
}
Set-Acl -LiteralPath $runRoot -AclObject $acl
& icacls.exe $runRoot /grant ("*${OperatorSid}:(OI)(CI)F") *> $null
if ($LASTEXITCODE -ne 0) { throw 'Operator custody ACL failed' }
foreach ($name in @('approvals','digests','secrets','receipts','evidence')) { [IO.Directory]::CreateDirectory((Join-Path $runRoot $name)) | Out-Null }
$groupedPlan = if ($Purpose -ceq 'E_GROUPED') { Get-EGroupedPlan }
$historicalPlan = if ($Purpose -ceq 'E_HISTORICAL') { Get-EHistoricalPlan }
$known = if ($Purpose -ceq 'FLYWAY_LOCK_PILOT') {
    $result = @{}; foreach ($name in Get-EPilotScenarios) { $result[$name]='PILOT' }; $result
} elseif ($Purpose -ceq 'E_INCREMENTAL') { Get-EIdempotencyScenarios }
elseif ($Purpose -ceq 'E_GROUPED') { $groupedPlan.inventory }
elseif ($Purpose -ceq 'E_HISTORICAL') {
    $result = @{}; foreach ($name in $historicalPlan.targets.Keys) { $result[$name]='HISTORICAL' }; $result
}
else { Get-EKnownScenarios }
foreach ($name in $known.Keys) {
    [IO.Directory]::CreateDirectory((Join-Path (Join-Path $runRoot 'approvals') $name)) | Out-Null
    [IO.Directory]::CreateDirectory((Join-Path (Join-Path $runRoot 'digests') $name)) | Out-Null
}
$now = [datetimeoffset]::UtcNow
$scope = [ordered]@{
    purpose=$Purpose
    pilotModes=$(if($Purpose -ceq 'FLYWAY_LOCK_PILOT') { [ordered]@{pilot_p01='transactional';pilot_p02='session';pilot_p03='session';pilot_p04='session'} } else { [ordered]@{} })
    pilotRunnerSha256=(Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-maven-lock-pilot.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
    pilotTestSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/provisioning/e/FlywayLockPilotIT.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    pilotHarnessSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EIsolatedDatabase.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    postgresReadinessSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EPostgresReadiness.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    auditFixturesSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EV18Fixtures.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    idempotencyServiceITSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/analysis/service/AnalysisIdempotencyServiceIntegrationTest.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    imageAnalysisITSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/analysis/ImageAnalysisIntegrationTest.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    admissionTestClockSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/analysis/AdmissionTestClockConfiguration.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    admissionServiceITSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/analysis/AnalysisAdmissionServiceIntegrationTest.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    auditConfigurationSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/java/com/mnk/identipatia/config/UserAuditConfiguration.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    auditValuesFactorySha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/java/com/mnk/identipatia/audit/AuditValuesFactory.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    analysisCreationSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/java/com/mnk/identipatia/analysis/service/AnalysisCreationPersistenceService.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    integralStopListenerSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EIntegralStopListener.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    integralStopRegistrationSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/resources/META-INF/services/org.junit.platform.launcher.TestExecutionListener') -Algorithm SHA256).Hash.ToLowerInvariant()
    backendPomSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/pom.xml') -Algorithm SHA256).Hash.ToLowerInvariant()
    privilegePlanSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/java/com/mnk/identipatia/provisioning/PrivilegePlan.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    runtimeRightsSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/java/com/mnk/identipatia/provisioning/RuntimeDatabaseChecks.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    aclContractTestSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EProvisioningContractIT.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    provisioningRunnerSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/java/com/mnk/identipatia/provisioning/ProvisioningRunner.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    pilotTargetSha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/java/com/mnk/identipatia/provisioning/ProvisioningTarget.java') -Algorithm SHA256).Hash.ToLowerInvariant()
    runId=$runId; approvalId=$approvalId; authority=$Authority
    notBeforeUtc=$now.ToString('O'); expiresUtc=$now.AddHours($ValidHours).ToString('O')
    commit=((& git -C $repo rev-parse HEAD).Trim())
    v18Sha256=(Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/main/resources/db/migration/V18__adapt_indecopi_physical_schema.sql') -Algorithm SHA256).Hash.ToLowerInvariant()
    fixtureSha256=(Get-FileHash -LiteralPath $fixtureFull -Algorithm SHA256).Hash.ToLowerInvariant()
    brokerCoreSha256=(Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Algorithm SHA256).Hash.ToLowerInvariant()
    brokerCliSha256=(Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-broker.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
    supervisorSha256=(Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-run-supervisor.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
    mavenRunnerSha256=(Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-maven-combined.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
    dockerCliPath=(Get-Command docker -ErrorAction Stop).Source
    dockerCliSha256=(Get-FileHash -LiteralPath (Get-Command docker -ErrorAction Stop).Source -Algorithm SHA256).Hash.ToLowerInvariant()
    imageId=$ImageId; dockerContext='desktop-linux'; host='localhost'; port=$Port
    serverAddressPolicy='observed-container-bridge-ipv4'
    certificatePolicy='ephemeral-self-signed-CN-localhost-SAN-localhost-127.0.0.1'
    roles=[ordered]@{control='d5_control';migrator='d5_migrator';runtime='d5_runtime'}
    scenarios=@($known.Keys | Sort-Object | ForEach-Object { [ordered]@{name=$_;kind=$known[$_]} })
    maxV18=@($known.Values | Where-Object { $_ -cin @('V18','PILOT') }).Count
    maxV17=@($known.Values | Where-Object { $_ -ceq 'V17' }).Count
    approvalRoot=(Join-Path $runRoot 'approvals'); digestRoot=(Join-Path $runRoot 'digests')
    secretRoot=(Join-Path $runRoot 'secrets'); receiptRoot=(Join-Path $runRoot 'receipts')
}
if ($Purpose -ceq 'E_GROUPED') {
    $scope.grouped = [ordered]@{selector=$groupedPlan.selector; sourcesSha256=(Get-EGroupedSourcesSha256 $repo); sessionScenario=$groupedPlan.sessionScenario}
}
if ($Purpose -ceq 'E_HISTORICAL') {
    $scope.historical = [ordered]@{selector=$historicalPlan.selector; sourcesSha256=(Get-EGroupedSourcesSha256 $repo); targets=$historicalPlan.targets}
}
$scopePath = Join-Path $runRoot 'scope.draft.json'
$bytes = [Text.Encoding]::UTF8.GetBytes(($scope | ConvertTo-Json -Depth 20 -Compress))
$stream = [IO.File]::Open($scopePath,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
try { $stream.Write($bytes); $stream.Flush($true) } finally { $stream.Dispose() }
$parsedScope = [Text.Encoding]::UTF8.GetString($bytes) | ConvertFrom-Json -AsHashtable -DateKind String -Depth 30
Assert-EScope $parsedScope (Get-ESha256 $bytes) $approvalId ([datetimeoffset]::UtcNow)
Assert-ECustody ($scope) $repo
Write-Output "DRAFT_SCOPE=$scopePath"
Write-Output "DRAFT_SHA256=$(Get-ESha256 $bytes)"
Write-Output "RUN_ID=$runId"
Write-Output "APPROVAL_ID=$approvalId"
Write-Output "EXPIRES_UTC=$($scope.expiresUtc)"
Write-Output "SCENARIOS=$($known.Count)"
Write-Output 'Draft only. No authorization has been issued.'
