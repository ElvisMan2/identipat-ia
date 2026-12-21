# Shared by the two Windows PowerShell 5.1 launchers.
$DevFunctionalNames = @(
    'ANALYSIS_ADMISSION_ENABLED'
    'ANALYSIS_ADMISSION_RESERVATION_SAFETY_MARGIN'
    'ANALYSIS_ADMISSION_RESERVATION_TTL'
    'ANALYSIS_ADMISSION_RETRY_AFTER'
    'ANALYSIS_AI_MAX_OUTPUT_TOKENS'
    'ANALYSIS_AUDIO_MAX_DURATION_SECONDS'
    'ANALYSIS_AUDIO_MAX_FILE_SIZE_BYTES'
    'ANALYSIS_AUDIO_MAX_PREPROCESSING'
    'ANALYSIS_GLOBAL_MAX_ACTIVE'
    'ANALYSIS_IDEMPOTENCY_CLAIM_TTL'
    'ANALYSIS_IDEMPOTENCY_IN_PROGRESS_RETRY_AFTER'
    'ANALYSIS_IDEMPOTENCY_MAX_KEY_LENGTH'
    'ANALYSIS_IDEMPOTENCY_REQUIRED'
    'ANALYSIS_IDEMPOTENCY_RETENTION'
    'ANALYSIS_IMAGE_CLEANUP_INTERVAL'
    'ANALYSIS_IMAGE_ENABLED'
    'ANALYSIS_IMAGE_MAX_FILE_SIZE_BYTES'
    'ANALYSIS_IMAGE_MAX_PIXELS'
    'ANALYSIS_IMAGE_RETENTION'
    'ANALYSIS_LEASE_DURATION'
    'ANALYSIS_MAX_ATTEMPTS'
    'ANALYSIS_MULTIPART_MAX_REQUEST_SIZE'
    'ANALYSIS_PDF_CLEANUP_INTERVAL'
    'ANALYSIS_PDF_MAX_FILE_SIZE_BYTES'
    'ANALYSIS_PDF_MAX_PAGES'
    'ANALYSIS_PDF_RETENTION'
    'ANALYSIS_POLL_INTERVAL'
    'ANALYSIS_RETRY_DELAY'
    'ANALYSIS_STANDARD_AUDIO_MAX_PER_24H'
    'ANALYSIS_STANDARD_MAX_ACTIVE'
    'ANALYSIS_STANDARD_MAX_PER_24H'
    'ANALYSIS_STANDARD_MAX_PER_HOUR'
    'ANALYSIS_TEXT_MAX_LENGTH'
    'ANALYSIS_TEXT_MIN_LENGTH'
    'ANALYSIS_WORKER_ENABLED'
    'ANALYSIS_WORKER_QUEUE_CAPACITY'
    'ANALYSIS_WORKER_THREADS'
    'APP_TIME_ZONE'
    'CLOUDSDK_CONFIG'
    'CORS_ALLOWED_ORIGINS'
    'GEMINI_API_VERSION'
    'GEMINI_MODEL'
    'GEMINI_TIMEOUT'
    'GOOGLE_APPLICATION_CREDENTIALS'
    'GOOGLE_CLOUD_LOCATION'
    'GOOGLE_CLOUD_PROJECT'
    'IDENTIPAT_AI_ENABLED'
    'IDENTIPAT_AI_PROVIDER'
    'JWT_EXPIRATION_MS'
    'JWT_SECRET'
    'OPENAI_API_KEY'
    'OPENAI_MODEL'
    'OPENAI_TIMEOUT'
    'PREPROCESSING_AUDIO_COMPUTE_TYPE'
    'PREPROCESSING_AUDIO_DEVICE'
    'PREPROCESSING_AUDIO_LANGUAGE'
    'PREPROCESSING_AUDIO_MAX_DURATION_SECONDS'
    'PREPROCESSING_AUDIO_MAX_FILE_SIZE_BYTES'
    'PREPROCESSING_AUDIO_MODEL'
    'PREPROCESSING_AUDIO_MODEL_CACHE_DIR'
    'PREPROCESSING_AUDIO_READY_TIMEOUT_SECONDS'
    'PREPROCESSING_AUDIO_TIMEOUT'
    'PREPROCESSING_ENV'
    'PREPROCESSING_HF_HOME'
    'PREPROCESSING_HOST'
    'PREPROCESSING_IMAGE_TIMEOUT'
    'PREPROCESSING_LOG_LEVEL'
    'PREPROCESSING_PDF_MAX_FILE_SIZE_BYTES'
    'PREPROCESSING_PDF_MAX_PAGES'
    'PREPROCESSING_PDF_TIMEOUT'
    'PREPROCESSING_PORT'
    'PREPROCESSING_SERVICE_BASE_URL'
    'PREPROCESSING_SERVICE_CONNECT_TIMEOUT'
    'STANDARD_SESSION_ABSOLUTE_TIMEOUT'
    'STANDARD_SESSION_COOKIE_SECURE'
    'STANDARD_SESSION_INACTIVITY_TIMEOUT'
    'STANDARD_SESSION_PEPPER'
)

function Read-DevSettings([string]$Path) {
    $settings = @{}
    foreach ($name in $DevFunctionalNames) {
        $value = [Environment]::GetEnvironmentVariable($name)
        if ($null -ne $value) { $settings[$name] = $value }
    }
    $lineNumber = 0
    foreach ($line in [IO.File]::ReadLines($Path)) {
        $lineNumber++
        if ([string]::IsNullOrWhiteSpace($line) -or $line.TrimStart().StartsWith('#')) { continue }
        $split = $line.IndexOf('=')
        if ($split -lt 1) { throw "Invalid .env entry on line $lineNumber." }
        $name = $line.Substring(0, $split).Trim()
        if (-not $name) { throw "Missing .env variable name on line $lineNumber." }
        if ($name -notin $DevFunctionalNames) { continue }
        $value = $line.Substring($split + 1).Trim()
        if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or
            ($value.StartsWith("'") -and $value.EndsWith("'")))) {
            $value = $value.Substring(1, $value.Length - 2)
        }
        $settings[$name] = $value
    }
    $settings['ANALYSIS_IMAGE_ENABLED'] = 'true'
    return $settings
}

function Read-DevPrivateInputs([string]$Root, [string]$RepoRoot) {
    $rootPath = [IO.Path]::GetFullPath($Root).TrimEnd('\')
    $repoPath = [IO.Path]::GetFullPath($RepoRoot).TrimEnd('\')
    if ($rootPath.Equals($repoPath, 'OrdinalIgnoreCase') -or
        $rootPath.StartsWith($repoPath + '\', 'OrdinalIgnoreCase')) {
        throw 'DEV private files must be outside the repository.'
    }
    # Reject junctions/symlinks along the path as well as on the protected inputs.
    for ($dir = Get-Item -LiteralPath $rootPath -Force; $null -ne $dir; $dir = $dir.Parent) {
        if ($dir.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'DEV private path contains a reparse point.' }
    }
    foreach ($name in @('open-authorization.json', 'open-authorization.sha256', 'postgresql',
        'postgresql\root.crt', 'idempotency-hmac.secret')) {
        $item = Get-Item -LiteralPath (Join-Path $rootPath $name) -Force -ErrorAction SilentlyContinue
        if (-not $item -or $item.Attributes -band [IO.FileAttributes]::ReparsePoint -or
            ($item.PSIsContainer -ne ($name -eq 'postgresql')) -or
            (-not $item.PSIsContainer -and $item.Length -eq 0)) {
            if ($name -eq 'open-authorization.sha256') {
                throw 'Falta un archivo valido open-authorization.sha256 en %LOCALAPPDATA%\IDENTIPAT-IA\dev-v18. Guarda el SHA-256 de apertura ya aprobado (64 caracteres hexadecimales) en ese archivo, sin la extension .txt.'
            }
            throw "Missing, empty or invalid DEV private input: $name."
        }
    }
    $openPath = Join-Path $rootPath 'open-authorization.json'
    $ca = [IO.File]::ReadAllText((Join-Path $rootPath 'postgresql\root.crt'))
    if ($ca -notmatch '-----BEGIN CERTIFICATE-----\s+[A-Za-z0-9+/=\s]+-----END CERTIFICATE-----') {
        throw 'DEV root.crt must contain a PEM certificate.'
    }
    $digest = [IO.File]::ReadAllText((Join-Path $rootPath 'open-authorization.sha256')).Trim().ToLowerInvariant()
    if ($digest -notmatch '\A[0-9a-f]{64}\z' -or
        (Get-FileHash -LiteralPath $openPath -Algorithm SHA256).Hash.ToLowerInvariant() -cne $digest) {
        throw 'DEV open authorization differs from the approved digest. Check custody.'
    }
    $hmac = [IO.File]::ReadAllText((Join-Path $rootPath 'idempotency-hmac.secret')).TrimEnd("`r", "`n")
    if ([string]::IsNullOrWhiteSpace($hmac) -or $hmac.Length -lt 32 -or $hmac -match '^\$\{[^}]+\}$') {
        throw 'Invalid DEV idempotency HMAC secret.'
    }
    return @{ Root = $rootPath; OpenPath = $openPath; Digest = $digest; Hmac = $hmac }
}

function Get-DevRuntimeSettings([hashtable]$Settings, [hashtable]$Private) {
    if ([string]::IsNullOrWhiteSpace($Settings.JWT_SECRET) -or
        [Text.Encoding]::UTF8.GetByteCount($Settings.JWT_SECRET) -lt 32) { throw 'Configure JWT_SECRET in DEV.' }
    try { $pepperLength = [Convert]::FromBase64String($Settings.STANDARD_SESSION_PEPPER).Length }
    catch { throw 'Configure STANDARD_SESSION_PEPPER as Base64 in DEV.' }
    if ($pepperLength -lt 32) { throw 'STANDARD_SESSION_PEPPER needs at least 32 decoded bytes.' }
    $runtime = $Settings.Clone()
    $provider = if ($runtime.IDENTIPAT_AI_PROVIDER) { $runtime.IDENTIPAT_AI_PROVIDER.Trim().ToLowerInvariant() } else { 'openai' }
    if (-not $runtime.IDENTIPAT_AI_ENABLED -or $runtime.IDENTIPAT_AI_ENABLED -eq 'true') {
        switch ($provider) {
            'openai' {
                if ([string]::IsNullOrWhiteSpace($runtime.OPENAI_API_KEY) -or
                    $runtime.OPENAI_API_KEY -eq 'replace-with-local-openai-key') { throw 'Configure OPENAI_API_KEY in DEV.' }
            }
            'gemini' {
                foreach ($name in @('GOOGLE_CLOUD_PROJECT','GOOGLE_CLOUD_LOCATION','GEMINI_MODEL','GEMINI_API_VERSION','GEMINI_TIMEOUT')) {
                    if ([string]::IsNullOrWhiteSpace($runtime[$name])) { throw "Configure $name in DEV." }
                }
                $adc = $runtime.GOOGLE_APPLICATION_CREDENTIALS
                if (-not $adc) {
                    $gcloud = if ($runtime.CLOUDSDK_CONFIG) { $runtime.CLOUDSDK_CONFIG } else { Join-Path $env:APPDATA 'gcloud' }
                    $adc = Join-Path $gcloud 'application_default_credentials.json'
                }
                if (-not [IO.Path]::IsPathRooted($adc) -or -not (Test-Path -LiteralPath $adc -PathType Leaf)) {
                    throw 'Configure GOOGLE_APPLICATION_CREDENTIALS with an absolute path to the DEV ADC file.'
                }
                $runtime.GOOGLE_APPLICATION_CREDENTIALS = (Get-Item -LiteralPath $adc).FullName
            }
            default { throw 'IDENTIPAT_AI_PROVIDER must be openai or gemini.' }
        }
    }
    $runtime.APPDATA = $Private.Root
    $runtime.SPRING_PROFILES_ACTIVE = 'dev'
    $runtime.SPRING_FLYWAY_ENABLED = 'false'
    $runtime.SPRING_SQL_INIT_MODE = 'never'
    $runtime.SPRING_JPA_HIBERNATE_DDL_AUTO = 'validate'
    $runtime.SERVER_PORT = '8082'
    $runtime.SERVER_ADDRESS = '127.0.0.1'
    $runtime.IDENTIPAT_ENV = 'E_ISOLATED'
    $runtime.IDENTIPAT_OPEN_AUTH_PATH = $Private.OpenPath
    $runtime.IDENTIPAT_OPEN_AUTH_SHA256 = $Private.Digest
    $runtime.DB_NAME = 'identipat_dev_v18'
    $runtime.DB_USER = 'identipat_v18_runtime'
    $runtime.DB_URL = 'jdbc:postgresql://127.0.0.1:55434/identipat_dev_v18?sslmode=verify-full&targetServerType=primary'
    $runtime.ANALYSIS_IDEMPOTENCY_HMAC_SECRET = $Private.Hmac
    if (-not $runtime.PREPROCESSING_SERVICE_BASE_URL) { $runtime.PREPROCESSING_SERVICE_BASE_URL = 'http://localhost:8090' }
    $uri = $null
    if (-not [Uri]::TryCreate($runtime.PREPROCESSING_SERVICE_BASE_URL, 'Absolute', [ref]$uri) -or
        $uri.Scheme -ne 'http' -or $uri.Host -notin @('localhost','127.0.0.1') -or
        $uri.UserInfo -or $uri.Query -or $uri.Fragment -or $uri.AbsolutePath -ne '/') {
        throw 'PREPROCESSING_SERVICE_BASE_URL must be a local HTTP origin.'
    }
    return $runtime
}

function New-DevProcessInfo([string]$File, [string]$Arguments, [string]$Directory, [hashtable]$Settings) {
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = $File
    $info.Arguments = $Arguments
    $info.WorkingDirectory = $Directory
    $info.UseShellExecute = $false
    foreach ($name in @($info.EnvironmentVariables.Keys)) {
        if ($name -match '^(SPRING|FLYWAY|HIBERNATE|JPA|JDBC|HIKARI|PG|DB|DATABASE|IDENTIPAT|JAVA|JDK|MAVEN|M2|SERVER|APP|LOGGING|MANAGEMENT|LOADER|ORG_GRADLE_PROJECT|ANALYSIS|OPENAI|GEMINI|GOOGLE|CLOUDSDK|PREPROCESSING|STANDARD_SESSION|JWT|CORS|COMPOSE)(_|$)' -and
            $name -notin @('APPDATA','JAVA_HOME')) {
            $info.EnvironmentVariables.Remove($name)
        }
        if ($name -eq '_JAVA_OPTIONS') { $info.EnvironmentVariables.Remove($name) }
    }
    foreach ($name in $Settings.Keys) { $info.EnvironmentVariables[$name] = $Settings[$name] }
    return $info
}

function Assert-DevPortFree([int]$Port) {
    if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
        throw "Port $Port is occupied. Close your own process normally or release the port before retrying."
    }
}

function Get-DevDockerMetadata([string]$Template) {
    $result = & docker container inspect --format $Template identipat_dev_v18_pg
    if ($LASTEXITCODE -ne 0) { throw 'Check Docker Desktop and the existing identipat_dev_v18_pg container.' }
    return $result
}

function Get-DevImageMetadata([string]$Reference) {
    # A local reference may have disappeared. Inspect never pulls an image.
    $ErrorActionPreference = 'Continue'
    $PSNativeCommandUseErrorActionPreference = $false
    # Windows PowerShell 5.1 strips embedded double quotes in this native argument.
    $json = & docker image inspect --format '[{{json .Id}},{{json .Config.Env}}]' $Reference 2>$null
    if ($LASTEXITCODE -ne 0 -or @($json).Count -ne 1) { return }
    # Wrap the array in PowerShell so ConvertFrom-Json cannot unwrap a single nested element.
    try { $parsed = ConvertFrom-Json -InputObject ('{"image":' + $json + '}') -ErrorAction Stop } catch { return }
    if (@($parsed.PSObject.Properties).Count -ne 1) { return }
    $metadata = $parsed.image
    if ($metadata -isnot [array] -or $metadata.Count -ne 2 -or
        $metadata[0] -isnot [string] -or $metadata[0] -cnotmatch '\Asha256:[0-9a-f]{64}\z' -or
        $metadata[1] -isnot [array]) { return }

    $major = @()
    $version = @()
    foreach ($entry in $metadata[1]) {
        if ($entry -isnot [string] -or $entry -notmatch '^[^=]+=') { return }
        if ($entry -match '^PG_MAJOR=') { $major += $entry }
        if ($entry -match '^PG_VERSION=') { $version += $entry }
    }
    if ($major.Count -eq 1 -and $major[0] -ceq 'PG_MAJOR=16' -and
        $version.Count -eq 1 -and $version[0] -cmatch '\APG_VERSION=16\.[0-9]+(?:[-+~][0-9A-Za-z.+~_-]+)?\z') {
        return "$($metadata[0])|16"
    }
}

function Assert-DevPostgresImage([string]$Reference, [string]$ImageId, [string]$PrivateRoot) {
    $digestPattern = '[0-9a-f]{64}'
    $repositoryPattern = '(?:docker\.io/(?:library/)?)?postgres'
    $tagPattern = '16(?:\.[0-9]+)?(?:-[\w.-]+)?'
    $expected = "$ImageId|16"
    if ($ImageId -cnotmatch "^sha256:${digestPattern}$" -or
        (Get-DevImageMetadata $ImageId) -cne $expected) {
        throw 'The effective DEV image must be PostgreSQL 16.'
    }

    if ($Reference -cmatch "^${repositoryPattern}:${tagPattern}$") {
        if ((Get-DevImageMetadata $Reference) -ceq $expected) { return }
        throw 'The local PostgreSQL 16 tag does not identify the effective DEV image.'
    }

    if ($Reference -cmatch "^(?:sha256:)?${digestPattern}$") {
        if ($Reference -cne $ImageId -and "sha256:$Reference" -cne $ImageId) {
            throw 'The configured SHA-256 does not match the effective DEV image ID.'
        }
    } elseif ($Reference -cmatch "^${repositoryPattern}(?::${tagPattern})?@sha256:${digestPattern}$") {
        if ((Get-DevImageMetadata $Reference) -cne $expected) {
            throw 'The PostgreSQL repository digest does not resolve to the effective DEV image.'
        }
    } else {
        throw 'The DEV image reference is neither a PostgreSQL 16 tag nor a supported SHA-256 reference.'
    }

    if ((Get-DevImageMetadata 'postgres:16') -ceq $expected) { return }

    # The mutable tag is absent or moved. Require the independently approved effective image ID.
    if ($PrivateRoot) {
        $approval = Get-Item -LiteralPath (Join-Path $PrivateRoot 'postgres-image.id') -Force -ErrorAction SilentlyContinue
        if ($approval -and -not $approval.PSIsContainer -and
            -not ($approval.Attributes -band [IO.FileAttributes]::ReparsePoint) -and
            [IO.File]::ReadAllText($approval.FullName).Trim() -ceq $ImageId) { return }
    }
    throw 'The local postgres:16 tag does not verify this SHA-256. Supply the independently approved PostgreSQL 16 image ID in private postgres-image.id.'
}

function Assert-DevDatabase([string]$PrivateRoot) {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Docker Desktop CLI is required.' }
    Assert-DevDockerEndpoint
    $state = Get-DevDockerMetadata '{{.Name}}|{{.State.Running}}|{{.Config.Image}}|{{.Image}}'
    if ($state -cnotmatch '^/identipat_dev_v18_pg\|(true|false)\|([^|]+)\|(sha256:[0-9a-f]{64})$') {
        throw 'DEV container name or effective image ID differs from the expected format.'
    }
    $running = $Matches[1] -eq 'true'
    Assert-DevPostgresImage $Matches[2] $Matches[3] $PrivateRoot
    $network = Get-DevDockerMetadata '{{json .NetworkSettings.Networks}}' | ConvertFrom-Json
    $ports = Get-DevDockerMetadata '{{json .HostConfig.PortBindings}}' | ConvertFrom-Json
    $mounts = @(Get-DevDockerMetadata '{{range .Mounts}}{{println .Type .Name .Destination .RW}}{{end}}')
    $portKeys = @($ports.PSObject.Properties.Name)
    $bindings = @($ports.'55434/tcp')
    $ip = if ($running) { $network.identipat_dev_v18_net.IPAddress } else {
        $network.identipat_dev_v18_net.IPAMConfig.IPv4Address
    }
    if (@($network.PSObject.Properties.Name).Count -ne 1 -or $ip -ne '172.30.84.10' -or
        ($running -and $network.identipat_dev_v18_net.IPPrefixLen -ne 24) -or
        $portKeys.Count -ne 1 -or $portKeys[0] -ne '55434/tcp' -or $bindings.Count -ne 1 -or
        $bindings[0].HostIp -ne '127.0.0.1' -or $bindings[0].HostPort -ne '55434' -or
        'volume identipat_dev_v18_data /var/lib/postgresql/data true' -notin $mounts -or
        -not ($mounts -cmatch '^volume identipat_dev_v18_tls /\S+ (true|false)$')) {
        throw 'DEV PostgreSQL topology differs from the approved destination. Review selective Docker metadata.'
    }
    if (-not $running) {
        throw 'DEV PostgreSQL is stopped. After checking its identity, start only identipat_dev_v18_pg.'
    }
    $active = Get-DevDockerMetadata '{{json .NetworkSettings.Ports}}' | ConvertFrom-Json
    $published = @($active.'55434/tcp')
    if ($published.Count -ne 1 -or $published[0].HostIp -ne '127.0.0.1' -or
        $published[0].HostPort -ne '55434' -or
        @($active.PSObject.Properties | Where-Object { $_.Value }).Count -ne 1) {
        throw 'Active DEV PostgreSQL port publication differs from the approved destination.'
    }
}

function Assert-DevDockerEndpoint {
    $endpoint = if ($env:DOCKER_HOST -and -not $env:DOCKER_CONTEXT) { $env:DOCKER_HOST } else {
        $context = & docker context show
        if ($LASTEXITCODE -ne 0) { throw 'Cannot determine the local Docker Desktop context.' }
        $hostAddress = & docker context inspect --format '{{.Endpoints.docker.Host}}' $context
        if ($LASTEXITCODE -ne 0) { throw 'Cannot verify the Docker Desktop context endpoint.' }
        $hostAddress
    }
    if ($endpoint -notmatch '^npipe:/+\./pipe/(docker_engine|dockerDesktopLinuxEngine)$') {
        throw 'Select a local Docker Desktop context before starting DEV.'
    }
}

function Test-DevHealth([string]$Uri, [string]$Service) {
    try {
        $status = Invoke-RestMethod -Uri $Uri -TimeoutSec 3
        return ($status.status -eq 'UP' -and $status.service -eq $Service)
    } catch { return $false }
}

function Wait-DevHealth([string]$Uri, [string]$Service, [int]$Seconds) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    do {
        if (Test-DevHealth $Uri $Service) { return }
        Start-Sleep -Seconds 2
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Preprocessing health check failed for $Service."
}

function Start-DevPreprocessing([string]$RepoRoot, [hashtable]$Runtime) {
    $origin = $Runtime.PREPROCESSING_SERVICE_BASE_URL.TrimEnd('/')
    $audioTimeout = 300
    if ($Runtime.PREPROCESSING_AUDIO_READY_TIMEOUT_SECONDS -and
        (-not [int]::TryParse($Runtime.PREPROCESSING_AUDIO_READY_TIMEOUT_SECONDS, [ref]$audioTimeout) -or $audioTimeout -lt 1)) {
        throw 'PREPROCESSING_AUDIO_READY_TIMEOUT_SECONDS must be a positive integer.'
    }
    if (-not (Test-DevHealth "$origin/health" 'preprocessing-service')) {
        if (([Uri]$origin).Port -ne 8090) { throw 'Start the configured local preprocessing service and retry.' }
        Assert-DevPortFree 8090
        $compose = @{ COMPOSE_DISABLE_ENV_FILE = '1' }
        foreach ($name in $Runtime.Keys) {
            if ($name -like 'PREPROCESSING_*') { $compose[$name] = $Runtime[$name] }
        }
        $docker = Resolve-DevPathApplication 'docker.exe'
        $info = New-DevProcessInfo $docker 'compose -p identipat-ia -f docker-compose.yml up -d --build --no-deps preprocessing' $RepoRoot $compose

        Invoke-DevProcess $info
    }
    Wait-DevHealth "$origin/health" 'preprocessing-service' 60
    Wait-DevHealth "$origin/v1/audio/health" 'audio-transcription' $audioTimeout
}

function Invoke-DevProcess([Diagnostics.ProcessStartInfo]$Info) {
    $process = [Diagnostics.Process]::Start($Info)
    try {
        while (-not $process.WaitForExit(200)) {}
        if ($process.ExitCode -ne 0) { throw "DEV command failed (exit $($process.ExitCode))." }
    } finally { $process.Dispose() }
}

function Get-DevApplicationPaths([string]$Name) {
    Get-Command $Name -CommandType Application -All -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty Source -Unique
}

function Resolve-DevPathApplication([string]$Name) {
    foreach ($candidate in @(Get-DevApplicationPaths $Name)) {
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    throw "Add a valid $Name to PATH before starting DEV."
}

function Get-DevJavaInstallation([string]$Executable, [switch]$RequireJdk) {
    if (-not (Test-Path -LiteralPath $Executable -PathType Leaf)) { return }
    $info = New-DevProcessInfo $Executable '-XshowSettings:properties -version' (Split-Path -Parent $Executable) @{}
    $info.RedirectStandardError = $true
    $process = $null
    try {
        $process = [Diagnostics.Process]::Start($info)
        $properties = $process.StandardError.ReadToEnd()
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { return }
    } catch { return } finally {
        if ($process) { $process.Dispose() }
    }
    if ($properties -notmatch '(?m)^\s*java\.version\s*=\s*21(?:[.+-][^\s]+)?[ \t]*\r?$' -or
        $properties -notmatch '(?m)^\s*java\.home\s*=\s*(.+?)\s*$') { return }
    $homePath = $Matches[1].Trim()
    if (-not [IO.Path]::IsPathRooted($homePath)) { return }
    $javaPath = Join-Path $homePath 'bin\java.exe'
    if (-not (Test-Path -LiteralPath $javaPath -PathType Leaf) -or
        ($RequireJdk -and -not (Test-Path -LiteralPath (Join-Path $homePath 'bin\javac.exe') -PathType Leaf))) { return }
    return @{ Executable = $javaPath; Home = $homePath }
}

function Resolve-DevJava([switch]$RequireJdk) {
    if ($env:JAVA_HOME -and [IO.Path]::IsPathRooted($env:JAVA_HOME)) {
        $preferred = Get-DevJavaInstallation (Join-Path $env:JAVA_HOME 'bin\java.exe') -RequireJdk:$RequireJdk
        if ($preferred) { return $preferred }
    }
    if ($env:JAVA_HOME) { Write-Host 'JAVA_HOME does not provide the required Java 21. Checking PATH...' }
    $installations = @{}
    foreach ($candidate in @(Get-DevApplicationPaths 'java.exe')) {
        $installation = Get-DevJavaInstallation $candidate -RequireJdk:$RequireJdk
        if ($installation) { $installations[$installation.Executable] = $installation }
    }
    if ($installations.Count -eq 1) { return ($installations.Values | Select-Object -First 1) }
    if ($installations.Count -gt 1) { throw 'Multiple Java 21 installations found. Set JAVA_HOME to the Java 21 installation to use.' }
    if ($RequireJdk) { throw 'JDK 21 is required to build. Set JAVA_HOME to a JDK 21 installation.' }
    throw 'Java 21 is required to run DEV. Set JAVA_HOME to a Java 21 installation.'
}

function Assert-DevJar([string]$Path, [switch]$RequireAngular) {
    $file = Get-Item -LiteralPath $Path -ErrorAction SilentlyContinue
    if (-not $file -or $file.PSIsContainer -or $file.Length -eq 0) {
        throw 'DEV JAR is missing or empty. Run the launcher without -SkipBuild to build it.'
    }
    if ($RequireAngular) {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $archive = [IO.Compression.ZipFile]::OpenRead($file.FullName)
        try {
            if (-not $archive.GetEntry('BOOT-INF/classes/static/index.html')) {
                throw 'The DEV JAR has no integrated Angular build. Run run-backend-dev-ps51.ps1 without -SkipBuild.'
            }
        } finally { $archive.Dispose() }
    }
}

function Invoke-DevLauncher([string]$RepoRoot, [switch]$HotReload, [switch]$SkipBuild) {
    Write-Host 'Checking DEV V18 authorization, ports and PostgreSQL...'
    $settings = Read-DevSettings (Join-Path $RepoRoot '.env')
    $private = Read-DevPrivateInputs (Join-Path $env:LOCALAPPDATA 'IDENTIPAT-IA\dev-v18') $RepoRoot
    $runtime = Get-DevRuntimeSettings $settings $private
    Assert-DevPortFree 8082
    if ($HotReload) { Assert-DevPortFree 4200 }
    Assert-DevDatabase $private.Root

    $backend = Join-Path $RepoRoot 'backend'
    $frontend = Join-Path $RepoRoot 'frontend'
    Write-Host 'Checking Java 21 and development tools...'
    $java = Resolve-DevJava -RequireJdk:(-not $SkipBuild)
    $runtime.JAVA_HOME = $java.Home
    $npm = if ($HotReload -or -not $SkipBuild) { Resolve-DevPathApplication 'npm.cmd' }
    $jar = Join-Path $backend 'target\identipat-ia-0.0.1-SNAPSHOT.jar'
    if ($SkipBuild) { Assert-DevJar $jar -RequireAngular:(-not $HotReload) }
    $password = Read-Host 'PostgreSQL DEV V18 runtime password' -AsSecureString
    $javaInfo = $null
    $backendProcess = $null
    try {
        if (-not $password.Length) { throw 'Runtime password is required.' }
        Write-Host 'Checking preprocessing and audio readiness...'
        Start-DevPreprocessing $RepoRoot $runtime
        if ($SkipBuild) {
            Write-Host 'Reusing existing backend JAR (-SkipBuild).'
        } else {
            if (-not $HotReload) {
                Write-Host 'Building Angular for the integrated UI...'
                Invoke-DevProcess (New-DevProcessInfo $env:ComSpec ('/d /s /c ""{0}" run build:prod"' -f $npm) $frontend @{})
                $browser = Join-Path $frontend 'dist\identipat-ia\browser'
                if (-not (Test-Path -LiteralPath (Join-Path $browser 'index.html') -PathType Leaf)) { throw 'Angular build is missing index.html.' }
                $static = Join-Path $backend 'src\main\resources\static'
                New-Item -Path $static -ItemType Directory -Force | Out-Null
                Copy-Item -Path (Join-Path $browser '*') -Destination $static -Recurse -Force
            }
            Write-Host 'Building the backend JAR with Maven and JDK 21...'
            $mavenEnvironment = @{ MAVEN_SKIP_RC = '1'; JAVA_HOME = $java.Home }
            if ($env:MAVEN_USER_HOME) { $mavenEnvironment.MAVEN_USER_HOME = $env:MAVEN_USER_HOME }
            Invoke-DevProcess (New-DevProcessInfo $env:ComSpec '/d /c mvnw.cmd -DskipTests clean package' $backend $mavenEnvironment)
            Assert-DevJar $jar
        }
        Assert-DevPortFree 8082
        if ($HotReload) { Assert-DevPortFree 4200 }
        Write-Host 'Starting Spring Boot DEV V18 and waiting for RuntimeGate and HTTP...'
        $javaInfo = New-DevProcessInfo $java.Executable '-jar target\identipat-ia-0.0.1-SNAPSHOT.jar --spring.config.location=classpath:/' $backend $runtime
        $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($password)
        try {
            $javaInfo.EnvironmentVariables['DB_PASSWORD'] = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
            $backendProcess = [Diagnostics.Process]::Start($javaInfo)
        } finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
            $javaInfo.EnvironmentVariables.Remove('DB_PASSWORD')
        }
        $deadline = [DateTime]::UtcNow.AddSeconds(60)
        do {
            if ($backendProcess.HasExited) { throw "Spring Boot exited before HTTP readiness (exit $($backendProcess.ExitCode))." }
            $ready = $false
            if (Get-NetTCPConnection -LocalPort 8082 -State Listen -OwningProcess $backendProcess.Id -ErrorAction SilentlyContinue) {
                try {
                    $response = Invoke-WebRequest -Uri 'http://127.0.0.1:8082/legal-document' -UseBasicParsing -TimeoutSec 3
                    $ready = $response.StatusCode -eq 200
                } catch {}
            }
            if (-not $ready) { Start-Sleep -Seconds 1 }
        } while (-not $ready -and [DateTime]::UtcNow -lt $deadline)
        if (-not $ready) { throw 'Spring Boot did not reach HTTP readiness. Check RuntimeGate and startup output.' }
        Write-Host 'DEV V18 ready at http://localhost:8082.'
        if ($HotReload) {
            Write-Host 'Starting Angular hot reload at http://localhost:4200...'
            Invoke-DevProcess (New-DevProcessInfo $env:ComSpec ('/d /s /c ""{0}" start -- --host localhost"' -f $npm) $frontend @{
                NODE_OPTIONS = '--dns-result-order=ipv4first'
            })
        } else {
            while (-not $backendProcess.WaitForExit(200)) {}
        }
        if ($backendProcess.HasExited -and $backendProcess.ExitCode -ne 0) { throw "Spring Boot failed (exit $($backendProcess.ExitCode))." }
    } finally {
        if ($password) { $password.Dispose() }
        if ($javaInfo) { $javaInfo.EnvironmentVariables.Clear() }
        if ($backendProcess) {
            if (-not $backendProcess.HasExited) { $backendProcess.Kill() }
            $backendProcess.Dispose()
        }
    }
}
