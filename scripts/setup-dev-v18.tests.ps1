$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
foreach ($file in @('setup-dev-v18-ps51.ps1','setup-dev-v18.tests.ps1','e-fixture-build.ps1')) {
    $tokens=$null; $errors=$null
    $null=[Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot $file),[ref]$tokens,[ref]$errors)
    if ($errors) { throw "Parse failed: $file ($($errors[0].Message))" }
}
. (Join-Path $PSScriptRoot 'setup-dev-v18-ps51.ps1')
$script:checks = 0
function Confirm([bool]$Condition,[string]$Name) {
    if (-not $Condition) { throw "Failed: $Name" }
    $script:checks++
}
function Reject([scriptblock]$Action,[string]$Expected) {
    $matched = $false
    try { & $Action | Out-Null } catch {
        if ($_.Exception.Message -notlike "*$Expected*") { throw }
        $matched = $true
    }
    Confirm $matched $Expected
}

function Test-DevSetupPasswordCapture {
    $visible = 'Fictional_Runtime_!#$%&()*+[]\^'
    foreach ($text in @($visible, ('A' * 72), ($visible + [char]0 + '_end'), ($visible + [char]10))) {
        $secure = ConvertTo-SecureString $text -AsPlainText -Force
        try {
            Confirm ([string]::Equals((ConvertFrom-DevSetupPassword $secure), $text, [StringComparison]::Ordinal)) 'BSTR conversion preserves exact input'
        } finally { $secure.Dispose() }
    }
    $secure = ConvertTo-SecureString $visible -AsPlainText -Force
    try {
        $credential = [Net.NetworkCredential]::new('', $secure)
        Confirm ([string]::Equals((ConvertFrom-DevSetupPassword $secure), $credential.Password, [StringComparison]::Ordinal)) 'visible ASCII parity with NetworkCredential'
    } finally { $secure.Dispose(); $credential = $null }

    $responses = [Collections.Generic.Queue[string]]::new()
    $prompts = [Collections.Generic.List[string]]::new()
    $warnings = [Collections.Generic.List[string]]::new()
    function Read-Host([string]$Prompt, [switch]$AsSecureString) {
        if (-not $AsSecureString) { throw 'Password prompt must be masked.' }
        $prompts.Add($Prompt)
        return ConvertTo-SecureString ($responses.Dequeue()) -AsPlainText -Force
    }
    function Write-Warning([string]$Message) { $warnings.Add($Message) }
    $control = 'Control_AB12'
    $owner = 'Fictional_Owner_!'
    $admin = 'Z' * 72
    foreach ($response in @(
        $control, $control,
        $owner, $owner,
        'Too_short',
        ($visible + [char]10),
        $visible, $visible,
        $control, $control,
        $admin, $admin.ToLowerInvariant(),
        $admin, $admin
    )) { $responses.Enqueue($response) }
    $captured = @{}
    try {
        Read-DevSetupPasswords $captured
        Confirm ($captured.Count -eq 4 -and $responses.Count -eq 0) 'four validated credentials with per-role retry'
        Confirm (@($prompts -like 'Contraseña CONTROL*').Count -eq 1 -and
            @($prompts -like 'Contraseña OWNER*').Count -eq 1 -and
            @($prompts -like 'Contraseña RUNTIME*').Count -eq 3 -and
            @($prompts -like 'Contraseña ADMIN*').Count -eq 3) 'retry does not repeat validated roles'
        Confirm ($warnings.Count -eq 4 -and $warnings[0] -like 'RUNTIME: Longitud inválida*' -and
            $warnings[1] -like 'RUNTIME: Caracteres inválidos*' -and
            $warnings[2] -like 'ADMIN: Contraseña duplicada*' -and
            $warnings[3] -like 'ADMIN: Confirmación incorrecta*') 'distinct errors for all four rejection reasons'
        Confirm ([string]::Equals((ConvertFrom-DevSetupPassword $captured.RUNTIME), $visible, [StringComparison]::Ordinal)) 'punctuation and underscores survive capture'
        Confirm (-not (($warnings -join ' ') -match [regex]::Escape($visible))) 'warning contains no fixture password'
    } finally { foreach ($secret in $captured.Values) { $secret.Dispose() } }

    foreach ($response in @($control, $control, $owner, $owner, ('A' * 73), ('A' * 73), ('A' * 73))) {
        $responses.Enqueue($response)
    }
    $captured = @{}
    $prompts.Clear()
    try {
        Reject { Read-DevSetupPasswords $captured } 'RUNTIME: Longitud inválida.*Se agotaron los tres intentos'
        Confirm ($captured.Count -eq 2 -and $responses.Count -eq 0 -and
            @($prompts -like 'Contraseña RUNTIME*').Count -eq 3 -and
            @($prompts -like '*ADMIN*').Count -eq 0) 'stop after three failed attempts and preserve earlier inputs for caller cleanup'
    } finally { foreach ($secret in $captured.Values) { $secret.Dispose() } }
}

Test-DevSetupPasswordCapture

function Test-DevSetupMavenCache([string]$Root) {
    $savedHome = $env:MAVEN_USER_HOME
    $savedMirror = $env:MVNW_REPOURL
    try {
        $env:MAVEN_USER_HOME = $null
        $env:MVNW_REPOURL = $null
        $default = Get-DevSetupMavenConfig $repo
        Confirm ($default.Cache -eq (Join-Path $HOME '.m2')) 'unset MAVEN_USER_HOME uses the Wrapper default'

        $sandbox = Join-Path $Root 'maven example'
        $backend = Join-Path $sandbox 'backend'
        $wrapperDir = Join-Path $backend '.mvn\wrapper'
        $cache = Join-Path $sandbox 'custom cache'
        $null = New-Item -ItemType Directory -Path $wrapperDir,$cache -Force
        $propertyFile = Join-Path $wrapperDir 'maven-wrapper.properties'
        Set-Content -LiteralPath $propertyFile -Encoding ASCII -Value 'distributionUrl=file:///C:/identipat-maven-test-missing/org/apache/maven/apache-maven/3.9.99/apache-maven-3.9.99-bin.zip'
        $env:MAVEN_USER_HOME = $cache

        # Run only the calculation from the real Wrapper, stopping before cache use or download.
        $wrapperSource = Get-Content -Raw -LiteralPath (Join-Path $repo 'backend\mvnw.cmd')
        $start = $wrapperSource.IndexOf('$ErrorActionPreference = "Stop"')
        $end = $wrapperSource.IndexOf('if (Test-Path -Path "$MAVEN_HOME" -PathType Container)')
        if ($start -lt 0 -or $end -le $start) { throw 'Wrapper cache calculation not found' }
        $wrapperCalculation = [scriptblock]::Create($wrapperSource.Substring($start, $end - $start) + "`n" + '[IO.Path]::GetFullPath("$MAVEN_HOME/bin/$MVN_CMD")')
        $scriptDir = $backend
        $script = 'mvnw.cmd'
        $config = Get-DevSetupMavenConfig $sandbox
        $wrapperBinary = & $wrapperCalculation
        if ([IO.Path]::GetFullPath($config.Binary) -ne $wrapperBinary) { throw "Fixture mismatch: $($config.Binary) vs $wrapperBinary" }
        Confirm ($config.Cache -eq $cache -and -not $config.Available) 'custom cache and configured distribution match the real Wrapper'

        $env:MVNW_REPOURL = 'file:///C:/identipat-maven-test-mirror-missing'
        $mirrored = Get-DevSetupMavenConfig $sandbox
        Confirm ($mirrored.Binary -ne $config.Binary -and [IO.Path]::GetFullPath($mirrored.Binary) -eq (& $wrapperCalculation)) 'mirror-adjusted cache key matches the real Wrapper'
        $null = New-Item -ItemType Directory -Path (Split-Path -Parent $mirrored.Binary) -Force
        Set-Content -LiteralPath $mirrored.Binary -Encoding ASCII -Value '@echo WRAPPER_CACHE_FIXTURE'
        $mirrored = Get-DevSetupMavenConfig $sandbox
        Confirm $mirrored.Available 'preflight detects only a matching cached executable'
        Copy-Item -LiteralPath (Join-Path $repo 'backend\mvnw.cmd') -Destination $backend
        Push-Location $backend
        try {
            $result = & $env:ComSpec /d /c mvnw.cmd -o --version
            Confirm ($LASTEXITCODE -eq 0 -and $result -contains 'WRAPPER_CACHE_FIXTURE') 'real Wrapper invokes the cached stub selected by preflight'
        } finally { Pop-Location }
        $junction = Join-Path $sandbox 'cache junction'
        $null = New-Item -ItemType Junction -Path $junction -Target $cache
        try {
            $env:MAVEN_USER_HOME = $junction
            $linked = Get-DevSetupMavenConfig $sandbox
            Confirm ($linked.Cache -eq $junction -and $linked.Available -and $linked.Binary -eq $mirrored.Binary) 'absolute junction uses underlying cache'
        } finally {
            [IO.Directory]::Delete($junction)
        }

        $calls = [Collections.Generic.List[Diagnostics.ProcessStartInfo]]::new()
        function Invoke-DevSetupProcess($Info) { $calls.Add($Info) }
        $env:MAVEN_USER_HOME = $null
        $env:MVNW_REPOURL = 'https://another.example.invalid/maven'
        Build-DevSetupClasspath $sandbox @{ Java=@{ Home='C:\fixture-jdk' }; Maven=$mirrored }
        Confirm ($calls.Count -eq 2 -and @($calls | Where-Object {
            $_.EnvironmentVariables['MAVEN_USER_HOME'] -eq $cache -and
            $_.EnvironmentVariables['MVNW_REPOURL'] -eq $mirrored.Mirror -and $_.Arguments -like '*mvnw.cmd -o *'
        }).Count -eq 2) 'both offline child commands use preflight cache and mirror'
        [IO.File]::Delete($mirrored.Binary)
        Reject { Build-DevSetupClasspath $sandbox @{ Java=@{ Home='C:\fixture-jdk' }; Maven=$mirrored } } 'ya no está en la caché'
        Confirm ($calls.Count -eq 2) 'missing distribution blocks Wrapper invocation'
    } finally {
        $env:MAVEN_USER_HOME = $savedHome
        $env:MVNW_REPOURL = $savedMirror
    }
}
$fixtureRoot = Join-Path ([IO.Path]::GetTempPath()) ('identipat-setup-tests-' + [guid]::NewGuid())
$null = New-Item -ItemType Directory $fixtureRoot
$oldDockerHost = $env:DOCKER_HOST
$oldDockerContext = $env:DOCKER_CONTEXT
try {
    Test-DevSetupMavenCache $fixtureRoot
    Confirm ((Get-DevSetupState $false $false $false 0) -eq 'NUEVO') 'empty inventory'
    Confirm ((Get-DevSetupState $true $true $true 2) -eq 'EXISTENTE') 'full inventory'
    Confirm ((Get-DevSetupState $false $false $false 1) -eq 'PARCIAL') 'orphaned volume'
    Confirm ((Get-DevSetupState $true $false $false 0) -eq 'PARCIAL') 'orphaned custody'
    Confirm (Test-DevSetupSubnetOverlap '172.30.0.0/16') 'parent subnet overlaps'
    Confirm (Test-DevSetupSubnetOverlap '172.30.84.128/25') 'nested subnet overlaps'
    Confirm (-not (Test-DevSetupSubnetOverlap '172.30.85.0/24')) 'neighbor subnet does not overlap'
    Reject { Assert-DevSetupCustodyPath (Join-Path $repo 'setup-private') $repo } 'fuera del repositorio'
    $env:DOCKER_CONTEXT = $null
    $env:DOCKER_HOST = 'tcp://fixture.invalid:2375'
    Reject { Assert-DevDockerEndpoint } 'local Docker Desktop'
    $quoted = Join-DevSetupArgs @('C:\with spaces\','sh -c "example"')
    Confirm ($quoted -ceq '"C:\with spaces\\" "sh -c \"example\""') 'Windows native argument quoting'

    $contentPath=Join-Path $fixtureRoot 'fixture-content.json'
    $null = & (Join-Path $PSScriptRoot 'e-fixture-build.ps1') -OutputPath $contentPath
    $content=Get-Content -LiteralPath $contentPath -Raw -Encoding UTF8 | ConvertFrom-Json
    Confirm ($content.guides.Count -eq 7 -and $content.disclaimer.version -eq 3) 'original fixture content'
    Reject { & (Join-Path $PSScriptRoot 'e-fixture-build.ps1') -OutputPath $contentPath } 'already exists'
    $approvals=Join-Path $fixtureRoot 'approvals'
    $null=New-Item -ItemType Directory $approvals
    $proposal=Join-Path $fixtureRoot 'proposal.json'
    Write-DevSetupNewFile $proposal '{"fixture":true}'
    Reject { Write-DevSetupNewFile $proposal '{}' } 'exist'
    $digest=(Get-FileHash -LiteralPath $proposal).Hash.ToLowerInvariant()
    Assert-DevSetupDigest $proposal $digest
    Confirm $true 'approved bytes match'
    Reject { Assert-DevSetupDigest $proposal ('0' * 64) } 'difieren'
    [IO.File]::AppendAllText($proposal,' ')
    Reject { Assert-DevSetupDigest $proposal $digest } 'difieren'

    function Read-Host { 'CANCELAR' }
    Reject { Approve-DevSetupDocument $fixtureRoot 'cancelled' @{ fixture=$true } 'Cancelled fixture.' } 'cancelada'
    Confirm (-not (Test-Path (Join-Path $approvals 'cancelled.sha256'))) 'cancelled hash not approved'
    $lock = Enter-DevSetupLock
    try {
        $contender = [PowerShell]::Create()
        try {
            $null=$contender.AddScript({
                $m=[Threading.Mutex]::new($false,'Global\IDENTIPAT-IA-dev-v18-55434')
                try { return $m.WaitOne(0) } finally { $m.Dispose() }
            })
            Confirm (-not $contender.Invoke()[0]) 'different setup thread cannot acquire lock'
        } finally { $contender.Dispose() }
    } finally { $lock.ReleaseMutex(); $lock.Dispose() }

    $script:stageCalls = [Collections.Generic.List[string]]::new()
    $script:inventoryState = 'NUEVO'
    $script:imageId = 'sha256:' + ('a' * 64)
    function Get-DevSetupPreflight {
        @{ State=$script:inventoryState; ImageId=$script:imageId; Java=@{Executable='fictional-java';Home='fictional-jdk'}; Maven=@{Available=$true} }
    }
    function Confirm-DevSetupValue($Prompt,$Expected) { $Expected }
    function Read-DevSetupPasswords($Passwords) {
        foreach ($role in @('OWNER','CONTROL','RUNTIME','ADMIN')) {
            $Passwords[$role] = ConvertTo-SecureString "test-$role-fake-value" -AsPlainText -Force
        }
    }
    function Build-DevSetupClasspath { $script:stageCalls.Add('build') }
    function New-DevSetupDirectory($Root) { throw 'test stopped before custody creation' }
    Invoke-DevSetup $repo (Join-Path $fixtureRoot 'plan') -Plan
    Confirm ($script:stageCalls.Count -eq 0 -and -not (Test-Path (Join-Path $fixtureRoot 'plan'))) 'plan has no mutations'
    $script:inventoryState = 'EXISTENTE'
    Invoke-DevSetup $repo (Join-Path $fixtureRoot 'existing')
    Confirm ($script:stageCalls.Count -eq 0) 'existing installation untouched'
    $script:inventoryState = 'PARCIAL'
    Reject { Invoke-DevSetup $repo (Join-Path $fixtureRoot 'partial') } 'instalación parcial'
    Confirm ($script:stageCalls.Count -eq 0) 'partial installation untouched'
    $script:inventoryState = 'NUEVO'

    # Exercise exact Docker arguments against a simulated engine.
    $script:dockerArgs = [Collections.Generic.List[object]]::new()
    $script:volumeLabel = ''
    function Invoke-DevSetupDocker($Arguments,$Stage) {
        $script:dockerArgs.Add(@($Arguments))
        if ($Arguments[0] -eq 'volume' -and $Arguments[1] -eq 'create') { $script:volumeLabel = ($Arguments[3] -split '=',2)[1] }
        if ($Arguments[0] -eq 'volume' -and $Arguments[1] -eq 'inspect') { return $script:volumeLabel }
        if ($Arguments[0] -eq 'exec') { return "-----BEGIN CERTIFICATE-----`nZmljdGlvbmFs`n-----END CERTIFICATE-----" }
        if ($Arguments[0] -eq 'container' -and $Arguments[1] -eq 'inspect') { return 'identipat_dev_v18_tls|false' }
    }
    function Assert-DevSetupBind {}
    function Assert-DevDatabase {}
    $secure=ConvertTo-SecureString 'fictional-control-value' -AsPlainText -Force
    $null=New-Item -ItemType Directory (Join-Path $fixtureRoot 'postgresql')
    try { New-DevSetupInfrastructure $fixtureRoot $script:imageId $secure } finally { $secure.Dispose() }
    $runArgs = @($script:dockerArgs | Where-Object { $_ -contains 'identipat_dev_v18_pg' -and $_[0] -eq 'run' })[0]
    Confirm ($runArgs -contains '127.0.0.1:55434:55434/tcp' -and $runArgs[-7] -eq '55434') 'loopback and internal port match'
    Confirm ($runArgs -contains '--pull' -and $runArgs -contains 'never' -and $runArgs -contains $script:imageId) 'pinned image without pull'
    Confirm (($runArgs -join ' ') -notmatch 'fictional-control-value' -and $runArgs -contains 'POSTGRES_PASSWORD_FILE=/run/secrets/control') 'no password in Docker arguments'

    $cliRoot = Join-Path $fixtureRoot 'cli-case'
    $null = New-Item -ItemType Directory $cliRoot
    $cliTarget = Join-Path $cliRoot 'target.json'
    Write-DevSetupNewFile $cliTarget '{"fixture":true}'
    $targetInput = @{Path=$cliTarget;Digest=(Get-FileHash -LiteralPath $cliTarget).Hash.ToLowerInvariant()}
    $cliPasswords = @{}
    Read-DevSetupPasswords $cliPasswords
    try {
        function Invoke-DevSetupJava($Context,$Arguments,$Environment,$Stage) {
            Confirm (($Arguments -join ' ') -notmatch 'test-.*-fake-value') 'CLI arguments contain no secrets'
            Confirm ($Environment.Count -eq 3 -and $Environment.IDENTIPAT_CONTROL_PASSWORD -and
                $Environment.IDENTIPAT_MIGRATOR_PASSWORD -and $Environment.IDENTIPAT_APPROVED_TARGET_SHA256) 'create receives exactly its required credentials and approval'
            $script:cliEnvironment = $Environment
        }
        Invoke-DevSetupCli @{} create $targetInput (Join-Path $cliRoot 'receipt.json') $cliPasswords
        Confirm ($script:cliEnvironment.Count -eq 0 -and -not $env:IDENTIPAT_CONTROL_PASSWORD) 'CLI environment cleared and parent untouched'
        [IO.File]::AppendAllText($cliTarget,' ')
        Reject { Invoke-DevSetupCli @{} create $targetInput (Join-Path $cliRoot 'receipt.json') $cliPasswords } 'difieren'
    } finally { foreach ($secret in $cliPasswords.Values) { $secret.Dispose() } }

    $script:failStage='create'
    function New-DevSetupDirectory($Root) { $null=New-Item -ItemType Directory $Root,(Join-Path $Root 'postgresql') }
    function New-DevSetupInfrastructure($Root) {
        $script:stageCalls.Add('infrastructure')
        Write-DevSetupNewFile (Join-Path $Root 'postgresql\root.crt') "-----BEGIN CERTIFICATE-----`nZmljdGlvbmFs`n-----END CERTIFICATE-----`n"
    }
    function Wait-DevSetupPostgres {}
    function New-DevSetupRoles { $script:stageCalls.Add('roles') }
    function Approve-DevSetupDocument($Root,$Name,$Document,$Summary) {
        $script:stageCalls.Add("approve-$Name")
        if ($script:failStage -eq 'open' -and $Name -eq 'open-authorization') { throw 'cancelled open fixture' }
        $docPath=Join-Path $Root "$Name.json"
        Write-DevSetupNewFile $docPath ($Document | ConvertTo-Json -Depth 20)
        @{ Path=$docPath; Digest=(Get-FileHash -LiteralPath $docPath).Hash.ToLowerInvariant() }
    }
    function Invoke-DevSetupCli($Context,$Action,$Target,$Receipt,$Passwords,$Manifest,$Open) {
        $script:stageCalls.Add($Action)
        if ($Action -eq 'create') {
            if ($script:failStage -eq 'create') { throw 'partial create fixture' }
            $doc=Get-Content -LiteralPath $Target.Path -Raw | ConvertFrom-Json
            Write-DevSetupNewFile $Receipt (@{ operationId=$doc.operationId; environment=$doc.environment; database=$doc.database
                address=$doc.expectedServerAddress; port=$doc.port; oid=87654 } | ConvertTo-Json)
        }
    }
    function Invoke-DevSetupProbe($Context,$Phase) {
        $script:stageCalls.Add($Phase)
        if ($Phase -eq 'maintenance') {
            if ($script:failStage -eq 'tls') { throw 'identity TLS fixture' }
            return '172.30.84.10/32'
        }
    }
    Reject { Invoke-DevSetup $repo (Join-Path $fixtureRoot 'create-case') } 'partial create fixture'
    Confirm (($script:stageCalls -join ',') -eq 'build,infrastructure,maintenance,roles,roles,approve-target,create') 'create failure stops later stages'
    $script:stageCalls.Clear()
    $script:failStage='open'
    Reject { Invoke-DevSetup $repo (Join-Path $fixtureRoot 'open-case') } 'cancelled open fixture'
    Confirm (($script:stageCalls -join ',') -eq 'build,infrastructure,maintenance,roles,roles,approve-target,create,migrated,approve-manifest,bootstrap,prepare-permissions,seeded,approve-open-authorization') 'open requires approval after verification'
    Confirm (-not (Test-Path (Join-Path $fixtureRoot 'open-case\open-authorization.sha256'))) 'no launcher authorization on cancellation'
    $script:stageCalls.Clear()
    $script:failStage='tls'
    Reject { Invoke-DevSetup $repo (Join-Path $fixtureRoot 'tls-case') } 'identity TLS fixture'
    Confirm (($script:stageCalls -join ',') -eq 'build,infrastructure,maintenance') 'TLS failure stops mutation beyond infrastructure'
    $script:stageCalls.Clear()
    $script:failStage='none'
    function Initialize-DevSetupEnv { $script:stageCalls.Add('env-offer') }
    $success = Join-Path $fixtureRoot 'success'
    Invoke-DevSetup $repo $success
    $ready = Read-DevPrivateInputs $success $repo
    Confirm ($ready.Digest -and $ready.Hmac.Length -eq 44 -and (Test-Path (Join-Path $success 'setup-complete.txt'))) 'successful setup produces launcher inputs'
    Confirm (($script:stageCalls -join ',') -like '*,seeded,approve-open-authorization,open,runtime,env-offer') 'runtime checked before completion'
} finally {
    $env:DOCKER_HOST=$oldDockerHost
    $env:DOCKER_CONTEXT=$oldDockerContext
    $resolved=(Resolve-Path -LiteralPath $fixtureRoot).Path
    $temp=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')
    if ((Split-Path -Parent $resolved) -ieq $temp -and (Split-Path -Leaf $resolved) -match '^identipat-setup-tests-[0-9a-f-]{36}$') {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
Write-Output "PowerShell $($PSVersionTable.PSVersion): 3 scripts parsed, $script:checks setup checks passed."
