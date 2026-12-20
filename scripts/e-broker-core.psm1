Set-StrictMode -Version Latest

function Assert-EKeys($Value, [string[]]$Names, [string]$Label) {
    if ($null -eq $Value -or $Value -isnot [System.Collections.IDictionary]) { throw "${Label}: object required" }
    $actual = @($Value.Keys | Sort-Object)
    $expected = @($Names | Sort-Object)
    if (($actual -join ',') -cne ($expected -join ',')) { throw "${Label}: fields differ" }
}

function Get-ESha256([byte[]]$Bytes) {
    return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($Bytes)).ToLowerInvariant()
}

function Convert-EDbRows([string]$Hex) {
    if ($Hex -cnotmatch '\A(?:[0-9a-f]{2})+\z') { throw 'Independent database JSON transport invalid' }
    try {
        $utf8 = [Text.UTF8Encoding]::new($false, $true)
        $json = $utf8.GetString([Convert]::FromHexString($Hex))
        $rows = ConvertFrom-Json -InputObject $json -AsHashtable -NoEnumerate -DateKind String -Depth 20 -ErrorAction Stop
    } catch {
        throw 'Independent database JSON invalid'
    }
    if ($rows -isnot [array] -or @($rows | Where-Object { $_ -isnot [Collections.IDictionary] }).Count) {
        throw 'Independent database rows invalid'
    }
    return $rows
}

function Get-EDbFieldType($Value) {
    if ($null -eq $Value) { return 'null' }
    if ($Value -is [string]) { return 'string' }
    if ($Value -is [long] -or $Value -is [int]) { return 'integer' }
    if ($Value -is [bool]) { return 'boolean' }
    if ($Value -is [ValueType] -and $Value -isnot [datetime] -and $Value -isnot [datetimeoffset]) {
        return 'other-scalar'
    }
    if ($Value -is [datetime] -or $Value -is [datetimeoffset]) { return 'datetime' }
    return 'non-scalar'
}

function Assert-DbFields([string]$Table, [Collections.IDictionary]$Row,
        [Collections.IDictionary]$Expected, [hashtable]$Mapping) {
    foreach ($field in ($Mapping.Keys | Sort-Object)) {
        $key = $Mapping[$field]
        $expectedType = if ($key -cin $Expected.Keys) { Get-EDbFieldType ($Expected[$key]) } else { 'missing' }
        $observedType = if ($field -cin $Row.Keys) { Get-EDbFieldType ($Row[$field]) } else { 'missing' }
        $category = if ($expectedType -eq 'missing' -or $observedType -eq 'missing') { 'missing-field' }
        elseif ($expectedType -eq 'null' -or $observedType -eq 'null') { 'unexpected-null' }
        elseif ($expectedType -cne $observedType) { 'type-mismatch' }
        elseif ($expectedType -cnotin @('string','integer','boolean')) { 'unsupported-type' }
        elseif ($expectedType -ceq 'string') {
            if (![string]::Equals($Expected[$key], $Row[$field], [StringComparison]::Ordinal)) { 'value-mismatch' }
        } elseif ($Expected[$key] -ne $Row[$field]) { 'value-mismatch' }
        if ($category) {
            $failure = [InvalidOperationException]::new("Approved fixture mismatch: table=$Table field=$field expectedType=$expectedType observedType=$observedType category=$category")
            $failure.Data['FixtureMismatch'] = [ordered]@{
                table=$Table; field=$field; expectedType=$expectedType; observedType=$observedType; category=$category
            }
            throw $failure
        }
    }
}

function Get-EKnownScenarios {
    $known = @{}
    foreach ($name in @('application','user_listing','standard_session','provisioning_contract','main_gate')) { $known[$name] = 'V18' }
    $counts = @{ admission_http=4; audio_analysis=27; pdf_analysis=15; text_analysis=23; image_analysis=11; admission_service=12; idempotency_service=11; image_disabled=1; persistent_consent=5; reporting=11; guidance=7; guidance_view=9; operational_dataset=5; operational_query=6 }
    foreach ($prefix in $counts.Keys) { for ($i=1; $i -le $counts[$prefix]; $i++) { $known["${prefix}_$i"] = 'V18' } }
    foreach ($name in @('e02_missing_guc','e02_wrong_guc','e02_wrong_identity','e02_operational','e02_missing_seed','e02_extra_seed','e02_changed_seed','e02_catalog_drift','e02_history_drift','e02_rollback')) { $known[$name] = 'V17' }
    return $known
}

function Get-EPilotScenarios {
    return @('pilot_p01','pilot_p02','pilot_p03','pilot_p04')
}

function Get-EIdempotencyScenarios {
    $inventory = @{}
    foreach ($index in 1..3) { $inventory["idempotency_service_$index"] = 'V18' }
    return $inventory
}

function Get-EIdempotencyMethods {
    return @('acceptedRequestReplaysOriginalResponseWithoutAnotherAdmission',
        'purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid',
        'databaseRejectsAClaimLeaseOutsideItsRetentionWindow')
}

function Get-EGroupedPlan {
    $sessionScenario = 'standard_session_expired'
    $sessionMethods = @('textAnalysisReturns503AndPersistsNothingWhenAiIsDisabled',
        'activeAdminCannotCreateStandardSession','realCookieHeaderCsrfProtectsCreateConsentAndClose',
        'onlyActiveStandardCanCreateSession','historicalAdminSessionCannotBeUsedForSessionConsentOrAnalysis',
        'missingInvalidExpiredAndInactiveSessionsReturn401AndAreInvalidated',
        'corsAllowsExplicitDevOriginCredentialsAndCsrfHeaderOnly','deletingUserWithSessionHistoryDeactivatesAndPreservesTraceability')
    return @{
        selector=('StandardSessionIntegrationTest#' + ($sessionMethods -join '+') + ',UserListingIntegrationTest')
        inventory=@{$sessionScenario='V18'; user_listing='V18'}
        sessionScenario=$sessionScenario
    }
}

function Get-EGroupedSourcesSha256([string]$RepoRoot) {
    $backend = Join-Path $RepoRoot 'backend'
    $files = @(Get-ChildItem -LiteralPath (Join-Path $backend 'src') -Recurse -File -Force)
    $files += Get-Item -LiteralPath (Join-Path $backend 'pom.xml'),(Join-Path $backend 'mvnw.cmd')
    $files += Get-ChildItem -LiteralPath (Join-Path $backend '.mvn') -Recurse -File -Force
    $entries = [Collections.Generic.List[string]]::new()
    foreach ($file in $files) {
        if ($file.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Linked grouped source forbidden' }
        $relative = [IO.Path]::GetRelativePath($backend,$file.FullName).Replace('\','/')
        $stream = $file.OpenRead()
        try { $hash = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream)).ToLowerInvariant() }
        finally { $stream.Dispose() }
        $entries.Add("$relative=$hash")
    }
    $entries.Sort([StringComparer]::Ordinal)
    return Get-ESha256 ([Text.Encoding]::UTF8.GetBytes($entries -join "`n"))
}

function Get-EHistoricalPlan {
    return @{
        selector=(@('UserPhoneMigrationTest#v13DropsOnlyPhoneAndPreservesExistingUserAndMobilePhone',
            'AnalysisImageMigrationTest#upgradesPopulatedV15ToV16WithoutLosingHistoricalPdfOrConstraints',
            'AnalysisAdmissionMigrationTest#v10BackfillsLegacyAnalysesWithCompleteAndConstrainedMappings',
            'ReportingMigrationTest#migrationsPreserveHistoricalContextAndAllowOnlyReportVersions10And11',
            'GuidanceSeedMigrationTest#v17PublishesUpdatedPatentGuidesAsNewVersionsWithValidHashes') -join ',')
        targets=[ordered]@{historical_phone=@(12,13); historical_image=@(15,16); historical_admission=@(9,10);
            historical_reporting=@(4,17); historical_guides=@(17)}
    }
}

function Assert-EHistoricalResult($Scope, [string]$Scenario, $Receipt, $Result) {
    Assert-EKeys $Result @('scenario','database','oid','operationId','containerId','versions') 'historical result'
    $targets = $Scope.historical.targets[$Scenario]
    if ($null -eq $targets -or $Receipt.kind -cne 'HISTORICAL' -or $Receipt.phase -cne 'target' -or
        $Receipt.result -cne 'issued' -or $Receipt.runId -cne $Scope.runId -or $Receipt.scenario -cne $Scenario -or
        $Receipt.imageId -cne $Scope.imageId -or $Result.scenario -cne $Scenario -or
        $Result.database -cne ('d5_' + $Scenario) -or $Result.database -cne $Receipt.database -or
        $Result.operationId -cne $Receipt.operationId -or $Result.containerId -cne $Receipt.containerId -or
        $Result.containerId -cnotmatch '^[0-9a-f]{64}$' -or
        ($Result.oid -isnot [long] -and $Result.oid -isnot [int]) -or $Result.oid -le 0 -or
        $Result.versions -isnot [array] -or @($Result.versions | Where-Object { $_ -isnot [long] -and $_ -isnot [int] }).Count -or
        ($Result.versions -join ',') -cne ($targets -join ',')) {
        throw 'Historical result differs from the approved target receipt or Flyway versions'
    }
}

function Assert-EIdempotencyReport([xml]$Report) {
    $suite = $Report.DocumentElement
    if ($null -eq $suite -or $suite.LocalName -cne 'testsuite' -or
        $suite.GetAttribute('name') -cne 'com.mnk.identipatia.analysis.service.AnalysisIdempotencyServiceIntegrationTest' -or
        $suite.GetAttribute('tests') -cne '3' -or $suite.GetAttribute('failures') -cne '0' -or
        $suite.GetAttribute('errors') -cne '0' -or $suite.GetAttribute('skipped') -cne '0') {
        throw 'Incremental Surefire result is not complete and successful'
    }
    $methods = @($suite.SelectNodes('testcase') | ForEach-Object { $_.GetAttribute('name') } | Sort-Object)
    if (($methods -join ',') -cne ((Get-EIdempotencyMethods | Sort-Object) -join ',') -or
        $null -ne $suite.SelectSingleNode('testcase/error|testcase/failure|testcase/skipped')) {
        throw 'Incremental Surefire methods differ from the approved selector'
    }
    $purge = $suite.SelectSingleNode("testcase[@name='purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid']/system-out")
    if ($null -eq $purge -or $purge.InnerText -cnotmatch '(?m)^E_PURGE_CHECK_RESTORED: CK_IDEMPOTENCIA_ANALISIS_07 validated\r?$') {
        throw 'Post-purge CHECK validation evidence is missing'
    }
}

function Assert-ENoCriticalSignal([string[]]$Logs, [hashtable]$Offsets) {
    $buffer = [byte[]]::new(65536)
    foreach ($log in $Logs) {
        if (-not (Test-Path -LiteralPath $log -PathType Leaf)) {
            if ($Offsets.ContainsKey($log)) { throw 'Supervised log disappeared' }
            continue
        }
        if (-not $Offsets.ContainsKey($log)) { $Offsets[$log] = @{ position=0L; tail='' } }
        $cursor = $Offsets[$log]
        $stream = [IO.File]::Open($log,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::ReadWrite)
        try {
            if ($stream.Length -lt $cursor.position) { throw 'Supervised log was truncated' }
            $stream.Position = $cursor.position
            $remaining = $stream.Length - $stream.Position
            while ($remaining -gt 0) {
                $length = $stream.Read($buffer,0,[int][Math]::Min($buffer.Length,$remaining))
                if ($length -le 0) { throw 'Supervised log could not be read' }
                $chunk = $cursor.tail + [Text.Encoding]::ASCII.GetString($buffer,0,$length)
                if ($chunk -cmatch '(?m)^E_INTEGRAL_STOP: (FAILED|ABORTED)\r?$') {
                    throw 'Critical or unclassified JUnit failure; broker stopped'
                }
                $cursor.tail = $chunk.Substring([Math]::Max(0,$chunk.Length-64))
                $cursor.position = $stream.Position
                $remaining -= $length
            }
        } finally { $stream.Dispose() }
    }
}

function Get-EPilotTestMethod([string]$Scenario) {
    $methods = @{
        pilot_p01='p01TransactionalLockReproducesBoundedBlock'
        pilot_p02='p02SessionLockMigratesV18Atomically'
        pilot_p03='p03ConcurrentMigratorsSerializeSameHistory'
        pilot_p04='p04LateFailureRollsBackV18WritesAndReleasesSessionLock'
    }
    if (-not $methods.ContainsKey($Scenario)) { throw 'Pilot scenario has no approved test method' }
    return $methods[$Scenario]
}

function Assert-EPilotSurefireSuccess([xml]$Report, [string]$Scenario) {
    $expectedMethod = Get-EPilotTestMethod $Scenario
    # PowerShell's XML adapter resolves .Name to the XML attribute named "name"
    # when that attribute exists. Surefire reports set it to the test class, so
    # inspect the underlying element's LocalName to validate the actual root.
    if ($null -eq $Report.DocumentElement -or $Report.DocumentElement.LocalName -cne 'testsuite') {
        throw 'Pilot Surefire report root invalid'
    }
    $suite = $Report.DocumentElement
    if ([int]$suite.GetAttribute('tests') -ne 1 -or
        [int]$suite.GetAttribute('failures') -ne 0 -or
        [int]$suite.GetAttribute('errors') -ne 0 -or
        [int]$suite.GetAttribute('skipped') -ne 0) {
        throw "Pilot scenario $Scenario did not produce exactly one clean test"
    }
    $cases = @($Report.SelectNodes('/testsuite/testcase') | Where-Object {
        $_.GetAttribute('name') -ceq $expectedMethod
    })
    if ($cases.Count -ne 1) { throw "Pilot Surefire method mismatch for $Scenario" }
    return $expectedMethod
}

function Invoke-EPilotSequential([scriptblock]$Action) {
    if ($null -eq $Action) { throw 'Pilot action required' }
    $completed = [Collections.Generic.List[string]]::new()
    foreach ($scenario in Get-EPilotScenarios) {
        $result = @(& $Action $scenario)
        if ($result.Count -ne 1 -or $result[0] -isnot [int]) {
            throw "Pilot scenario $scenario returned no single integer exit code; sequence stopped"
        }
        if ($result[0] -ne 0) {
            throw "Pilot scenario $scenario failed with exit code $($result[0]); sequence stopped"
        }
        $completed.Add($scenario)
    }
    return ,$completed.ToArray()
}

function Assert-ERunPurpose($Scope) {
    if ($Scope.purpose -ceq 'E_HISTORICAL') {
        $plan = Get-EHistoricalPlan
        Assert-EKeys $Scope.pilotModes @() 'historical scope pilot modes'
        Assert-EKeys $Scope.historical @('selector','sourcesSha256','targets') 'historical scope'
        Assert-EKeys $Scope.historical.targets @($plan.targets.Keys) 'historical targets'
        if ($Scope.maxV18 -ne 0 -or $Scope.maxV17 -ne 0 -or
            $Scope.scenarios.Count -ne $plan.targets.Count -or
            $Scope.historical.selector -cne $plan.selector -or $Scope.historical.sourcesSha256 -cnotmatch '^[0-9a-f]{64}$') {
            throw 'Historical inventory, quota or sources differ'
        }
        foreach ($name in $plan.targets.Keys) {
            $targets = $Scope.historical.targets[$name]
            if ($targets -isnot [array] -or @($targets | Where-Object { $_ -isnot [long] -and $_ -isnot [int] }).Count -or
                ($targets -join ',') -cne ($plan.targets[$name] -join ',')) { throw 'Historical Flyway targets differ' }
        }
        return
    }
    if ($Scope.purpose -ceq 'E_GROUPED') {
        Assert-EKeys $Scope.pilotModes @() 'grouped scope pilot modes'
        Assert-EKeys $Scope.grouped @('selector','sourcesSha256','sessionScenario') 'grouped scope'
        $plan = Get-EGroupedPlan
        $names = @($Scope.scenarios | ForEach-Object {
            if (-not $plan.inventory.ContainsKey($_.name) -or $_.kind -cne $plan.inventory[$_.name]) {
                throw 'Grouped destination is outside the fixed plan'
            }
            $_.name
        } | Sort-Object)
        if (($names -join ',') -cne (($plan.inventory.Keys | Sort-Object) -join ',') -or
            $Scope.maxV18 -ne 2 -or $Scope.maxV17 -ne 0 -or
            $Scope.grouped.sessionScenario -cne $plan.sessionScenario -or
            $Scope.grouped.selector -cne $plan.selector -or $Scope.grouped.sourcesSha256 -cnotmatch '^[0-9a-f]{64}$') {
            throw 'Grouped selector, sources, inventory or quota differs'
        }
        return
    }
    if ($Scope.purpose -ceq 'E_INCREMENTAL') {
        $known = Get-EIdempotencyScenarios
        $names = @($Scope.scenarios | ForEach-Object { $_.name } | Sort-Object)
        if (($names -join ',') -cne (($known.Keys | Sort-Object) -join ',') -or
            $Scope.maxV18 -ne $known.Count -or $Scope.maxV17 -ne 0 -or
            @($Scope.scenarios | Where-Object { $_.kind -cne 'V18' }).Count) {
            throw 'Idempotency scope inventory/quota differs'
        }
        Assert-EKeys $Scope.pilotModes @() 'incremental scope pilot modes'
        return
    }
    if ($Scope.purpose -ceq 'E_INTEGRAL') {
        if (@($Scope.scenarios | Where-Object { $_.name -clike 'pilot_*' }).Count -ne 0) { throw 'Integral scope contains pilot destination' }
        return
    }
    if ($Scope.purpose -cne 'FLYWAY_LOCK_PILOT') { throw 'Run purpose invalid' }
    $names = @($Scope.scenarios | ForEach-Object { $_.name } | Sort-Object)
    $expected = @(Get-EPilotScenarios | Sort-Object)
    if (($names -join ',') -cne ($expected -join ',') -or $Scope.maxV18 -ne 4 -or $Scope.maxV17 -ne 0 -or
        @($Scope.scenarios | Where-Object { $_.kind -cne 'PILOT' }).Count -ne 0) { throw 'Pilot inventory/quota differs' }
    if ($Scope.pilotRunnerSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.pilotTestSha256 -cnotmatch '^[0-9a-f]{64}$' -or
        $Scope.pilotHarnessSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.pilotTargetSha256 -cnotmatch '^[0-9a-f]{64}$') { throw 'Pilot source hash missing' }
    Assert-EKeys $Scope.pilotModes @('pilot_p01','pilot_p02','pilot_p03','pilot_p04') 'pilot modes'
    if ($Scope.pilotModes.pilot_p01 -cne 'transactional' -or
        $Scope.pilotModes.pilot_p02 -cne 'session' -or
        $Scope.pilotModes.pilot_p03 -cne 'session' -or
        $Scope.pilotModes.pilot_p04 -cne 'session') { throw 'Pilot lock modes differ' }
}

function Assert-EScope($Scope, [string]$ApprovedDigest, [string]$ApprovalId, [datetimeoffset]$Now) {
    $fields = @('purpose','pilotModes','pilotRunnerSha256','pilotTestSha256','pilotHarnessSha256','pilotTargetSha256','provisioningRunnerSha256','privilegePlanSha256','runtimeRightsSha256','aclContractTestSha256','auditConfigurationSha256','auditValuesFactorySha256','analysisCreationSha256','integralStopListenerSha256','integralStopRegistrationSha256','backendPomSha256','admissionTestClockSha256','admissionServiceITSha256','auditFixturesSha256','idempotencyServiceITSha256','imageAnalysisITSha256','postgresReadinessSha256','runId','approvalId','authority','notBeforeUtc','expiresUtc','commit','v18Sha256','fixtureSha256','brokerCoreSha256','brokerCliSha256','supervisorSha256','mavenRunnerSha256','dockerCliPath','dockerCliSha256','imageId','dockerContext','host','port','serverAddressPolicy','certificatePolicy','roles','scenarios','maxV18','maxV17','approvalRoot','digestRoot','secretRoot','receiptRoot')
    if ($Scope.purpose -ceq 'E_GROUPED') { $fields += 'grouped' }
    if ($Scope.purpose -ceq 'E_HISTORICAL') { $fields += 'historical' }
    Assert-EKeys $Scope $fields 'scope'
    Assert-ERunPurpose $Scope
    foreach ($field in @('provisioningRunnerSha256','pilotHarnessSha256','pilotTargetSha256','privilegePlanSha256','runtimeRightsSha256','aclContractTestSha256','auditConfigurationSha256','auditValuesFactorySha256','analysisCreationSha256','integralStopListenerSha256','integralStopRegistrationSha256','backendPomSha256','admissionTestClockSha256','admissionServiceITSha256','auditFixturesSha256','idempotencyServiceITSha256','imageAnalysisITSha256','postgresReadinessSha256')) {
        if ($Scope[$field] -cnotmatch '^[0-9a-f]{64}$') { throw "Invalid provisioning source hash: $field" }
    }
    if ($ApprovedDigest -cnotmatch '^[0-9a-f]{64}$' -or $ApprovalId -cnotmatch '^[A-Za-z0-9][A-Za-z0-9._-]{7,127}$' -or $Scope.approvalId -cne $ApprovalId) { throw 'Independent scope approval missing' }
    if ($Scope.authority -cnotmatch '^.{8,120}$') { throw 'Nominated authority missing' }
    if ($Scope.runId -cnotmatch '^[a-z0-9][a-z0-9_-]{7,39}$' -or $Scope.commit -cnotmatch '^[0-9a-f]{40}$' -or $Scope.v18Sha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.fixtureSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.brokerCoreSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.brokerCliSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.supervisorSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.mavenRunnerSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.dockerCliSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Scope.imageId -cnotmatch '^sha256:[0-9a-f]{64}$') { throw 'Scope identity invalid' }
    if (-not [IO.Path]::IsPathFullyQualified($Scope.dockerCliPath) -or $Scope.dockerCliPath -cnotmatch 'docker\.exe$') { throw 'Docker CLI path invalid' }
    if ($Scope.dockerContext -cne 'desktop-linux' -or $Scope.host -cnotin @('localhost','127.0.0.1') -or ($Scope.port -isnot [long] -and $Scope.port -isnot [int]) -or $Scope.port -lt 1024 -or $Scope.port -gt 65535 -or $Scope.serverAddressPolicy -cne 'observed-container-bridge-ipv4') { throw 'Scope endpoint invalid' }
    if ($Scope.certificatePolicy -cne 'ephemeral-self-signed-CN-localhost-SAN-localhost-127.0.0.1') { throw 'Certificate policy differs' }
    $start = [datetimeoffset]::Parse($Scope.notBeforeUtc, [Globalization.CultureInfo]::InvariantCulture)
    $end = [datetimeoffset]::Parse($Scope.expiresUtc, [Globalization.CultureInfo]::InvariantCulture)
    if ($start.Offset -ne [timespan]::Zero -or $end.Offset -ne [timespan]::Zero -or $Now -lt $start -or $Now -ge $end -or $end -le $start -or ($end - $start).TotalHours -gt 24) { throw 'Scope expired or not yet valid' }
    Assert-EKeys $Scope.roles @('control','migrator','runtime') 'roles'
    if ($Scope.roles.control -cne 'd5_control' -or $Scope.roles.migrator -cne 'd5_migrator' -or $Scope.roles.runtime -cne 'd5_runtime') { throw 'Scope roles differ' }
    $minimumV18 = if ($Scope.purpose -ceq 'E_HISTORICAL') { 0 } else { 1 }
    if (($Scope.maxV18 -isnot [long] -and $Scope.maxV18 -isnot [int]) -or $Scope.maxV18 -lt $minimumV18 -or $Scope.maxV18 -gt 152 -or ($Scope.maxV17 -isnot [long] -and $Scope.maxV17 -isnot [int]) -or $Scope.maxV17 -lt 0 -or $Scope.maxV17 -gt 10) { throw 'Scope quota invalid' }
    if ($Scope.scenarios -isnot [array] -or $Scope.scenarios.Count -gt 162 -or $Scope.scenarios.Count -lt 1) { throw 'Scope scenarios invalid' }
    $seen = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $known = if ($Scope.purpose -ceq 'E_GROUPED') { (Get-EGroupedPlan).inventory } else { Get-EKnownScenarios }
    if ($Scope.purpose -ceq 'E_HISTORICAL') {
        $known = @{}
        foreach ($name in (Get-EHistoricalPlan).targets.Keys) { $known[$name]='HISTORICAL' }
    }
    if ($Scope.purpose -ceq 'FLYWAY_LOCK_PILOT') { foreach ($name in Get-EPilotScenarios) { $known[$name]='PILOT' } }
    $v18 = 0; $v17 = 0
    foreach ($entry in $Scope.scenarios) {
        Assert-EKeys $entry @('name','kind') 'scenario'
        if ($entry.name -cnotmatch '^[a-z0-9_]{1,32}$' -or -not $seen.Add($entry.name) -or -not $known.ContainsKey($entry.name) -or $known[$entry.name] -cne $entry.kind) { throw 'Scenario unknown, mismatched or duplicate' }
        if ($entry.kind -ceq 'V18' -or $entry.kind -ceq 'PILOT') { if ($entry.name -clike 'e02_*') { throw 'Scenario kind mismatch' }; $v18++ }
        elseif ($entry.kind -ceq 'V17') { if ($entry.name -cnotlike 'e02_*') { throw 'Scenario kind mismatch' }; $v17++ }
        elseif ($entry.kind -cne 'HISTORICAL') { throw 'Scenario kind unknown' }
    }
    if ($v18 -gt $Scope.maxV18 -or $v17 -gt $Scope.maxV17) { throw 'Scope quota exceeded' }
}

function Assert-EObservation($Observation, [string]$Phase, [string]$Scenario) {
    $names = switch ($Phase) {
        'target' { @('scenario','host','port','serverAddress','controlRole','migratorRole','runtimeRole') }
        'manifest' { @('scenario','operationId','database','oid','address','port','startedAt') }
        'open' { @('scenario','operationId','database','oid','address','port','manifestSha256') }
        default { throw 'Unknown phase' }
    }
    Assert-EKeys $Observation $names 'observation'
    if ($Observation.scenario -cne $Scenario) { throw 'Scenario observation differs' }
}

function Assert-ECustody($Scope, [string]$RepositoryRoot) {
    $repo = [IO.Path]::GetFullPath($RepositoryRoot).TrimEnd('\', '/')
    $paths = @()
    foreach ($field in @('approvalRoot','digestRoot','secretRoot','receiptRoot')) {
        $path = $Scope[$field]
        if (-not [IO.Path]::IsPathFullyQualified($path)) { throw 'Custody path must be absolute' }
        $item = Get-Item -LiteralPath $path -ErrorAction Stop
        if (-not $item.PSIsContainer) { throw 'Custody root must be a directory' }
        for ($part = $item; $null -ne $part; $part = $part.Parent) {
            if ($part.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Custody reparse path forbidden' }
        }
        $actual = [IO.Path]::GetFullPath($item.FullName).TrimEnd('\', '/')
        if ($actual.Equals($repo, [StringComparison]::OrdinalIgnoreCase) -or $actual.StartsWith($repo + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase) -or $repo.StartsWith($actual + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Custody must be outside repository' }
        foreach ($other in $paths) {
            if ($actual.Equals($other, [StringComparison]::OrdinalIgnoreCase) -or $actual.StartsWith($other + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase) -or $other.StartsWith($actual + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Custody roots must be separate' }
        }
        $paths += $actual
    }
}

function Assert-ENewPublication([string]$ApprovalScenario, [string]$DigestScenario, [string]$SecretScenario, [string]$ReceiptScenario, [string]$Phase) {
    $paths = @((Join-Path $ApprovalScenario "$Phase.json"),(Join-Path $DigestScenario "$Phase.sha256"),(Join-Path $ReceiptScenario "$Phase.receipt.json"))
    if ($Phase -ceq 'manifest') { $paths += @((Join-Path $ApprovalScenario 'admin-password.txt'),(Join-Path $SecretScenario 'admin-password.txt')) }
    foreach ($path in $paths) { if (Test-Path -LiteralPath $path) { throw 'Replay or partial publication forbidden' } }
}

function Convert-EContainerInspect([string]$Json) {
    $inspects = ConvertFrom-Json -InputObject $Json -AsHashtable -DateKind String -NoEnumerate -Depth 40
    if ($inspects -isnot [array] -or $inspects.Count -ne 1 -or $inspects[0] -isnot [System.Collections.IDictionary] -or
        $inspects[0].State -isnot [System.Collections.IDictionary] -or $inspects[0].State.Running -cne $true) {
        throw 'Container not running or inspect ambiguous'
    }
    return $inspects[0]
}

function Assert-EFixture($Fixture) {
    Assert-EKeys $Fixture @('sourceReference','sourceVersion','guides','disclaimer','legal','admin') 'fixture'
    if ($Fixture.sourceReference -cne 'F2-BD-01E synthetic fixture' -or $Fixture.sourceVersion -cne '1.0' -or $Fixture.guides -isnot [array] -or $Fixture.guides.Count -ne 7) { throw 'Fixture version or guide count differs' }
    $types = @('INVENTION_PATENT','UTILITY_MODEL','INDUSTRIAL_DESIGN','COPYRIGHT','DISTINCTIVE_SIGN','PLANT_BREEDER_CERTIFICATE','TRADE_SECRET')
    $seen = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach ($guide in $Fixture.guides) {
        Assert-EKeys $guide @('id','type','version','status','description','html','sha256','lastVerifiedAt','activatedAt') 'guide'
        $canonical = "$($guide.type)`n$($guide.description)`n$($guide.html)"
        if ($guide.type -cnotin $types -or -not $seen.Add($guide.type) -or $guide.version -ne 1 -or $guide.status -cne 'ACTIVE' -or
            $guide.description -cne 'Guía ficticia para validación local.' -or $guide.html -cne '<p>Contenido sintético de prueba. No constituye asesoría.</p>' -or
            $guide.sha256 -cne (Get-ESha256 ([Text.Encoding]::UTF8.GetBytes($canonical))) -or
            $guide.lastVerifiedAt -cne '2026-12-18T00:01:00Z' -or $guide.activatedAt -cne '2026-12-18T00:00:00Z' -or
            $guide.id -cnotmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$') { throw 'Approved guide fixture invalid' }
    }
    Assert-EKeys $Fixture.disclaimer @('id','version','title','content','sha256','activatedAt') 'disclaimer'
    if ($Fixture.disclaimer.version -ne 3 -or $Fixture.disclaimer.title -cne 'Aviso ficticio de prueba' -or $Fixture.disclaimer.content -cne 'Resultado orientativo de validación sintética.' -or
        $Fixture.disclaimer.sha256 -cne (Get-ESha256 ([Text.Encoding]::UTF8.GetBytes($Fixture.disclaimer.content))) -or
        $Fixture.disclaimer.activatedAt -cne '2026-12-18T00:00:00Z') { throw 'Approved disclaimer fixture invalid' }
    Assert-EKeys $Fixture.legal @('id','title','html','sha256','effectiveAt','capturedAt') 'legal'
    if ($Fixture.legal.title -cne 'Términos ficticios de prueba' -or $Fixture.legal.html -cne '<p>Documento sintético para validación local.</p>' -or
        $Fixture.legal.sha256 -cne (Get-ESha256 ([Text.Encoding]::UTF8.GetBytes("$($Fixture.legal.title)`n$($Fixture.legal.html)"))) -or
        $Fixture.legal.effectiveAt -cne '2026-12-18T00:00:00Z' -or $Fixture.legal.capturedAt -cne '2026-12-18T00:00:00Z') { throw 'Approved legal fixture invalid' }
    Assert-EKeys $Fixture.admin @('firstName','paternalLastName','maternalLastName','documentType','document','birthDate','gender','email','phone','profession') 'admin'
    if ($Fixture.admin.firstName -cne 'Admin' -or $Fixture.admin.paternalLastName -cne 'Prueba' -or $Fixture.admin.maternalLastName -cne 'Sintetica' -or $Fixture.admin.documentType -cne 'DNI' -or $Fixture.admin.document -cne '99999999' -or $Fixture.admin.birthDate -cne '1990-01-01' -or $Fixture.admin.gender -cne 'F' -or $Fixture.admin.email -cne 'admin.synthetic@example.invalid' -or $Fixture.admin.phone -cne '900000000' -or $Fixture.admin.profession -cne 'Prueba') { throw 'Approved ADMIN fixture invalid' }
}

function Assert-EIndependent($Scope, $Observation, $Proof, [string]$Phase, [string]$Scenario, $Prior) {
    Assert-EKeys $Proof @('containerId','imageId','context','host','hostPort','bindAddress','serverAddress','certificateHost','certificateIp','tlsEnabled','databaseExists','database','oid','controlRole','migratorRole','runtimeRole','historyCount','tableCount','emptyTables','operationalEmpty','bootstrapCount','runtimeConnect') 'independent proof'
    if ($Proof.containerId -cnotmatch '^[0-9a-f]{64}$' -or $Proof.imageId -cne $Scope.imageId -or $Proof.context -cne $Scope.dockerContext -or $Proof.host -cne $Scope.host -or $Proof.hostPort -ne $Scope.port -or $Proof.bindAddress -cne '127.0.0.1' -or $Proof.serverAddress -cnotmatch '^([0-9]{1,3}\.){3}[0-9]{1,3}/32$' -or -not $Proof.certificateHost -or -not $Proof.certificateIp -or -not $Proof.tlsEnabled) { throw 'Independent destination/TLS differs' }
    if ($Proof.controlRole -cne $Scope.roles.control) { throw 'Control role differs' }
    if ($Phase -eq 'target') {
        if ($Observation.host -cne $Scope.host -or $Observation.port -ne $Scope.port -or $Observation.serverAddress -cne $Proof.serverAddress -or $Observation.controlRole -cne $Scope.roles.control -or $Observation.migratorRole -cne $Scope.roles.migrator -or $Observation.runtimeRole -cne $Scope.roles.runtime -or $Proof.databaseExists -or $Proof.database -or $Proof.oid -ne 0 -or $Proof.historyCount -ne 0 -or $Proof.tableCount -ne 0 -or $Proof.migratorRole -or $Proof.runtimeRole) { throw 'Target state differs' }
    } else {
        if ($null -eq $Prior -or $Prior.containerId -cne $Proof.containerId -or $Proof.migratorRole -cne $Scope.roles.migrator -or $Proof.runtimeRole -cne $Scope.roles.runtime -or -not $Proof.databaseExists -or $Observation.database -cne $Prior.database -or $Proof.database -cne $Prior.database -or $Observation.oid -ne $Proof.oid -or $Proof.oid -le 0 -or $Observation.operationId -cne $Prior.operationId -or $Observation.address -cne $Proof.serverAddress -or $Observation.port -ne $Scope.port -or $Proof.historyCount -ne 18 -or $Proof.tableCount -ne 19 -or $Proof.runtimeConnect) { throw 'Provisioned destination differs' }
        if (-not $Proof.operationalEmpty) { throw 'Operational data present before open' }
        if ($Phase -eq 'manifest' -and (-not $Proof.emptyTables -or $Proof.bootstrapCount -ne 0)) { throw 'Pre-bootstrap database not empty' }
        if ($Phase -eq 'open' -and ($Proof.emptyTables -or $Proof.bootstrapCount -ne 6 -or $Observation.manifestSha256 -cne $Prior.manifestSha256)) { throw 'Bootstrap/open state differs' }
    }
}

function New-EDocument($Scope, $Observation, [string]$Phase, [string]$Scenario, $Prior, $Fixture) {
    $operationId = if ($Phase -eq 'target') { [guid]::NewGuid().ToString() } else { $Prior.operationId }
    $database = if ($Phase -eq 'target') { 'd5_' + $Scenario } else { $Prior.database }
    $approvalReference = "$($Scope.approvalId)/$Scenario"
    switch ($Phase) {
        'target' {
            return [ordered]@{ environment='E_ISOLATED'; host=$Scope.host; port=$Scope.port; database=$database; maintenanceDatabase='postgres'; controlRole=$Scope.roles.control; migratorRole=$Scope.roles.migrator; runtimeRole=$Scope.roles.runtime; operationId=$operationId; approvalReference=$approvalReference; expectedServerAddress=$Observation.serverAddress }
        }
        'manifest' {
            Assert-EFixture $Fixture
            return [ordered]@{ operationId=$operationId; environment='E_ISOLATED'; approvalReference=$approvalReference; sourceReference=$Fixture.sourceReference; sourceVersion=$Fixture.sourceVersion; fixture=$true; guides=$Fixture.guides; disclaimer=$Fixture.disclaimer; legal=$Fixture.legal; admin=$Fixture.admin }
        }
        'open' {
            return [ordered]@{ operationId=$operationId; environment='E_ISOLATED'; database=$database; oid=$Observation.oid; address=$Observation.address; port=$Observation.port; runtimeRole=$Scope.roles.runtime; bootstrapManifestSha256=$Prior.manifestSha256; approvalReference="$approvalReference/open" }
        }
    }
}

function Assert-EProvisioningSources($Scope, [string]$RepoRoot) {
    if ($Scope.purpose -ceq 'E_HISTORICAL' -and
        (Get-EGroupedSourcesSha256 $RepoRoot) -cne $Scope.historical.sourcesSha256) {
        throw 'Historical backend sources differ from approved scope'
    }
    if ($Scope.purpose -ceq 'E_GROUPED' -and
        (Get-EGroupedSourcesSha256 $RepoRoot) -cne $Scope.grouped.sourcesSha256) {
        throw 'Grouped backend sources differ from approved scope'
    }
    $sources = @{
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
    foreach ($field in $sources.Keys) {
        $hash = (Get-FileHash -LiteralPath (Join-Path $RepoRoot $sources[$field]) -Algorithm SHA256 -ErrorAction Stop).Hash
        if ($hash.ToLowerInvariant() -cne $Scope[$field]) { throw "Approved provisioning source differs: $($sources[$field])" }
    }
}

Export-ModuleMember -Function Assert-DbFields,Convert-EDbRows,Assert-EProvisioningSources,Assert-EKeys,Get-ESha256,Get-EKnownScenarios,Get-EPilotScenarios,Get-EIdempotencyScenarios,Get-EIdempotencyMethods,Get-EGroupedPlan,Get-EGroupedSourcesSha256,Get-EHistoricalPlan,Assert-EHistoricalResult,Assert-EIdempotencyReport,Assert-ENoCriticalSignal,Get-EPilotTestMethod,Assert-EPilotSurefireSuccess,Invoke-EPilotSequential,Assert-ERunPurpose,Assert-EScope,Assert-EObservation,Assert-ECustody,Assert-ENewPublication,Convert-EContainerInspect,Assert-EFixture,Assert-EIndependent,New-EDocument
