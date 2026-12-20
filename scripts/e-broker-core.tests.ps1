$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force

$now = [datetimeoffset]::Parse('2026-12-19T05:00:00Z')
$scope = @{
    postgresReadinessSha256=('8' * 64); auditFixturesSha256=('8' * 64); idempotencyServiceITSha256=('8' * 64); imageAnalysisITSha256=('8' * 64)
    admissionTestClockSha256=('8' * 64); admissionServiceITSha256=('8' * 64)
    auditConfigurationSha256=('8' * 64); auditValuesFactorySha256=('8' * 64); analysisCreationSha256=('8' * 64); integralStopListenerSha256=('8' * 64); integralStopRegistrationSha256=('8' * 64); backendPomSha256=('8' * 64)
    privilegePlanSha256=('8' * 64); runtimeRightsSha256=('8' * 64); aclContractTestSha256=('8' * 64)
    provisioningRunnerSha256=('8' * 64); purpose='E_INTEGRAL'; pilotModes=@{}; pilotRunnerSha256=('4' * 64); pilotTestSha256=('5' * 64); pilotHarnessSha256=('6' * 64); pilotTargetSha256=('7' * 64)
    runId='e01e_test_01'; approvalId='AUTH-TEST-01'; authority='Responsable de prueba'; notBeforeUtc='2026-12-19T04:00:00Z'; expiresUtc='2026-12-19T12:00:00Z'
    commit=('a' * 40); v18Sha256=('b' * 64); fixtureSha256=('c' * 64); brokerCoreSha256=('d' * 64); brokerCliSha256=('e' * 64); supervisorSha256=('1' * 64); mavenRunnerSha256=('2' * 64)
    dockerCliPath='C:\Program Files\Docker\Docker\resources\bin\docker.exe'; dockerCliSha256=('3' * 64)
    imageId=('sha256:' + ('f' * 64)); dockerContext='desktop-linux'; host='localhost'; port=55432
    serverAddressPolicy='observed-container-bridge-ipv4'; certificatePolicy='ephemeral-self-signed-CN-localhost-SAN-localhost-127.0.0.1'
    roles=@{ control='d5_control'; migrator='d5_migrator'; runtime='d5_runtime' }
    scenarios=@(@{name='application';kind='V18'},@{name='e02_wrong_identity';kind='V17'})
    maxV18=1; maxV17=1; approvalRoot='C:\e-a'; digestRoot='C:\e-d'; secretRoot='C:\e-s'; receiptRoot='C:\e-r'
}
$targetObs = @{ scenario='application'; host='localhost'; port=55432; serverAddress='172.17.0.2/32'; controlRole='d5_control'; migratorRole='d5_migrator'; runtimeRole='d5_runtime' }
$proof = @{ containerId=('1' * 64); imageId=$scope.imageId; context='desktop-linux'; host='localhost'; hostPort=55432; bindAddress='127.0.0.1'; serverAddress='172.17.0.2/32'; certificateHost=$true; certificateIp=$true; tlsEnabled=$true; databaseExists=$false; database=''; oid=0; controlRole='d5_control'; migratorRole=''; runtimeRole=''; historyCount=0; tableCount=0; emptyTables=$true; operationalEmpty=$true; bootstrapCount=0; runtimeConnect=$false }
$fixtureTemp = Join-Path ([IO.Path]::GetTempPath()) ('e-fixture-pure-' + [guid]::NewGuid().ToString('N') + '.json')
$null = & (Join-Path $PSScriptRoot 'e-fixture-build.ps1') -OutputPath $fixtureTemp
$fixture = Get-Content -LiteralPath $fixtureTemp -Raw | ConvertFrom-Json -AsHashtable -DateKind String -Depth 30
$passed = 0

function Expect-Pass([scriptblock]$Action) { & $Action; $script:passed++ }
function Expect-Reject([scriptblock]$Action) {
    $rejected = $false
    try { & $Action } catch { $rejected = $true }
    if (-not $rejected) { throw 'Expected fail-closed decision was admitted' }
    $script:passed++
}
function Copy-Data($Value) { return ($Value | ConvertTo-Json -Depth 30 | ConvertFrom-Json -AsHashtable -DateKind String -Depth 30) }

function Expect-FieldMismatch($Row, $Expected, [string]$ExpectedType, [string]$ObservedType, [string]$Category) {
    try {
        Assert-DbFields 'TC_GUIA_PROTECCION' $Row $Expected @{ CL_CONTENIDO_PASOS_HTML='html' }
    } catch {
        $detail = $_.Exception.Data['FixtureMismatch']
        $message = "Approved fixture mismatch: table=TC_GUIA_PROTECCION field=CL_CONTENIDO_PASOS_HTML expectedType=$ExpectedType observedType=$ObservedType category=$Category"
        if ($_.Exception.Message -cne $message -or $null -eq $detail -or $detail.Count -ne 5 -or
            $detail.table -cne 'TC_GUIA_PROTECCION' -or $detail.field -cne 'CL_CONTENIDO_PASOS_HTML' -or
            $detail.expectedType -cne $ExpectedType -or $detail.observedType -cne $ObservedType -or
            $detail.category -cne $Category) { throw 'Incorrect or unredacted mismatch diagnostic' }
        $script:passed++
        return
    }
    throw 'Unexpected fixture match'
}

$guide = $fixture.guides[0]
$json = '[{"CL_CONTENIDO_PASOS_HTML":' + (ConvertTo-Json -InputObject $guide.html -Compress) + '}]'
$utf8 = [Text.Encoding]::UTF8
[Text.Encoding]::RegisterProvider([Text.CodePagesEncodingProvider]::Instance)
$ibm850 = [Text.Encoding]::GetEncoding(850)
$hex = [Convert]::ToHexString($utf8.GetBytes($json)).ToLowerInvariant()
$oldRows = @($ibm850.GetString($utf8.GetBytes($json)) | ConvertFrom-Json -AsHashtable -DateKind String)
Expect-FieldMismatch $oldRows[0] $guide 'string' 'string' 'value-mismatch'
Expect-Pass {
    $rows = @(Convert-EDbRows ($ibm850.GetString($utf8.GetBytes($hex))))
    Assert-DbFields 'TC_GUIA_PROTECCION' $rows[0] $guide @{ CL_CONTENIDO_PASOS_HTML='html' }
}
Expect-Reject { Convert-EDbRows 'ff' }
Expect-Reject { Convert-EDbRows '5b5d0d0' }
Expect-Reject { Convert-EDbRows '7b7d' }
Expect-Reject { Convert-EDbRows '5b6e756c6c5d' }
Expect-Pass { if (@(Convert-EDbRows '5b5d').Count -ne 0) { throw 'Empty array shape changed' } }
Expect-Pass {
    $typedHex = [Convert]::ToHexString($utf8.GetBytes('[{"NU_VERSION":1,"VALUE":true,"DATE":"2026-12-18T00:00:00Z"}]')).ToLowerInvariant()
    $rows = @(Convert-EDbRows $typedHex)
    Assert-DbFields 'TC_GUIA_PROTECCION' $rows[0] @{ version=1; flag=$true; date='2026-12-18T00:00:00Z' } @{ NU_VERSION='version'; VALUE='flag'; DATE='date' }
}
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML='real difference' } $guide 'string' 'string' 'value-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML=$guide.html.ToUpperInvariant() } $guide 'string' 'string' 'value-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML=$guide.html.Normalize([Text.NormalizationForm]::FormD) } $guide 'string' 'string' 'value-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML="a`r`nb" } @{ html="a`nb" } 'string' 'string' 'value-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML="a`0b" } @{ html='ab' } 'string' 'string' 'value-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML=$null } @{ html='' } 'string' 'null' 'unexpected-null'
Expect-FieldMismatch @{} @{ html='' } 'string' 'missing' 'missing-field'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML='1' } @{ html=1 } 'integer' 'string' 'type-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML='True' } @{ html=$true } 'boolean' 'string' 'type-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML=$false } @{ html=$true } 'boolean' 'boolean' 'value-mismatch'
Expect-FieldMismatch @{ CL_CONTENIDO_PASOS_HTML=[datetimeoffset]'2026-12-18T00:00:00Z' } @{ html='2026-12-18T00:00:00Z' } 'string' 'datetime' 'type-mismatch'

Expect-Pass { Assert-EScope $scope ('9' * 64) 'AUTH-TEST-01' $now }
$invalidSourceScope = Copy-Data $scope
$invalidSourceScope.provisioningRunnerSha256 = ''
Expect-Reject { Assert-EScope $invalidSourceScope ('9' * 64) 'AUTH-TEST-01' $now }
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$actualSourceScope = Copy-Data $scope
$sourcePaths = @{
    postgresReadinessSha256 = 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EPostgresReadiness.java'
    auditFixturesSha256 = 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EV18Fixtures.java'
    idempotencyServiceITSha256 = 'backend/src/test/java/com/mnk/identipatia/analysis/service/AnalysisIdempotencyServiceIntegrationTest.java'
    imageAnalysisITSha256 = 'backend/src/test/java/com/mnk/identipatia/analysis/ImageAnalysisIntegrationTest.java'
    admissionTestClockSha256 = 'backend/src/test/java/com/mnk/identipatia/analysis/AdmissionTestClockConfiguration.java'
    admissionServiceITSha256 = 'backend/src/test/java/com/mnk/identipatia/analysis/AnalysisAdmissionServiceIntegrationTest.java'
    auditConfigurationSha256 = 'backend/src/main/java/com/mnk/identipatia/config/UserAuditConfiguration.java'
    auditValuesFactorySha256 = 'backend/src/main/java/com/mnk/identipatia/audit/AuditValuesFactory.java'
    analysisCreationSha256 = 'backend/src/main/java/com/mnk/identipatia/analysis/service/AnalysisCreationPersistenceService.java'
    integralStopListenerSha256 = 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EIntegralStopListener.java'
    integralStopRegistrationSha256 = 'backend/src/test/resources/META-INF/services/org.junit.platform.launcher.TestExecutionListener'
    backendPomSha256 = 'backend/pom.xml'
    privilegePlanSha256 = 'backend/src/main/java/com/mnk/identipatia/provisioning/PrivilegePlan.java'
    runtimeRightsSha256 = 'backend/src/main/java/com/mnk/identipatia/provisioning/RuntimeDatabaseChecks.java'
    aclContractTestSha256 = 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EProvisioningContractIT.java'
    provisioningRunnerSha256 = 'backend/src/main/java/com/mnk/identipatia/provisioning/ProvisioningRunner.java'
    pilotHarnessSha256 = 'backend/src/test/java/com/mnk/identipatia/provisioning/e/EIsolatedDatabase.java'
    pilotTargetSha256 = 'backend/src/main/java/com/mnk/identipatia/provisioning/ProvisioningTarget.java'
    v18Sha256 = 'backend/src/main/resources/db/migration/V18__adapt_indecopi_physical_schema.sql'
}
foreach ($field in $sourcePaths.Keys) {
    $actualSourceScope[$field] = (Get-FileHash -LiteralPath (Join-Path $repoRoot $sourcePaths[$field])).Hash.ToLowerInvariant()
}
Expect-Pass { Assert-EProvisioningSources $actualSourceScope $repoRoot }
$actualSourceScope.provisioningRunnerSha256 = '0' * 64
Expect-Reject { Assert-EProvisioningSources $actualSourceScope $repoRoot }
$actualSourceScope.provisioningRunnerSha256 = (Get-FileHash -LiteralPath (Join-Path $repoRoot $sourcePaths.provisioningRunnerSha256)).Hash.ToLowerInvariant()
$actualSourceScope.privilegePlanSha256 = '0' * 64
Expect-Reject { Assert-EProvisioningSources $actualSourceScope $repoRoot }
$actualSourceScope.privilegePlanSha256 = (Get-FileHash -LiteralPath (Join-Path $repoRoot $sourcePaths.privilegePlanSha256)).Hash.ToLowerInvariant()
$actualSourceScope.integralStopRegistrationSha256 = '0' * 64
Expect-Reject { Assert-EProvisioningSources $actualSourceScope $repoRoot }
$actualSourceScope.integralStopRegistrationSha256 = (Get-FileHash -LiteralPath (Join-Path $repoRoot $sourcePaths.integralStopRegistrationSha256)).Hash.ToLowerInvariant()
$actualSourceScope.admissionTestClockSha256 = '0' * 64
Expect-Reject { Assert-EProvisioningSources $actualSourceScope $repoRoot }
$actualSourceScope.admissionTestClockSha256 = (Get-FileHash -LiteralPath (Join-Path $repoRoot $sourcePaths.admissionTestClockSha256)).Hash.ToLowerInvariant()
$actualSourceScope.auditFixturesSha256 = '0' * 64
Expect-Reject { Assert-EProvisioningSources $actualSourceScope $repoRoot }
$actualSourceScope.auditFixturesSha256 = (Get-FileHash -LiteralPath (Join-Path $repoRoot $sourcePaths.auditFixturesSha256)).Hash.ToLowerInvariant()
$actualSourceScope.postgresReadinessSha256 = '0' * 64
Expect-Reject { Assert-EProvisioningSources $actualSourceScope $repoRoot }
$pilot = Copy-Data $scope
$pilot.purpose='FLYWAY_LOCK_PILOT'
$pilot.pilotModes=@{pilot_p01='transactional';pilot_p02='session';pilot_p03='session';pilot_p04='session'}
$pilot.scenarios=@(Get-EPilotScenarios | ForEach-Object { @{name=$_;kind='PILOT'} })
$pilot.maxV18=4; $pilot.maxV17=0
Expect-Pass { Assert-EScope $pilot ('9' * 64) 'AUTH-TEST-01' $now }
$incremental = Copy-Data $scope
$incremental.purpose='E_INCREMENTAL'
$incremental.scenarios=@((Get-EIdempotencyScenarios).Keys | ForEach-Object { @{name=$_;kind='V18'} })
$incremental.maxV18=3; $incremental.maxV17=0
Expect-Pass { Assert-EScope $incremental ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $incremental; $x.scenarios[0].name='application'
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $incremental; $x.scenarios=$scope.scenarios
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $incremental; $x.scenarios=$pilot.scenarios
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $incremental; $x.maxV18=152
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $incremental; $x.auditValuesFactorySha256=''
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$cases = (Get-EIdempotencyMethods | ForEach-Object {
    $body = if ($_ -ceq 'purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid') {
        '<system-out>E_PURGE_CHECK_RESTORED: CK_IDEMPOTENCIA_ANALISIS_07 validated</system-out>'
    } else { '' }
    "<testcase name=`"$_`">$body</testcase>"
}) -join ''
$incrementalXml = '<testsuite name="com.mnk.identipatia.analysis.service.AnalysisIdempotencyServiceIntegrationTest" tests="3" errors="0" failures="0" skipped="0">' + $cases + '</testsuite>'
Expect-Pass { Assert-EIdempotencyReport ([xml]$incrementalXml) }
Expect-Reject { Assert-EIdempotencyReport ([xml]$incrementalXml.Replace('CK_IDEMPOTENCIA_ANALISIS_07','CK_IDEMPOTENCIA_ANALISIS_05')) }
Expect-Reject { Assert-EIdempotencyReport ([xml]$incrementalXml.Replace('acceptedRequestReplaysOriginalResponseWithoutAnotherAdmission','unapprovedCase')) }
Expect-Reject { Assert-EIdempotencyReport ([xml]$incrementalXml.Replace('failures="0"','failures="1"')) }
$grouped = Copy-Data $scope
$grouped.purpose='E_GROUPED'
$plan=Get-EGroupedPlan
$grouped.scenarios=@($plan.inventory.Keys | ForEach-Object { @{name=$_;kind=$plan.inventory[$_]} })
$grouped.maxV18=2; $grouped.maxV17=0
$grouped.grouped=@{selector=$plan.selector;sourcesSha256=(Get-EGroupedSourcesSha256 $repoRoot);sessionScenario=$plan.sessionScenario}
Expect-Pass {
    Assert-EScope $grouped ('9' * 64) 'AUTH-TEST-01' $now
    if ($grouped.scenarios.Count -ne 2 -or
        @($grouped.scenarios | Where-Object kind -CEQ 'V18').Count -ne 2 -or
        @($grouped.scenarios | Where-Object kind -CEQ 'V17').Count -ne 0) { throw 'Unexpected grouped counts' }
}
Expect-Pass {
    $filters=$plan.selector -split ','
    if ($filters.Count -ne 2) { throw 'Unexpected number of grouped test classes' }
    $selectedMethods=$filters -split '[#+,]'
    if (@(Get-EIdempotencyMethods | Where-Object { $_ -cin $selectedMethods }).Count) {
        throw 'Grouped selector includes previously accredited focal cases'
    }
    foreach ($filter in $filters) {
        $class,$methods=$filter -split '#',2
        $files=@(Get-ChildItem -LiteralPath (Join-Path $repoRoot 'backend/src/test/java') -Recurse -Filter "$class.java" -File)
        if ($files.Count -ne 1) { throw "Grouped test class unavailable: $class" }
        $source=[IO.File]::ReadAllText($files[0].FullName)
        if ($methods) {
            foreach ($method in ($methods -split '\+')) {
                if ($source -cnotmatch "\bvoid\s+$([regex]::Escape($method))\s*\(") {
                    throw "Grouped test method unavailable: $class#$method"
                }
            }
        }
    }
}
Expect-Pass {
    $selection = 'StandardSessionIntegrationTest#textAnalysisReturns503AndPersistsNothingWhenAiIsDisabled+activeAdminCannotCreateStandardSession+realCookieHeaderCsrfProtectsCreateConsentAndClose+onlyActiveStandardCanCreateSession+historicalAdminSessionCannotBeUsedForSessionConsentOrAnalysis+missingInvalidExpiredAndInactiveSessionsReturn401AndAreInvalidated+corsAllowsExplicitDevOriginCredentialsAndCsrfHeaderOnly+deletingUserWithSessionHistoryDeactivatesAndPreservesTraceability,UserListingIntegrationTest'
    if ($plan.selector -cne $selection -or
        (($plan.inventory.Keys | Sort-Object) -join ',') -cne 'standard_session_expired,user_listing') {
        throw 'Grouped plan must contain only the two remaining destinations'
    }
}
$verifiedGroup = Copy-Data $actualSourceScope
foreach ($field in $sourcePaths.Keys) {
    $verifiedGroup[$field] = (Get-FileHash -LiteralPath (Join-Path $repoRoot $sourcePaths[$field])).Hash.ToLowerInvariant()
}
$verifiedGroup.purpose='E_GROUPED'; $verifiedGroup.grouped=$grouped.grouped.Clone()
Expect-Pass { Assert-EProvisioningSources $verifiedGroup $repoRoot }
$verifiedGroup.grouped.sourcesSha256='0' * 64
Expect-Reject { Assert-EProvisioningSources $verifiedGroup $repoRoot }
$x=Copy-Data $grouped; $x.grouped.selector+=',EMainGateIT'
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.scenarios[0].name='image_disabled_1'
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.scenarios=$incremental.scenarios
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.scenarios=@($x.scenarios | Select-Object -Skip 1)
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.maxV18=152
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.grouped.sessionScenario='standard_session'
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.grouped.selector=$x.grouped.selector.Replace(',UserListingIntegrationTest','+tokenIsHmacProtectedAndTtlsAndRenewalRespectAbsoluteLimit,UserListingIntegrationTest')
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.scenarios[0].name='provisioning_contract'
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.purpose='E_INTEGRAL'
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$historicalPlan = Get-EHistoricalPlan
$historical = Copy-Data $scope
$historical.purpose='E_HISTORICAL'; $historical.maxV18=0; $historical.maxV17=0
$historical.historical=@{selector=$historicalPlan.selector; sourcesSha256=$grouped.grouped.sourcesSha256; targets=$historicalPlan.targets}
$historical.scenarios=@($historicalPlan.targets.Keys | ForEach-Object { @{name=$_;kind='HISTORICAL'} })
Expect-Pass { Assert-EScope $historical ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $historical; $x.historical.targets.historical_guides=@(18)
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $historical; $x.scenarios=$grouped.scenarios
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $grouped; $x.scenarios=$historical.scenarios
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $historical; $x.historical.selector=$grouped.grouped.selector
Expect-Reject { Assert-EScope $x ('9' * 64) 'AUTH-TEST-01' $now }
$x=Copy-Data $verifiedGroup; $x.purpose='E_HISTORICAL'; $x.historical=$historical.historical.Clone()
Expect-Pass { Assert-EProvisioningSources $x $repoRoot }
$x.historical.sourcesSha256='0' * 64
Expect-Reject { Assert-EProvisioningSources $x $repoRoot }
$receipt = @{runId=$historical.runId; scenario='historical_phone'; kind='HISTORICAL'; phase='target'; result='issued'; imageId=$historical.imageId;
    operationId='80f004a2-5bb8-457d-bbc7-d20f22e745ab'; database='d5_historical_phone'; containerId=('a' * 64)}
$result = @{scenario=$receipt.scenario; database=$receipt.database; containerId=$receipt.containerId; operationId=$receipt.operationId; oid=16385; versions=@(12,13)}
Expect-Pass { Assert-EHistoricalResult $historical $receipt.scenario $receipt $result }
$x=Copy-Data $result; $x.versions=@(12,18)
Expect-Reject { Assert-EHistoricalResult $historical $receipt.scenario $receipt $x }
$x=Copy-Data $result; $x.containerId='b' * 64
Expect-Reject { Assert-EHistoricalResult $historical $receipt.scenario $receipt $x }
$x=Copy-Data $result; $x.oid=0
Expect-Reject { Assert-EHistoricalResult $historical $receipt.scenario $receipt $x }
$x=Copy-Data $receipt; $x.phase='open'
Expect-Reject { Assert-EHistoricalResult $historical $receipt.scenario $x $result }
$signalLog = Join-Path ([IO.Path]::GetTempPath()) ('identipat-e-log-pure-' + [guid]::NewGuid().ToString('N'))
try {
    $offsets=@{}
    [IO.File]::WriteAllText($signalLog,"E_FUNCTIONAL_FAILURE: idempotency_service_1 Example#test`nFailures: 1`nE_INTEGR")
    Expect-Pass { Assert-ENoCriticalSignal @($signalLog) $offsets }
    [IO.File]::AppendAllText($signalLog,"AL_STOP: FAILED`n")
    Expect-Reject { Assert-ENoCriticalSignal @($signalLog) $offsets }
    [IO.File]::WriteAllText($signalLog,'')
    Expect-Reject { Assert-ENoCriticalSignal @($signalLog) $offsets }
} finally {
    Remove-Item -LiteralPath $signalLog -Force -ErrorAction SilentlyContinue
}
$pilotMethodMap=@('p01TransactionalLockReproducesBoundedBlock','p02SessionLockMigratesV18Atomically','p03ConcurrentMigratorsSerializeSameHistory','p04LateFailureRollsBackV18WritesAndReleasesSessionLock')
for($i=0;$i -lt (Get-EPilotScenarios).Count;$i++){if((Get-EPilotTestMethod (Get-EPilotScenarios)[$i]) -cne $pilotMethodMap[$i]){throw 'Pilot runner/test method map differs'};$passed++}
Expect-Reject { Get-EPilotTestMethod 'pilot_p05' }
$pilotPassReport=[xml]'<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase name="p04LateFailureRollsBackV18WritesAndReleasesSessionLock" /></testsuite>'
Expect-Pass { if((Assert-EPilotSurefireSuccess $pilotPassReport 'pilot_p04') -cne $pilotMethodMap[3]){throw 'P04 report mapping differs'} }
$surefireStyleReport=[xml]'<testsuite name="com.mnk.identipatia.provisioning.e.FlywayLockPilotIT" tests="1" failures="0" errors="0" skipped="0"><testcase name="p01TransactionalLockReproducesBoundedBlock" /></testsuite>'
Expect-Pass { if((Assert-EPilotSurefireSuccess $surefireStyleReport 'pilot_p01') -cne $pilotMethodMap[0]){throw 'Surefire root name attribute masked the XML element name'} }
Expect-Reject { Assert-EPilotSurefireSuccess ([xml]'<testsuite tests="0" failures="0" errors="0" skipped="0" />') 'pilot_p04' }
Expect-Reject { Assert-EPilotSurefireSuccess ([xml]'<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase name="p03ConcurrentMigratorsSerializeSameHistory" /></testsuite>') 'pilot_p04' }
Expect-Reject { Assert-EPilotSurefireSuccess ([xml]'<testsuite tests="1" failures="1" errors="0" skipped="0"><testcase name="p04LateFailureRollsBackV18WritesAndReleasesSessionLock"><failure /></testcase></testsuite>') 'pilot_p04' }
$x=Copy-Data $pilot; $x.scenarios+=@{name='application';kind='V18'}; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $pilot; $x.scenarios=@($x.scenarios | Where-Object {$_.name -ne 'pilot_p04'}); Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $pilot; $x.maxV18=152; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $pilot; $x.pilotRunnerSha256=''; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $pilot; $x.pilotModes.pilot_p02='transactional'; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$pilotCalls = [Collections.Generic.List[string]]::new()
$pilotSequence = Invoke-EPilotSequential { param($scenario) $pilotCalls.Add($scenario); 0 }
if (($pilotSequence -join ',') -cne 'pilot_p01,pilot_p02,pilot_p03,pilot_p04' -or
    ($pilotCalls -join ',') -cne 'pilot_p01,pilot_p02,pilot_p03,pilot_p04') { throw 'Pilot sequence did not complete in approved order' }
$passed++
$pilotCalls.Clear()
$p01Outcome = @{expectedLockTimeout=$false}
$null = Invoke-EPilotSequential {
    param($scenario)
    if ($scenario -eq 'pilot_p01') { $p01Outcome.expectedLockTimeout=$true; $pilotCalls.Add('pilot_p01:expected-lock-timeout'); return 0 }
    $pilotCalls.Add($scenario); return 0
}
if (-not $p01Outcome.expectedLockTimeout -or ($pilotCalls -join ',') -cne
    'pilot_p01:expected-lock-timeout,pilot_p02,pilot_p03,pilot_p04') { throw 'Expected controlled P01 outcome did not allow the approved continuation' }
$passed++
$pilotCalls.Clear()
Expect-Reject { Invoke-EPilotSequential { param($scenario) $pilotCalls.Add($scenario); if($scenario -eq 'pilot_p01'){return 1}; return 0 } }
if (($pilotCalls -join ',') -cne 'pilot_p01') { throw 'Infrastructure failure in P01 did not stop P02–P04' }
$passed++
$pilotCalls.Clear()
Expect-Reject { Invoke-EPilotSequential { param($scenario) $pilotCalls.Add($scenario); if($scenario -eq 'pilot_p02'){return 1}; return 0 } }
if (($pilotCalls -join ',') -cne 'pilot_p01,pilot_p02') { throw 'Unexpected P02 failure did not stop P03–P04' }
$passed++
$pilotCalls.Clear()
Expect-Reject { Invoke-EPilotSequential { param($scenario) $pilotCalls.Add($scenario); if($scenario -eq 'pilot_p01'){return 'EXPECTED_LOCK_TIMEOUT'}; return 0 } }
if (($pilotCalls -join ',') -cne 'pilot_p01') { throw 'Unclassified P01 result did not stop the sequence' }
$passed++
$x=Copy-Data $scope; $x.scenarios=@(@{name='pilot_p01';kind='PILOT'}); Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
Expect-Reject { Assert-EObservation (@{scenario='application';host='localhost';port=55432;serverAddress='172.17.0.2/32';controlRole='d5_control';migratorRole='d5_migrator';runtimeRole='d5_runtime'}) 'target' 'pilot_p01' }
Expect-Pass { $i=Convert-EContainerInspect '[{"State":{"Running":true},"Image":"sha256:abc"}]'; if($i.Image -cne 'sha256:abc'){throw 'Inspect shape lost'} }
Expect-Reject { Convert-EContainerInspect '[{"State":{"Running":false}}]' }
Expect-Reject { Convert-EContainerInspect '[{"State":{"Running":true}},{"State":{"Running":true}}]' }
Expect-Pass { Assert-EFixture $fixture }
Expect-Pass { Assert-EObservation $targetObs 'target' 'application'; Assert-EIndependent $scope $targetObs $proof 'target' 'application' $null }
$target = New-EDocument $scope $targetObs 'target' 'application' $null $fixture
if ($target.environment -cne 'E_ISOLATED' -or $target.database -cne 'd5_application' -or $target.expectedServerAddress -cne '172.17.0.2/32') { throw 'Target contract invalid' }
$prior = @{containerId=$proof.containerId; operationId=$target.operationId; database=$target.database; manifestSha256=('2' * 64)}
$manifestObs = @{scenario='application';operationId=$target.operationId;database=$target.database;oid=1234;address='172.17.0.2/32';port=55432;startedAt='2026-12-19T05:01:00Z'}
$mProof = Copy-Data $proof; $mProof.databaseExists=$true; $mProof.database=$target.database; $mProof.oid=1234; $mProof.migratorRole='d5_migrator'; $mProof.runtimeRole='d5_runtime'; $mProof.historyCount=18; $mProof.tableCount=19
Expect-Pass { Assert-EObservation $manifestObs 'manifest' 'application'; Assert-EIndependent $scope $manifestObs $mProof 'manifest' 'application' $prior }
$manifest = New-EDocument $scope $manifestObs 'manifest' 'application' $prior $fixture
if ($manifest.operationId -cne $target.operationId -or -not $manifest.fixture -or $manifest.guides.Count -ne 7) { throw 'Manifest contract invalid' }
$openObs = @{scenario='application';operationId=$target.operationId;database=$target.database;oid=1234;address='172.17.0.2/32';port=55432;manifestSha256=$prior.manifestSha256}
$oProof = Copy-Data $mProof; $oProof.emptyTables=$false; $oProof.bootstrapCount=6
Expect-Pass { Assert-EObservation $openObs 'open' 'application'; Assert-EIndependent $scope $openObs $oProof 'open' 'application' $prior }
$open = New-EDocument $scope $openObs 'open' 'application' $prior $fixture
if ($open.bootstrapManifestSha256 -cne $prior.manifestSha256 -or $open.approvalReference -ceq $target.approvalReference) { throw 'Open contract invalid' }
$v17Obs = Copy-Data $targetObs; $v17Obs.scenario='e02_wrong_identity'
Expect-Pass { Assert-EObservation $v17Obs 'target' 'e02_wrong_identity'; Assert-EIndependent $scope $v17Obs $proof 'target' 'e02_wrong_identity' $null }

Expect-Reject { Assert-EScope $scope ('9' * 64) 'WRONG-AUTH' $now }
Expect-Reject { Assert-EScope $scope ('0' * 63) 'AUTH-TEST-01' $now }
Expect-Reject { Assert-EScope $scope ('9' * 64) 'AUTH-TEST-01' $now.AddDays(2) }
$x=Copy-Data $scope; $x.commit='wrong'; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $scope; $x.imageId='sha256:'+('0'*64); Expect-Reject { Assert-EIndependent $x $targetObs $proof 'target' 'application' $null }
$x=Copy-Data $scope; $x.host='remote.example'; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $scope; $x.roles.runtime='d5_control'; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $targetObs; $x.scenario='unlisted'; Expect-Reject { Assert-EObservation $x 'target' 'application' }
$x=Copy-Data $targetObs; $x.extra='forbidden'; Expect-Reject { Assert-EObservation $x 'target' 'application' }
$x=Copy-Data $manifestObs; $x.oid=9999; Expect-Reject { Assert-EIndependent $scope $x $mProof 'manifest' 'application' $prior }
$x=Copy-Data $mProof; $x.certificateHost=$false; Expect-Reject { Assert-EIndependent $scope $manifestObs $x 'manifest' 'application' $prior }
$x=Copy-Data $mProof; $x.runtimeConnect=$true; Expect-Reject { Assert-EIndependent $scope $manifestObs $x 'manifest' 'application' $prior }
$x=Copy-Data $mProof; $x.emptyTables=$false; Expect-Reject { Assert-EIndependent $scope $manifestObs $x 'manifest' 'application' $prior }
$x=Copy-Data $oProof; $x.bootstrapCount=5; Expect-Reject { Assert-EIndependent $scope $openObs $x 'open' 'application' $prior }
$x=Copy-Data $scope; $x.scenarios=@($scope.scenarios[0],$scope.scenarios[0]); Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $scope; $x.maxV18=0; Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $proof; $x.bindAddress='0.0.0.0'; Expect-Reject { Assert-EIndependent $scope $targetObs $x 'target' 'application' $null }
$x=Copy-Data $proof; $x.serverAddress='172.17.0.2'; Expect-Reject { Assert-EIndependent $scope $targetObs $x 'target' 'application' $null }
$x=Copy-Data $proof; $x.containerId='0'*64; Expect-Reject { Assert-EIndependent $scope $manifestObs $x 'manifest' 'application' $prior }
$x=Copy-Data $openObs; $x.manifestSha256='0'*64; Expect-Reject { Assert-EIndependent $scope $x $oProof 'open' 'application' $prior }
$x=Copy-Data $mProof; $x.operationalEmpty=$false; Expect-Reject { Assert-EIndependent $scope $manifestObs $x 'manifest' 'application' $prior }
$x=Copy-Data $mProof; $x.containerId=''; Expect-Reject { Assert-EIndependent $scope $manifestObs $x 'manifest' 'application' $prior }
$x=Copy-Data $manifestObs; $x.Remove('startedAt'); Expect-Reject { Assert-EObservation $x 'manifest' 'application' }
$x=Copy-Data $targetObs; $x.port=1234; Expect-Reject { Assert-EIndependent $scope $x $proof 'target' 'application' $null }
$x=Copy-Data $scope; $x.scenarios=@(@{name='application';kind='V17'}); Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $scope; $x.scenarios=@(@{name='unknown';kind='V18'}); Expect-Reject { Assert-EScope $x ('9'*64) 'AUTH-TEST-01' $now }
$x=Copy-Data $fixture; $x.guides[0].sha256='0'*64; Expect-Reject { Assert-EFixture $x }
$x=Copy-Data $fixture; $x.admin.email='real@example.com'; Expect-Reject { Assert-EFixture $x }
if ((Get-EKnownScenarios).Count -ne 162) { throw 'Scenario inventory changed' }
$passed++
$temporary = Join-Path ([IO.Path]::GetTempPath()) ('e-broker-pure-' + [guid]::NewGuid().ToString('N'))
try {
    foreach ($name in @('a','d','s','r')) { [IO.Directory]::CreateDirectory((Join-Path $temporary $name)) | Out-Null }
    $paths = Copy-Data $scope
    $paths.approvalRoot=Join-Path $temporary 'a'; $paths.digestRoot=Join-Path $temporary 'd'
    $paths.secretRoot=Join-Path $temporary 's'; $paths.receiptRoot=Join-Path $temporary 'r'
    Expect-Pass { Assert-ECustody $paths ([IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))) }
    Expect-Pass { Assert-ENewPublication $paths.approvalRoot $paths.digestRoot $paths.secretRoot $paths.receiptRoot 'target' }
    [IO.File]::WriteAllText((Join-Path $paths.approvalRoot 'target.json'),'partial')
    Expect-Reject { Assert-ENewPublication $paths.approvalRoot $paths.digestRoot $paths.secretRoot $paths.receiptRoot 'target' }
    $paths.digestRoot=$paths.approvalRoot
    Expect-Reject { Assert-ECustody $paths ([IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))) }
    $paths.digestRoot=Join-Path $temporary 'd'; $paths.secretRoot=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
    Expect-Reject { Assert-ECustody $paths ([IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))) }
    $fakeScope = Join-Path $temporary 'scope.json'
    [IO.File]::WriteAllText($fakeScope,'{}')
    $null = & (Join-Path $PSHOME 'pwsh.exe') -NoProfile -File (Join-Path $PSScriptRoot 'e-broker.ps1') -ScopePath $fakeScope -ApprovedScopeSha256 ('0'*64) -ApprovalId 'AUTH-TEST-01' -FixturePath $fakeScope -Phase target -Scenario application 2>&1
    if ($LASTEXITCODE -ne 1 -or (Test-Path -LiteralPath (Join-Path $temporary 'a/application/target.json'))) { throw 'Malformed scope created a document' }
    $passed++
    [IO.File]::WriteAllText($fakeScope,'{"x":1,"x":2}')
    $digest=Get-ESha256 ([IO.File]::ReadAllBytes($fakeScope))
    $null = & (Join-Path $PSHOME 'pwsh.exe') -NoProfile -File (Join-Path $PSScriptRoot 'e-broker.ps1') -ScopePath $fakeScope -ApprovedScopeSha256 $digest -ApprovalId 'AUTH-TEST-01' -FixturePath $fakeScope -Phase target -Scenario application 2>&1
    if ($LASTEXITCODE -ne 1 -or (Test-Path -LiteralPath (Join-Path $temporary 'a/application/target.json'))) { throw 'Duplicate JSON created a document' }
    $passed++
} finally {
    $resolved = [IO.Path]::GetFullPath($temporary)
    if ($resolved.StartsWith([IO.Path]::GetFullPath([IO.Path]::GetTempPath()),[StringComparison]::OrdinalIgnoreCase) -and (Test-Path -LiteralPath $resolved)) { Remove-Item -LiteralPath $resolved -Recurse -Force }
}
if (Test-Path -LiteralPath $fixtureTemp) { Remove-Item -LiteralPath $fixtureTemp -Force }
if ($null -ne $manifest.admin.password -or $null -ne $open.admin -or $null -ne $target.admin) { throw 'ADMIN secret leaked into document' }
$passed++
Write-Output "Broker pure decisions: $passed passed; Docker and DB not used."
