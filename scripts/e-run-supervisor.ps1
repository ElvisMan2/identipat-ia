param(
    [Parameter(Mandatory)][string]$ScopePath,
    [Parameter(Mandatory)][string]$ApprovedScopeSha256,
    [Parameter(Mandatory)][string]$ApprovalId,
    [Parameter(Mandatory)][string]$FixturePath
)

$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\', '/')
$scopeBytes = [IO.File]::ReadAllBytes($ScopePath)
if ((Get-ESha256 $scopeBytes) -cne $ApprovedScopeSha256) { throw 'Approved scope digest differs' }
$scope = [Text.Encoding]::UTF8.GetString($scopeBytes) | ConvertFrom-Json -AsHashtable -DateKind String -Depth 30
Assert-EScope $scope $ApprovedScopeSha256 $ApprovalId ([datetimeoffset]::UtcNow)
Assert-ECustody $scope $repo
Assert-EProvisioningSources $scope $repo
if ($scope.purpose -ceq 'E_INTEGRAL' -and
    ($scope.scenarios.Count -ne (Get-EKnownScenarios).Count -or $scope.maxV18 -ne 152 -or $scope.maxV17 -ne 10)) {
    throw 'The integral runner requires the full approved inventory'
}
$runner = if ($scope.purpose -ceq 'FLYWAY_LOCK_PILOT') { 'e-maven-lock-pilot.ps1' } else { 'e-maven-combined.ps1' }
if ($scope.purpose -ceq 'FLYWAY_LOCK_PILOT' -and
    (Get-FileHash -LiteralPath (Join-Path $PSScriptRoot $runner) -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.pilotRunnerSha256) { throw 'Pilot runner differs' }
if ($scope.purpose -ceq 'FLYWAY_LOCK_PILOT' -and
    (Get-FileHash -LiteralPath (Join-Path $repo 'backend/src/test/java/com/mnk/identipatia/provisioning/e/FlywayLockPilotIT.java') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.pilotTestSha256) { throw 'Pilot source differs' }
$dockerCli = (Get-Command docker -ErrorAction Stop).Source
if ($dockerCli -cne $scope.dockerCliPath -or (Get-FileHash -LiteralPath $dockerCli -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.dockerCliSha256) { throw 'Docker CLI differs' }
if ((Get-FileHash -LiteralPath $PSCommandPath -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.supervisorSha256 -or
    (Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-maven-combined.ps1') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.mavenRunnerSha256 -or
    (Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-broker.ps1') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.brokerCliSha256 -or
    (Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.brokerCoreSha256) { throw 'Approved E tool bytes changed' }
if ((Get-FileHash -LiteralPath $FixturePath -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.fixtureSha256) { throw 'Fixture differs' }
if ((& git -C $repo rev-parse HEAD).Trim() -cne $scope.commit) { throw 'Commit differs' }
if ($env:DOCKER_HOST -or $env:DOCKER_CONTEXT -or $env:TESTCONTAINERS_HOST_OVERRIDE) { throw 'Docker override forbidden' }
if ((& docker context show).Trim() -cne $scope.dockerContext) { throw 'Docker context differs' }
$image = (& docker image inspect postgres:16 --format '{{.Id}}').Trim()
if ($LASTEXITCODE -ne 0 -or $image -cne $scope.imageId) { throw 'Local PG16 image differs' }
if ($scope.purpose -ceq 'E_HISTORICAL') {
    if (@(Get-ChildItem Env: | Where-Object Name -match '^(DB_|SPRING_|IDENTIPAT_E_|DOCKER_|TESTCONTAINERS_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|MAVEN_OPTS$|MAVEN_ARGS$)').Count) { throw 'Historical run inherits overrides' }
    $endpoint = (& docker context inspect $scope.dockerContext --format '{{.Endpoints.docker.Host}}').Trim()
    if ($LASTEXITCODE -ne 0 -or $endpoint -cne 'npipe:////./pipe/dockerDesktopLinuxEngine') { throw 'Historical Docker endpoint differs' }
    if (@(& docker ps --filter "publish=$($scope.port)" --format '{{.ID}}').Count -or $LASTEXITCODE -ne 0) { throw 'Historical port unavailable' }
    $probe = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,$scope.port)
    $probe.ExclusiveAddressUse = $true
    try { $probe.Start() } finally { $probe.Stop() }
}
foreach ($entry in $scope.scenarios) {
    if (-not (Test-Path -LiteralPath (Join-Path $scope.approvalRoot $entry.name) -PathType Container) -or
        -not (Test-Path -LiteralPath (Join-Path $scope.digestRoot $entry.name) -PathType Container)) { throw 'Scenario custody missing' }
}
$evidence = Join-Path (Split-Path -Parent $scope.approvalRoot) 'evidence'
if (-not (Test-Path -LiteralPath $evidence -PathType Container)) { throw 'Evidence custody missing' }
$stdout = Join-Path $evidence 'maven.stdout.private.log'
$stderr = Join-Path $evidence 'maven.stderr.private.log'
$brokerLog = Join-Path $evidence 'broker.private.log'
foreach ($path in @($stdout,$stderr,$brokerLog)) { if (Test-Path -LiteralPath $path) { throw 'Evidence path already exists' } }
[IO.File]::WriteAllText($brokerLog,'')

$env:IDENTIPAT_E_PORT = [string]$scope.port
$env:IDENTIPAT_E_APPROVAL_DIR = $scope.approvalRoot
$env:IDENTIPAT_E_DIGEST_DIR = $scope.digestRoot
$env:IDENTIPAT_E_EXPIRES_UTC = $scope.expiresUtc
if ($scope.purpose -ceq 'FLYWAY_LOCK_PILOT') { $env:IDENTIPAT_E_PILOT_EVIDENCE = (Join-Path $evidence 'connections.private.jsonl') }
$env:DOCKER_CONTEXT = $null
$env:DOCKER_HOST = $null
$env:TESTCONTAINERS_HOST_OVERRIDE = $null

if ($scope.purpose -ceq 'FLYWAY_LOCK_PILOT') {
    $pilotDeadline = [datetime]::UtcNow.AddMinutes(35)
    $pilotRuntime = @{ process=$null }
    $pilotAction = {
        param([string]$scenario)
        $pilotStdout = Join-Path $evidence "$scenario.maven.stdout.private.log"
        $pilotStderr = Join-Path $evidence "$scenario.maven.stderr.private.log"
        foreach ($path in @($pilotStdout,$pilotStderr)) {
            if (Test-Path -LiteralPath $path) { throw "Pilot evidence path already exists for $scenario" }
        }
        $scenarioStarted = [datetime]::UtcNow
        $process = Start-Process -FilePath (Join-Path $PSHOME 'pwsh.exe') `
            -ArgumentList @('-NoProfile','-File',(Join-Path $PSScriptRoot $runner),'-Scenario',$scenario) `
            -WindowStyle Hidden -RedirectStandardOutput $pilotStdout -RedirectStandardError $pilotStderr -PassThru
        $pilotRuntime.process = $process
        try {
            while ($true) {
                if ([datetime]::UtcNow -ge $pilotDeadline) { throw 'Pilot deadline exceeded' }
                $process.Refresh()
                $scenarioFailure = $false
                foreach ($log in @($pilotStdout,$pilotStderr)) {
                    if (Test-Path -LiteralPath $log) {
                        $tail = @(Get-Content -LiteralPath $log -Tail 120 -ErrorAction SilentlyContinue)
                        if (@($tail | Where-Object { $_ -match '<<< (FAILURE|ERROR)!|Failures:\s*[1-9][0-9]*|Errors:\s*[1-9][0-9]*|PILOT_SCENARIO_FAILED=' }).Count -gt 0) { $scenarioFailure=$true }
                    }
                }
                $reportPath = Join-Path $repo 'backend/target/surefire-reports/TEST-com.mnk.identipatia.provisioning.e.FlywayLockPilotIT.xml'
                if (Test-Path -LiteralPath $reportPath -PathType Leaf) {
                    $report = Get-Item -LiteralPath $reportPath
                    if ($report.LastWriteTimeUtc -ge $scenarioStarted) {
                        try {
                            [xml]$xml = Get-Content -LiteralPath $reportPath -Raw
                            if ([int]$xml.testsuite.failures -gt 0 -or [int]$xml.testsuite.errors -gt 0) { $scenarioFailure=$true }
                        } catch { }
                    }
                }
                if ($scenarioFailure) {
                    & taskkill.exe /PID $process.Id /T /F *> $null
                    throw "Surefire reported an unexpected failure for $scenario; later pilot scenarios are prohibited"
                }
                if ($process.HasExited) { break }

                $observation = Join-Path (Join-Path $scope.approvalRoot $scenario) '01-target-observation.json'
                $digest = Join-Path (Join-Path $scope.digestRoot $scenario) 'target.sha256'
                if ((Test-Path -LiteralPath $observation -PathType Leaf) -and -not (Test-Path -LiteralPath $digest)) {
                    $first = (Get-FileHash -LiteralPath $observation -Algorithm SHA256).Hash
                    Start-Sleep -Milliseconds 150
                    $second = (Get-FileHash -LiteralPath $observation -Algorithm SHA256).Hash
                    if ($first -ceq $second) {
                        $process.Refresh()
                        if (-not $process.HasExited) {
                            $brokerOutput = @(& (Join-Path $PSHOME 'pwsh.exe') -NoProfile -File (Join-Path $PSScriptRoot 'e-broker.ps1') `
                                -ScopePath $ScopePath -ApprovedScopeSha256 $ApprovedScopeSha256 -ApprovalId $ApprovalId `
                                -FixturePath $FixturePath -Phase target -Scenario $scenario 2>&1)
                            $brokerExit = $LASTEXITCODE
                            [IO.File]::AppendAllText($brokerLog,(([datetimeoffset]::UtcNow.ToString('O')) + " $scenario/target exit=$brokerExit`n" + ($brokerOutput -join "`n") + "`n"))
                            if ($brokerExit -ne 0) { throw "Broker rejected target for $scenario; sequence stopped" }
                        }
                    }
                }
                Start-Sleep -Milliseconds 300
            }
            if ($process.ExitCode -ne 0) { throw "P01–P04 runner for $scenario exited $($process.ExitCode); sequence stopped" }
            if (-not (Test-Path -LiteralPath $reportPath -PathType Leaf)) { throw "Surefire report missing for $scenario" }
            [xml]$finalReport = Get-Content -LiteralPath $reportPath -Raw
            try { $null = Assert-EPilotSurefireSuccess $finalReport $scenario }
            catch { throw "Surefire did not prove a clean, single-method pass for $scenario; later scenarios are prohibited: $($_.Exception.Message)" }
            if ($report.LastWriteTimeUtc -lt $scenarioStarted) {
                throw "Surefire report is stale for $scenario; later scenarios are prohibited"
            }
            $archivedReport = Join-Path $evidence "$scenario.surefire.xml"
            if (Test-Path -LiteralPath $archivedReport) { throw "Surefire evidence already exists for $scenario" }
            Copy-Item -LiteralPath $reportPath -Destination $archivedReport -ErrorAction Stop
            [IO.File]::AppendAllText($stdout,(Get-Content -LiteralPath $pilotStdout -Raw))
            [IO.File]::AppendAllText($stderr,(Get-Content -LiteralPath $pilotStderr -Raw))
            [IO.File]::AppendAllText($stdout,"SUPERVISOR_SCENARIO_PASSED=$scenario`n")
            return [int]0
        } catch {
            $process.Refresh()
            if (-not $process.HasExited) { & taskkill.exe /PID $process.Id /T /F *> $null }
            throw
        } finally {
            $pilotRuntime.process = $null
        }
    }

    try {
        $completedPilot = Invoke-EPilotSequential -Action $pilotAction
        Write-Output "Pilot completed in strict order: $($completedPilot -join ',')"
        exit 0
    } catch {
        if ($null -ne $pilotRuntime.process) {
            $pilotRuntime.process.Refresh()
            if (-not $pilotRuntime.process.HasExited) { & taskkill.exe /PID $pilotRuntime.process.Id /T /F *> $null }
        }
        Write-Error ('E pilot supervisor stopped fail-fast: ' + $_.Exception.Message)
        exit 1
    }
}

$maven = $null
$stopped = $false
try {
    $expires = [datetimeoffset]::Parse($scope.expiresUtc)
    $started = [datetime]::UtcNow
    $maven = Start-Process -FilePath (Join-Path $PSHOME 'pwsh.exe') -ArgumentList @('-NoProfile','-File',(Join-Path $PSScriptRoot $runner),'-Purpose',$scope.purpose) -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
    $logOffsets = @{}
    while ($true) {
        if ([datetimeoffset]::UtcNow -ge $expires) { throw 'Approved scope expired' }
        $maven.Refresh()
        Assert-ENoCriticalSignal @($stdout,$stderr) $logOffsets
        if ($maven.HasExited) { break }
        foreach ($entry in $scope.scenarios) {
            $scenario = $entry.name
            $phases = if ($entry.kind -cin @('V17','PILOT','HISTORICAL')) { @('target') } else { @('target','manifest','open') }
            foreach ($phase in $phases) {
                $observation = Join-Path (Join-Path $scope.approvalRoot $scenario) (@{target='01-target-observation.json';manifest='02-provisioned-observation.json';open='03-open-observation.json'}[$phase])
                $digest = Join-Path (Join-Path $scope.digestRoot $scenario) "$phase.sha256"
                if (-not (Test-Path -LiteralPath $observation -PathType Leaf) -or (Test-Path -LiteralPath $digest)) { continue }
                if ($phase -eq 'manifest' -and -not (Test-Path -LiteralPath (Join-Path (Join-Path $scope.receiptRoot $scenario) 'target.receipt.json'))) { throw 'Manifest phase without target receipt' }
                if ($phase -eq 'open' -and -not (Test-Path -LiteralPath (Join-Path (Join-Path $scope.receiptRoot $scenario) 'manifest.receipt.json'))) { throw 'Open phase without manifest receipt' }
                $first = (Get-FileHash -LiteralPath $observation -Algorithm SHA256).Hash
                Start-Sleep -Milliseconds 150
                $second = (Get-FileHash -LiteralPath $observation -Algorithm SHA256).Hash
                if ($first -cne $second) { continue }
                $maven.Refresh()
                if ($maven.HasExited) { break }
                if ([datetimeoffset]::UtcNow -ge $expires) { throw 'Approved scope expired' }
                Assert-ENoCriticalSignal @($stdout,$stderr) $logOffsets
                $output = @(& (Join-Path $PSHOME 'pwsh.exe') -NoProfile -File (Join-Path $PSScriptRoot 'e-broker.ps1') -ScopePath $ScopePath -ApprovedScopeSha256 $ApprovedScopeSha256 -ApprovalId $ApprovalId -FixturePath $FixturePath -Phase $phase -Scenario $scenario 2>&1)
                $code = $LASTEXITCODE
                [IO.File]::AppendAllText($brokerLog,(([datetimeoffset]::UtcNow.ToString('O')) + " $scenario/$phase exit=$code`n" + ($output -join "`n") + "`n"))
                if ($code -ne 0) { throw 'Broker rejected observation; run stopped' }
            }
        }
        Start-Sleep -Milliseconds 500
    }
    if ($scope.purpose -ceq 'E_INCREMENTAL') {
        $reportName = 'TEST-com.mnk.identipatia.analysis.service.AnalysisIdempotencyServiceIntegrationTest.xml'
        $report = Get-Item -LiteralPath (Join-Path $repo "backend/target/surefire-reports/$reportName")
        if ($report.LastWriteTimeUtc -lt $started) { throw 'Incremental Surefire report is stale' }
        $archive = Join-Path $evidence $reportName
        if (Test-Path -LiteralPath $archive) { throw 'Incremental Surefire custody already occupied' }
        Copy-Item -LiteralPath $report.FullName -Destination $archive
        if ($maven.ExitCode -eq 0) {
            $document = [System.Xml.XmlDocument]::new()
            try { $document.Load($archive) } catch { throw 'Incremental Surefire report is invalid XML' }
            Assert-EIdempotencyReport $document
        }
    }
    if ($maven.ExitCode -ne 0) { throw "Maven exited with code $($maven.ExitCode); reconcile case-level evidence" }
    if ($scope.purpose -cin @('E_GROUPED','E_HISTORICAL')) { Assert-EProvisioningSources $scope $repo }
    if ($scope.purpose -ceq 'E_HISTORICAL') {
        $containers = @(& docker ps -a --no-trunc --format '{{.ID}}')
        if ($LASTEXITCODE -ne 0) { throw 'Historical cleanup could not be verified' }
        $seenContainers = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach ($entry in $scope.scenarios) {
            $scenario = $entry.name
            $receiptPath = Join-Path $scope.receiptRoot "$scenario/target.receipt.json"
            $resultPath = Join-Path $scope.approvalRoot "$scenario/historical-result.json"
            $receipt = Get-Content -LiteralPath $receiptPath -Raw | ConvertFrom-Json -AsHashtable
            $result = Get-Content -LiteralPath $resultPath -Raw | ConvertFrom-Json -AsHashtable
            Assert-EHistoricalResult $scope $scenario $receipt $result
            if (-not $seenContainers.Add($result.containerId) -or $result.containerId -cin $containers) {
                throw 'Historical destination was reused or still exists'
            }
            $targetPath = Join-Path $scope.approvalRoot "$scenario/target.json"
            $observationPath = Join-Path $scope.approvalRoot "$scenario/01-target-observation.json"
            $digestPath = Join-Path $scope.digestRoot "$scenario/target.sha256"
            if ((Get-FileHash -LiteralPath $targetPath).Hash.ToLowerInvariant() -cne $receipt.documentSha256 -or
                (Get-FileHash -LiteralPath $observationPath).Hash.ToLowerInvariant() -cne $receipt.observationSha256 -or
                (Get-Content -LiteralPath $digestPath -Raw).Trim() -cne $receipt.documentSha256) {
                throw 'Historical receipt hashes differ'
            }
            Copy-Item -LiteralPath $resultPath -Destination (Join-Path $evidence "$scenario.json")
        }
        foreach ($filter in ($scope.historical.selector -split ',')) {
            $class,$method = $filter -split '#',2
            $reports = @(Get-ChildItem -LiteralPath (Join-Path $repo 'backend/target/surefire-reports') -Filter "TEST-*.$class.xml" -File |
                Where-Object LastWriteTimeUtc -ge $started)
            if ($reports.Count -ne 1) { throw 'Historical Surefire XML missing or ambiguous' }
            $xml = [System.Xml.XmlDocument]::new()
            $xml.Load($reports[0].FullName)
            $suite = $xml.DocumentElement
            $cases = @($suite.SelectNodes('testcase'))
            if ($cases.Count -ne 1 -or $cases[0].GetAttribute('name') -cne $method -or
                $null -ne $cases[0].SelectSingleNode('failure|error|skipped') -or
                $suite.GetAttribute('tests') -cne '1' -or $suite.GetAttribute('failures') -cne '0' -or
                $suite.GetAttribute('errors') -cne '0' -or $suite.GetAttribute('skipped') -cne '0') {
                throw 'Historical Surefire result differs'
            }
            Copy-Item -LiteralPath $reports[0].FullName -Destination $evidence
        }
        if (@(& docker ps --filter "publish=$($scope.port)" --format '{{.ID}}').Count -or $LASTEXITCODE -ne 0) { throw 'Historical port still published' }
        Write-Output 'Five historical cases, target receipts and cleanup reconciled.'
    }
    Write-Output 'Combined E run completed; reconcile fresh Surefire XML and receipts before declaring any criterion met.'
} catch {
    if ($null -ne $maven) {
        $maven.Refresh()
        if (-not $maven.HasExited) {
            & taskkill.exe /PID $maven.Id /T /F *> $null
            $stopped = $true
        }
    }
    Write-Error ('E supervisor stopped: ' + $_.Exception.Message)
    exit 1
} finally {
    if ($stopped) { Write-Output 'Only the supervised Maven process tree was stopped; inspect and remove only its verified container.' }
}
