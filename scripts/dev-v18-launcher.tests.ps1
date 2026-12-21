$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$files = @('dev-v18-launcher.ps1','run-backend-dev-ps51.ps1','run-dev-hot-reload-ps51.ps1', (Split-Path $PSCommandPath -Leaf))
foreach ($name in $files) {
    $tokens = $null
    $errors = $null
    $null = [Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot $name), [ref]$tokens, [ref]$errors)
    if ($errors.Count) { throw "PowerShell parse failed: $name" }
}
. (Join-Path $PSScriptRoot 'dev-v18-launcher.ps1')

$script:checks = 0
function Confirm([bool]$Condition, [string]$Label) {
    if (-not $Condition) { throw "Failed: $Label" }
    $script:checks++
}
function Reject([scriptblock]$Action, [string]$Expected) {
    $matched = $false
    try { & $Action | Out-Null } catch { $matched = $_.Exception.Message -like "*$Expected*" }
    Confirm $matched $Expected
}

$fixture = Join-Path ([IO.Path]::GetTempPath()) ('identipat-launcher-' + [Guid]::NewGuid())
$null = New-Item -ItemType Directory -Path (Join-Path $fixture 'postgresql') -Force
$oldOptions = $env:JAVA_TOOL_OPTIONS
$oldJson = $env:SPRING_APPLICATION_JSON
$oldControl = $env:IDENTIPAT_CONTROL_PASSWORD
try {
    $env:JAVA_TOOL_OPTIONS = '-Dspring.profiles.active=prod'
    $env:SPRING_APPLICATION_JSON = '{"spring":{"flyway":{"enabled":true}}}'
    $env:IDENTIPAT_CONTROL_PASSWORD = 'fictional-control'
    $dotenv = Join-Path $fixture 'fixture.env'
    @(
        'DB_URL=jdbc:postgresql://localhost:5433/old'
        'DB_USER=old'
        'DB_PASSWORD=fictional-old'
        'IDENTIPAT_AI_ENABLED=false'
        'ANALYSIS_IMAGE_ENABLED=false'
        'ANALYSIS_IMAGE_RETENTION="11d"'
        'JWT_SECRET=fictional-jwt-value-at-least-32-bytes'
        ('STANDARD_SESSION_PEPPER=' + [Convert]::ToBase64String([byte[]]@(1..32)))
    ) | Set-Content -LiteralPath $dotenv
    $settings = Read-DevSettings $dotenv
    Confirm (-not $settings.ContainsKey('DB_PASSWORD') -and -not $settings.ContainsKey('DB_URL')) 'legacy DB excluded'
    Confirm ($settings.ANALYSIS_IMAGE_ENABLED -eq 'true' -and $settings.ANALYSIS_IMAGE_RETENTION -eq '11d') 'flags and quoting'

    $open = Join-Path $fixture 'open-authorization.json'
    $sha = Join-Path $fixture 'open-authorization.sha256'
    $hmac = Join-Path $fixture 'idempotency-hmac.secret'
    $ca = Join-Path $fixture 'postgresql\root.crt'
    Set-Content -LiteralPath $open -Value '{"fictional":true}'
    Reject { Read-DevPrivateInputs $fixture $repo } 'open-authorization.sha256'
    $fixtureHash = (Get-FileHash -LiteralPath $open).Hash
    Set-Content -LiteralPath $sha -Value 'invalid'
    Set-Content -LiteralPath $hmac -Value 'fictional-hmac-value-at-least-32-bytes'
    Reject { Read-DevPrivateInputs $fixture $repo } 'root.crt'
    @('-----BEGIN CERTIFICATE-----','ZmljdGlvbmFs','-----END CERTIFICATE-----') | Set-Content -LiteralPath $ca
    Reject { Read-DevPrivateInputs $fixture $repo } 'approved digest'
    Set-Content -LiteralPath $sha -Value $fixtureHash
    $private = Read-DevPrivateInputs $fixture $repo
    Confirm ($private.Digest -ceq $fixtureHash.ToLowerInvariant()) 'uppercase approved digest normalized'
    Set-Content -LiteralPath $open -Value '{"fictional":false}'
    Reject { Read-DevPrivateInputs $fixture $repo } 'approved digest'
    Remove-Item -LiteralPath $hmac
    Reject { Read-DevPrivateInputs $fixture $repo } 'idempotency-hmac.secret'

    $runtime = Get-DevRuntimeSettings $settings $private
    Confirm ($runtime.DB_URL -like '*:55434/identipat_dev_v18?sslmode=verify-full*' -and
        $runtime.DB_USER -eq 'identipat_v18_runtime' -and $runtime.SPRING_PROFILES_ACTIVE -eq 'dev') 'fixed V18 runtime'
    $bad = $settings.Clone()
    $bad.JWT_SECRET = ''
    Reject { Get-DevRuntimeSettings $bad $private } 'JWT_SECRET'
    $adc = Join-Path $fixture 'fictional-adc.json'
    Set-Content -LiteralPath $adc -Value '{}'
    $gemini = $settings.Clone()
    $gemini.IDENTIPAT_AI_ENABLED = 'true'
    $gemini.IDENTIPAT_AI_PROVIDER = 'gemini'
    foreach ($key in @('GOOGLE_CLOUD_PROJECT','GOOGLE_CLOUD_LOCATION','GEMINI_MODEL','GEMINI_API_VERSION','GEMINI_TIMEOUT')) {
        $gemini[$key] = 'fixture'
    }
    $gemini.GOOGLE_APPLICATION_CREDENTIALS = $adc
    $geminiRuntime = Get-DevRuntimeSettings $gemini $private
    Confirm ($geminiRuntime.GOOGLE_APPLICATION_CREDENTIALS -eq $adc -and $geminiRuntime.APPDATA -eq $fixture) 'ADC survives APPDATA isolation'

    $info = New-DevProcessInfo 'java.exe' '-jar fixture.jar' $fixture $runtime
    Confirm (-not $info.EnvironmentVariables.ContainsKey('JAVA_TOOL_OPTIONS') -and
        -not $info.EnvironmentVariables.ContainsKey('SPRING_APPLICATION_JSON') -and
        -not $info.EnvironmentVariables.ContainsKey('IDENTIPAT_CONTROL_PASSWORD') -and
        -not $info.EnvironmentVariables.ContainsKey('DB_PASSWORD') -and
        $info.Arguments -eq '-jar fixture.jar') 'runtime child filters inherited overrides and credentials'
    $frontendInfo = New-DevProcessInfo 'npm.cmd' 'start' $fixture @{}
    Confirm ($frontendInfo.EnvironmentVariables['APPDATA'] -eq $env:APPDATA -and
        -not $frontendInfo.EnvironmentVariables.ContainsKey('ANALYSIS_IDEMPOTENCY_HMAC_SECRET') -and
        $env:IDENTIPAT_CONTROL_PASSWORD -eq 'fictional-control' -and $env:JAVA_TOOL_OPTIONS) 'parent and frontend environment isolated'

    $oldJavaHome = $env:JAVA_HOME
    try {
        $script:javaCandidates = @('C:\jdk17\bin\java.exe', 'C:\jdk21\bin\java.exe', 'C:\shim\java.exe')
        function Get-DevApplicationPaths($Name) {
            if ($Name -eq 'java.exe') { return $script:javaCandidates }
            if ($Name -eq 'npm.cmd') { return @($dotenv, $open) }
        }
        function Get-DevJavaInstallation($Executable, [switch]$RequireJdk) {
            if ($Executable -like '*jdk17*') { return }
            if ($Executable -like '*other21*') { return @{ Executable = $Executable; Home = 'C:\other21' } }
            return @{ Executable = 'C:\jdk21\bin\java.exe'; Home = 'C:\jdk21' }
        }
        $env:JAVA_HOME = $null
        Confirm ((Resolve-DevJava -RequireJdk).Executable -eq 'C:\jdk21\bin\java.exe') 'only Java 21 selected and duplicate shim deduplicated'
        $script:javaCandidates += 'C:\other21\bin\java.exe'
        Reject { Resolve-DevJava } 'Multiple Java 21 installations'
        $env:JAVA_HOME = 'C:\other21'
        Confirm ((Resolve-DevJava).Executable -eq 'C:\other21\bin\java.exe') 'valid JAVA_HOME takes priority'
        $env:JAVA_HOME = 'C:\jdk17'
        $script:javaCandidates = @('C:\jdk17\bin\java.exe')
        Reject { Resolve-DevJava -RequireJdk } 'JDK 21 is required'
        Confirm ((Resolve-DevPathApplication 'npm.cmd') -ceq $dotenv) 'npm selects one existing PATH entry'
    } finally { $env:JAVA_HOME = $oldJavaHome }

    function Get-NetTCPConnection { 'occupied fixture' }
    Reject { Assert-DevPortFree 8082 } 'occupied'
    function Get-Command { [pscustomobject]@{ Source='docker.exe' } }
    $oldHost = $env:DOCKER_HOST
    $oldContext = $env:DOCKER_CONTEXT
    try {
        $env:DOCKER_CONTEXT = $null
        $env:DOCKER_HOST = 'tcp://fixture.invalid:2376'
        Reject { Assert-DevDockerEndpoint } 'local Docker Desktop'
        $env:DOCKER_HOST = 'npipe:////./pipe/docker_engine'
        Assert-DevDockerEndpoint
        Confirm $true 'local Docker endpoint'
    } finally {
        $env:DOCKER_HOST = $oldHost
        $env:DOCKER_CONTEXT = $oldContext
    }
    function Assert-DevDockerEndpoint {}
    $script:badPort = $false
    $script:pg16Id = 'sha256:' + ('a' * 64)
    function docker {
        if (($args -join ' ') -cne 'image inspect --format [{{json .Id}},{{json .Config.Env}}] postgres:16') {
            throw 'Unexpected Docker image metadata arguments'
        }
        $global:LASTEXITCODE = $script:inspectExit
        $script:inspectOutput
    }
    $script:inspectExit = 0
    $script:inspectOutput = '["{0}",["PG_MAJOR=16","PG_VERSION=16.15-1.pgdg13+2","FIXTURE=private-value"]]' -f $script:pg16Id
    Confirm ((Get-DevImageMetadata 'postgres:16') -ceq "$script:pg16Id|16") 'JSON metadata returns only the image ID and PostgreSQL major'
    $savedMetadata = $script:inspectOutput
    foreach ($invalid in @(
        'not JSON',
        "[$savedMetadata]",
        '["invalid-id",["PG_MAJOR=16","PG_VERSION=16.15"]]',
        ('["{0}",null]' -f $script:pg16Id),
        ('["{0}",["PG_MAJOR=16"]]' -f $script:pg16Id),
        ('["{0}",["PG_MAJOR=16","PG_VERSION=17.1"]]' -f $script:pg16Id),
        ('["{0}",["PG_MAJOR=16","PG_MAJOR=16","PG_VERSION=16.15"]]' -f $script:pg16Id),
        ('["{0}",["PG_MAJOR=16","PG_VERSION=16.15","pg_version=17.1"]]' -f $script:pg16Id),
        ('["{0}",["PG_MAJOR=16","PG_VERSION=16.15",22]]' -f $script:pg16Id)
    )) {
        $script:inspectOutput = $invalid
        Confirm ($null -eq (Get-DevImageMetadata 'postgres:16')) 'reject invalid or ambiguous image metadata'
    }
    $script:inspectOutput = @($savedMetadata, $savedMetadata)
    Confirm ($null -eq (Get-DevImageMetadata 'postgres:16')) 'reject multiple image responses'
    $script:inspectOutput = $savedMetadata
    $script:inspectExit = 1
    Confirm ($null -eq (Get-DevImageMetadata 'postgres:16')) 'reject metadata from failed inspect'
    Remove-Item Function:\docker
    $script:otherId = 'sha256:' + ('b' * 64)
    $script:repoDigest = 'postgres@sha256:' + ('c' * 64)
    $script:reportedReference = 'postgres:16'
    $script:effectiveId = $script:pg16Id
    $script:localTagId = $script:pg16Id
    $script:digestId = $script:pg16Id
    function Get-DevImageMetadata($Reference) {
        switch ($Reference) {
            $script:pg16Id { "$script:pg16Id|16" }
            $script:otherId { "$script:otherId|" }
            'postgres:16' { if ($script:localTagId) { "$script:localTagId|16" } }
            $script:repoDigest { "$script:digestId|16" }
            default { throw 'Unexpected image inspection reference' }
        }
    }
    function Get-DevDockerMetadata($Template) {
        switch -Wildcard ($Template) {
            '*State.Running*' { "/identipat_dev_v18_pg|true|$script:reportedReference|$script:effectiveId" }
            '*NetworkSettings.Networks*' { '{"identipat_dev_v18_net":{"IPAddress":"172.30.84.10","IPPrefixLen":24}}' }
            '*PortBindings*' {
                if ($script:badPort) { '{"5432/tcp":[{"HostIp":"127.0.0.1","HostPort":"55434"}]}' }
                else { '{"55434/tcp":[{"HostIp":"127.0.0.1","HostPort":"55434"}]}' }
            }
            '*NetworkSettings.Ports*' { '{"55434/tcp":[{"HostIp":"127.0.0.1","HostPort":"55434"}]}' }
            '*Mounts*' { @('volume identipat_dev_v18_data /var/lib/postgresql/data true','volume identipat_dev_v18_tls /cert false') }
            default { throw 'Unexpected Docker arguments' }
        }
    }
    Assert-DevDatabase
    Confirm $true 'PostgreSQL 16 tag and expected topology accepted'
    $script:reportedReference = $script:pg16Id
    Assert-DevDatabase
    Confirm $true 'matching SHA-256 ID and PostgreSQL 16 tag accepted'
    $script:reportedReference = $script:pg16Id.Substring(7)
    Assert-DevDatabase
    Confirm $true 'bare full SHA-256 image ID accepted'
    $script:reportedReference = $script:otherId
    Reject { Assert-DevDatabase } 'does not match the effective'
    $script:effectiveId = $script:otherId
    Reject { Assert-DevDatabase } 'effective DEV image must be PostgreSQL 16'
    $script:effectiveId = $script:pg16Id
    $script:reportedReference = $script:repoDigest
    Assert-DevDatabase
    Confirm $true 'PostgreSQL repository digest resolves to the effective ID'
    $script:digestId = $script:otherId
    Reject { Assert-DevDatabase } 'repository digest does not resolve'
    $script:reportedReference = 'other:16'
    Reject { Assert-DevDatabase } 'neither a PostgreSQL 16 tag'
    $script:reportedReference = $script:pg16Id
    $script:localTagId = $script:otherId
    Reject { Assert-DevDatabase $fixture } 'independently approved'
    $imageApproval = Join-Path $fixture 'postgres-image.id'
    Set-Content -LiteralPath $imageApproval -Value $script:otherId
    Reject { Assert-DevDatabase $fixture } 'independently approved'
    Set-Content -LiteralPath $imageApproval -Value $script:pg16Id
    Assert-DevDatabase $fixture
    Confirm $true 'independent approval accepted when the local tag moved'
    $script:localTagId = $null
    Assert-DevDatabase $fixture
    Confirm $true 'independent approval accepted when the local tag is absent'
    $script:localTagId = $script:pg16Id
    $script:badPort = $true
    Reject { Assert-DevDatabase } 'topology differs'
    function Assert-DevPortFree([int]$Port) { Confirm ($Port -eq 8090) 'only preprocessing port checked' }
    function Resolve-DevPathApplication { 'docker.exe' }
    $script:healthy = $false
    function Test-DevHealth { $script:healthy }
    function Wait-DevHealth {}
    $script:composeRuns = 0
    function Invoke-DevProcess($Info) {
        Confirm ($Info.Arguments -eq 'compose -p identipat-ia -f docker-compose.yml up -d --build --no-deps preprocessing') 'Compose preprocessing only'
        Confirm (-not $Info.EnvironmentVariables.ContainsKey('DB_PASSWORD') -and
            $Info.EnvironmentVariables['COMPOSE_DISABLE_ENV_FILE'] -eq '1') 'Compose isolation'
        $script:composeRuns++
    }
    Start-DevPreprocessing $repo $runtime
    $script:healthy = $true
    Start-DevPreprocessing $repo $runtime
    Confirm ($script:composeRuns -eq 1) 'healthy preprocessing reused'
    function Invoke-DevProcess { throw 'fixture external failure' }
    $script:healthy = $false
    Reject { Start-DevPreprocessing $repo $runtime } 'fixture external failure'

    Reject { Assert-DevJar (Join-Path $fixture 'missing.jar') } 'without -SkipBuild'
    function Read-DevSettings { $settings }
    function Read-DevPrivateInputs { $private }
    function Get-DevRuntimeSettings { $runtime }
    function Assert-DevPortFree {}
    function Assert-DevDatabase { $script:infraChecked = $true }
    function Resolve-DevJava([switch]$RequireJdk) {
        Confirm ($RequireJdk -eq $script:expectBuild) 'JDK required only in build mode'
        @{ Executable = 'java.exe'; Home = 'C:\jdk21' }
    }
    function Resolve-DevPathApplication {
        if (-not $script:expectBuild -and -not $script:expectHotReload) { throw 'Unexpected npm lookup' }
        'npm.cmd'
    }
    function Assert-DevJar($Path, [switch]$RequireAngular) {
        Confirm ($RequireAngular -eq (-not $script:expectHotReload)) 'integrated reuse requires bundled Angular'
        $script:jarChecked = $true
    }
    function Read-Host([string]$Prompt, [switch]$AsSecureString) {
        Confirm ($AsSecureString -and $script:infraChecked) 'masked prompt after infrastructure checks'
        $script:prompted = $true
        ConvertTo-SecureString 'fictional-runtime' -AsPlainText -Force
    }
    function Start-DevPreprocessing { Confirm $script:prompted 'prompt before startup work' }
    function Invoke-DevProcess {
        Confirm ($script:expectBuild -and $script:prompted) 'build commands run only after masked prompt'
        throw 'fixture reached build'
    }
    function New-DevProcessInfo($File, $Arguments, $Directory, $ChildEnvironment) {
        if ($File -eq 'java.exe') {
            Confirm ($script:jarChecked -and $script:prompted) 'reuse checks JAR and password before Java'
            throw 'fixture reached Java'
        }
        if ($Arguments -like '*mvnw.cmd*') {
            Confirm ($ChildEnvironment.MAVEN_USER_HOME -eq $env:MAVEN_USER_HOME) 'launcher forwards custom Maven Wrapper cache'
        }
        return @{}
    }
    $script:expectBuild = $true
    $script:expectHotReload = $false
    Reject { Invoke-DevLauncher $repo } 'fixture reached build'
    $originalMavenHome = $env:MAVEN_USER_HOME
    try {
        $env:MAVEN_USER_HOME = Join-Path $fixture 'custom wrapper cache'
        $script:expectHotReload = $true
        Reject { Invoke-DevLauncher $repo -HotReload } 'fixture reached build'
    } finally { $env:MAVEN_USER_HOME = $originalMavenHome }
    $script:expectBuild = $false
    foreach ($hot in @($false, $true)) {
        $script:expectHotReload = $hot
        $script:infraChecked = $script:jarChecked = $script:prompted = $false
        Reject { Invoke-DevLauncher $repo -SkipBuild -HotReload:$hot } 'fixture reached Java'
    }
} finally {
    $env:JAVA_TOOL_OPTIONS = $oldOptions
    $env:SPRING_APPLICATION_JSON = $oldJson
    $env:IDENTIPAT_CONTROL_PASSWORD = $oldControl
    foreach ($name in @('fixture.env','fictional-adc.json','open-authorization.json','open-authorization.sha256','postgres-image.id','idempotency-hmac.secret','postgresql\root.crt')) {
        [IO.File]::Delete((Join-Path $fixture $name))
    }
    [IO.Directory]::Delete((Join-Path $fixture 'postgresql'))
    [IO.Directory]::Delete($fixture)
}
Write-Output "PowerShell $($PSVersionTable.PSVersion): 4 scripts parsed, $script:checks checks passed."
