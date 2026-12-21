param([switch]$Plan)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
. (Join-Path $PSScriptRoot 'dev-v18-launcher.ps1')

function Invoke-DevSetupProcess($Info, [string]$Stage, [string]$InputText, [switch]$ShowOutput) {
    $Info.RedirectStandardInput = $PSBoundParameters.ContainsKey('InputText')
    $Info.RedirectStandardOutput = -not $ShowOutput
    $Info.RedirectStandardError = -not $ShowOutput
    $process = $null
    try {
        $process = [Diagnostics.Process]::Start($Info)
        if (-not $ShowOutput) {
            $output = $process.StandardOutput.ReadToEndAsync()
            $errors = $process.StandardError.ReadToEndAsync()
        }
        if ($Info.RedirectStandardInput) {
            $process.StandardInput.Write($InputText)
            $process.StandardInput.Close()
        }
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) {
            throw "Falló $Stage (código $($process.ExitCode)). Conserva la evidencia y revisa esa etapa."
        }
        if (-not $ShowOutput) {
            $null = $errors.GetAwaiter().GetResult()
            return $output.GetAwaiter().GetResult().Trim()
        }
    } finally {
        $InputText = $null
        $Info.EnvironmentVariables.Clear()
        if ($process) { $process.Dispose() }
    }
}

function Join-DevSetupArgs([string[]]$Values) {
    # Quote for the Windows native argv parser, without passing through cmd.exe.
    return (($Values | ForEach-Object { '"' + ($_ -replace '(\\*)"', '$1$1\"' -replace '(\\+)$', '$1$1') + '"' }) -join ' ')
}

function Invoke-DevSetupDocker([string[]]$Arguments, [string]$Stage, [string]$InputText) {
    $info = New-DevProcessInfo (Resolve-DevPathApplication 'docker.exe') (Join-DevSetupArgs $Arguments) $PSScriptRoot @{}
    if ($PSBoundParameters.ContainsKey('InputText')) {
        return Invoke-DevSetupProcess $info $Stage -InputText $InputText
    }
    return Invoke-DevSetupProcess $info $Stage
}

function Get-DevSetupState([bool]$HasRoot, [bool]$HasContainer, [bool]$HasNetwork, [int]$VolumeCount) {
    if ($HasRoot -and $HasContainer -and $HasNetwork -and $VolumeCount -eq 2) { return 'EXISTENTE' }
    if ($HasRoot -or $HasContainer -or $HasNetwork -or $VolumeCount) { return 'PARCIAL' }
    return 'NUEVO'
}

function ConvertTo-DevSetupIPv4([string]$Address) {
    $ip = [Net.IPAddress]::Parse($Address)
    if ($ip.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork) { throw 'Se esperaba una dirección IPv4.' }
    $bytes = $ip.GetAddressBytes()
    [Array]::Reverse($bytes)
    return [uint64][BitConverter]::ToUInt32($bytes, 0)
}

function Test-DevSetupSubnetOverlap([string]$Cidr) {
    if (-not $Cidr -or $Cidr.Contains(':')) { return $false }
    $parts = $Cidr.Split('/')
    if ($parts.Count -ne 2 -or $parts[1] -notmatch '^\d{1,2}$' -or [int]$parts[1] -gt 32) { throw 'CIDR no interpretable en preflight.' }
    $blockSize = [Math]::Pow(2, 32 - [Math]::Min(24, [int]$parts[1]))
    return [Math]::Floor((ConvertTo-DevSetupIPv4 $parts[0]) / $blockSize) -eq
        [Math]::Floor((ConvertTo-DevSetupIPv4 '172.30.84.0') / $blockSize)
}

function Assert-DevSetupPort {
    Assert-DevPortFree 55434
    if (Get-NetTCPConnection -LocalPort 55434 -ErrorAction SilentlyContinue) { throw 'El puerto 55434 está en uso.' }
    $ranges = & netsh.exe interface ipv4 show excludedportrange protocol=tcp
    if ($LASTEXITCODE -ne 0) { throw 'No se pudieron comprobar las reservas TCP de Windows.' }
    foreach ($line in $ranges) {
        if ($line -match '^\s*(\d+)\s+(\d+)\s*\*?\s*$' -and [int]$Matches[1] -le 55434 -and [int]$Matches[2] -ge 55434) {
            throw 'El puerto 55434 está reservado por Windows.'
        }
    }
}

function Assert-DevSetupBind {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 55434)
    try { $listener.ExclusiveAddressUse = $true; $listener.Start() } finally { $listener.Stop() }
}

function Assert-DevSetupCustodyPath([string]$Root, [string]$Repo) {
    $absolute = [IO.Path]::GetFullPath($Root)
    $repository = [IO.Path]::GetFullPath($Repo).TrimEnd('\')
    if ($absolute -notmatch '^[A-Za-z]:\\' -or $absolute.Contains(',') -or $absolute.Equals($repository, 'OrdinalIgnoreCase') -or
        $absolute.StartsWith($repository + '\', 'OrdinalIgnoreCase')) { throw 'La custodia DEV requiere una ruta local fuera del repositorio, sin comas.' }
    for ($path = $absolute; $path; $path = [IO.Path]::GetDirectoryName($path)) {
        if (Test-Path -LiteralPath $path) {
            $item = Get-Item -LiteralPath $path -Force
            if (-not $item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
                throw 'La ruta de custodia DEV contiene un archivo o enlace.'
            }
        }
    }
}

function Get-DevSetupMavenConfig([string]$Repo) {
    $properties = Get-Content (Join-Path $Repo 'backend\.mvn\wrapper\maven-wrapper.properties') -Raw | ConvertFrom-StringData
    $url = $properties.distributionUrl
    $mirror = $env:MVNW_REPOURL
    if ($mirror) {
        # Maven Wrapper 3.3.4 uses the mirror-adjusted URL as the cache key.
        $url = "$mirror/org/apache/maven/" + ($url -replace '^.*/org/apache/maven/','')
    }
    if ($url -notmatch '/(apache-maven-[0-9][0-9A-Za-z.-]*)-bin\.zip$') { throw 'La distribución del Maven Wrapper requiere revisión.' }
    $name = $Matches[1]
    # Mirror the repository Wrapper cache contract. Runtime invocation uses the same cache root.
    $cache = if ($env:MAVEN_USER_HOME) { $env:MAVEN_USER_HOME } else { Join-Path $HOME '.m2' }
    if ($cache -notmatch '^(?:[A-Za-z]:[\\/]|[\\/]{2}[^\\/]+[\\/][^\\/]+)' -or
        [WildcardPattern]::ContainsWildcardCharacters($cache)) {
        throw 'MAVEN_USER_HOME debe ser una ruta absoluta de Windows sin comodines.'
    }
    $item = Get-Item -LiteralPath $cache -Force -ErrorAction SilentlyContinue
    $cacheRoot = $cache
    if ($item) {
        if (-not $item.PSIsContainer) { throw 'MAVEN_USER_HOME debe ser un directorio.' }
        if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
            $target = @($item.Target)[0]
            if (-not $target -or $target -notmatch '^(?:[A-Za-z]:[\\/]|[\\/]{2}[^\\/]+[\\/][^\\/]+)') {
                throw 'El enlace de MAVEN_USER_HOME debe apuntar a un directorio absoluto.'
            }
            $cacheRoot = $target
        }
    }
    $sha = [Security.Cryptography.SHA256]::Create()
    try { $hash = [BitConverter]::ToString($sha.ComputeHash([byte[]][char[]]$url)).Replace('-', '').ToLowerInvariant() }
    finally { $sha.Dispose() }
    $binary = Join-Path $cacheRoot "wrapper\dists\$name\$hash\bin\mvn.cmd"
    return @{ Cache = $cache; Mirror = $mirror; Binary = $binary; Available = (Test-Path -LiteralPath $binary -PathType Leaf) }
}

function Get-DevSetupPreflight([string]$Repo, [string]$Root) {
    Assert-DevDockerEndpoint
    if ((Invoke-DevSetupDocker @('info','--format','{{.OSType}}') 'inspección del motor') -cne 'linux') {
        throw 'Selecciona Docker Desktop con contenedores Linux.'
    }
    Assert-DevSetupCustodyPath $Root $Repo
    $containers = (Invoke-DevSetupDocker @('container','ls','--all','--format','{{.Names}}') 'inventario de contenedores') -split '\r?\n'
    $volumes = (Invoke-DevSetupDocker @('volume','ls','--format','{{.Name}}') 'inventario de volúmenes') -split '\r?\n'
    $networks = (Invoke-DevSetupDocker @('network','ls','--format','{{.ID}}|{{.Name}}') 'inventario de redes') -split '\r?\n'
    $hasContainer = 'identipat_dev_v18_pg' -in $containers
    $hasNetwork = [bool]($networks -match '\|identipat_dev_v18_net$')
    $volumeCount = @($volumes | Where-Object { $_ -in @('identipat_dev_v18_data','identipat_dev_v18_tls') }).Count
    $state = Get-DevSetupState (Test-Path -LiteralPath $Root) $hasContainer $hasNetwork $volumeCount
    if ($state -eq 'EXISTENTE') {
        foreach ($file in @('open-authorization.json','open-authorization.sha256','postgresql\root.crt','idempotency-hmac.secret')) {
            if (-not (Test-Path -LiteralPath (Join-Path $Root $file) -PathType Leaf)) { $state = 'PARCIAL'; break }
        }
    }
    if ($state -ne 'NUEVO') {
        Write-Host "Hallazgos DEV: contenedor=$hasContainer red=$hasNetwork volúmenes=$volumeCount/2 custodia=$(Test-Path -LiteralPath $Root)"
        return @{ State = $state }
    }

    Assert-DevSetupPort
    foreach ($network in $networks) {
        if ($network -notmatch '^([0-9a-f]+)\|') { throw 'Inventario de redes inesperado.' }
        $subnets = Invoke-DevSetupDocker @('network','inspect','--format','{{range .IPAM.Config}}{{println .Subnet}}{{end}}',$Matches[1]) 'subred Docker'
        foreach ($cidr in ($subnets -split '\r?\n')) {
            if (Test-DevSetupSubnetOverlap $cidr) { throw 'La subred DEV 172.30.84.0/24 se cruza con una red Docker.' }
        }
    }
    foreach ($route in Get-NetRoute -AddressFamily IPv4) {
        if ($route.DestinationPrefix -ne '0.0.0.0/0' -and (Test-DevSetupSubnetOverlap $route.DestinationPrefix)) {
            throw 'La subred DEV 172.30.84.0/24 se cruza con una ruta Windows.'
        }
    }
    $image = Get-DevImageMetadata 'docker.io/library/postgres:16'
    if ($image -cnotmatch '^(sha256:[0-9a-f]{64})\|16$') {
        throw 'Falta PostgreSQL 16 oficial local. Si autorizas la descarga, ejecuta docker pull docker.io/library/postgres:16.'
    }
    $imageId = $Matches[1]
    Assert-DevPostgresImage 'docker.io/library/postgres:16' $imageId
    $java = Resolve-DevJava -RequireJdk
    $null = Resolve-DevPathApplication 'node.exe'
    $null = Resolve-DevPathApplication 'npm.cmd'
    return @{ State = $state; ImageId = $imageId; Java = $java; Maven = (Get-DevSetupMavenConfig $Repo) }
}

function New-DevSetupDirectory([string]$Root) {
    $parent = Split-Path -Parent $Root
    if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
    New-Item -ItemType Directory -Path $Root | Out-Null
    $user = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $system = [Security.Principal.SecurityIdentifier]::new('S-1-5-18')
    $security = [Security.AccessControl.DirectorySecurity]::new()
    $security.SetOwner($user)
    $security.SetAccessRuleProtection($true, $false)
    foreach ($sid in @($user, $system)) {
        $rule = [Security.AccessControl.FileSystemAccessRule]::new($sid, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow')
        $security.AddAccessRule($rule)
    }
    Set-Acl -LiteralPath $Root -AclObject $security
    $actual = Get-Acl -LiteralPath $Root
    $rules = @($actual.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier]))
    if (-not $actual.AreAccessRulesProtected -or $actual.GetOwner([Security.Principal.SecurityIdentifier]).Value -ne $user.Value -or
        $rules.Count -ne 2 -or @($rules | Where-Object { $_.IdentityReference -notin @($user,$system) -or $_.IsInherited -or
            $_.AccessControlType -ne 'Allow' -or $_.FileSystemRights -ne 'FullControl' }).Count) {
        throw 'La custodia no tiene la ACL local esperada.'
    }
    New-Item -ItemType Directory -Path (Join-Path $Root 'postgresql'), (Join-Path $Root 'approvals') | Out-Null
}

function Write-DevSetupNewFile([string]$Path, [string]$Content) {
    $bytes = [Text.UTF8Encoding]::new($false).GetBytes($Content)
    try {
        $stream = [IO.File]::Open($Path, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
        try { $stream.Write($bytes, 0, $bytes.Length) } finally { $stream.Dispose() }
    } finally { [Array]::Clear($bytes,0,$bytes.Length) }
}

function ConvertFrom-DevSetupPassword([Security.SecureString]$Value) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
    # Use the exact UTF-16 length so embedded NULs reach the ASCII check unchanged.
    try { return [Runtime.InteropServices.Marshal]::PtrToStringUni($bstr, $Value.Length) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

function Read-DevSetupPasswords([hashtable]$Passwords) {
    foreach ($name in @('CONTROL','OWNER','RUNTIME','ADMIN')) {
        for ($attempt = 1; $attempt -le 3; $attempt++) {
            $value = $null
            $confirm = $null
            $plain = $null
            $confirmation = $null
            $issue = $null
            try {
                $value = Read-Host "Contraseña $name (intento $attempt/3)" -AsSecureString
                $plain = ConvertFrom-DevSetupPassword $value
                if ($plain.Length -lt 12 -or $plain.Length -gt 72) {
                    $issue = 'Longitud inválida. Usa entre 12 y 72 caracteres.'
                } elseif ($plain -cmatch '[^\x21-\x7E]') {
                    $issue = 'Caracteres inválidos. Usa solo ASCII visible, sin espacios.'
                } else {
                    $confirm = Read-Host "Confirma contraseña $name" -AsSecureString
                    $confirmation = ConvertFrom-DevSetupPassword $confirm
                    if (-not [string]::Equals($plain, $confirmation, [StringComparison]::Ordinal)) {
                        $issue = 'Confirmación incorrecta. Ambos valores deben coincidir exactamente.'
                    } else {
                        foreach ($known in $Passwords.Values) {
                            if ([string]::Equals($plain, (ConvertFrom-DevSetupPassword $known), [StringComparison]::Ordinal)) {
                                $issue = 'Contraseña duplicada. Las cuatro credenciales deben ser distintas.'
                                break
                            }
                        }
                        if (-not $issue) {
                            $Passwords[$name] = $value.Copy()
                            break
                        }
                    }
                }
            } finally {
                $plain = $confirmation = $null
                if ($confirm) { $confirm.Dispose() }
                if ($value) { $value.Dispose() }
            }
            if ($attempt -eq 3) { throw "${name}: $issue Se agotaron los tres intentos." }
            Write-Warning "${name}: $issue"
        }
    }
}

function New-DevSetupSecret {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes); return [Convert]::ToBase64String($bytes) }
    finally { $rng.Dispose(); [Array]::Clear($bytes,0,$bytes.Length) }
}

function Confirm-DevSetupValue([string]$Prompt, [string]$Expected) {
    $reply = (Read-Host $Prompt).Trim()
    if ($reply -cne $Expected) { throw 'Operación cancelada o confirmación distinta. No se ejecutarán etapas posteriores.' }
    return $reply
}

function Assert-DevSetupDigest([string]$Path, [string]$Approved) {
    if ($Approved -cnotmatch '^[a-f0-9]{64}$' -or (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant() -cne $Approved) {
        throw 'Los bytes de la propuesta difieren del SHA-256 aprobado.'
    }
}

function Approve-DevSetupDocument([string]$Root, [string]$Name, $Document, [string]$Summary) {
    $path = Join-Path $Root "$Name.json"
    Write-DevSetupNewFile $path ($Document | ConvertTo-Json -Depth 20 -Compress)
    $proposal = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    Write-Host "$Summary SHA-256 propuesto $proposal"
    $approved = Confirm-DevSetupValue "Para autorizar $Name escribe su SHA-256 completo" $proposal
    Assert-DevSetupDigest $path $approved
    Write-DevSetupNewFile (Join-Path $Root "approvals\$Name.sha256") $approved
    return @{ Path = $path; Digest = $approved }
}

function Enter-DevSetupLock {
    $mutex = [Threading.Mutex]::new($false, 'Global\IDENTIPAT-IA-dev-v18-55434')
    try {
        if (-not $mutex.WaitOne(0)) { throw 'Otra instalación DEV está en curso.' }
        return $mutex
    } catch [Threading.AbandonedMutexException] {
        $mutex.ReleaseMutex()
        $mutex.Dispose()
        throw 'Una instalación anterior se interrumpió. Revisa el estado con -Plan.'
    } catch { $mutex.Dispose(); throw }
}

function Build-DevSetupClasspath([string]$Repo, $Preflight) {
    $backend = Join-Path $Repo 'backend'
    $envMap = @{ JAVA_HOME=$Preflight.Java.Home; MAVEN_SKIP_RC='1'; MAVEN_USER_HOME=$Preflight.Maven.Cache; MVNW_REPOURL=[string]$Preflight.Maven.Mirror }
    foreach ($arguments in @('/d /c mvnw.cmd -o -DskipTests package',
        '/d /c mvnw.cmd -o dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/provisioning-lib')) {
        if (-not (Test-Path -LiteralPath $Preflight.Maven.Binary -PathType Leaf)) {
            throw 'La distribución Maven verificada ya no está en la caché. Prepara la distribución antes de continuar.'
        }
        $info = New-DevProcessInfo $env:ComSpec $arguments $backend $envMap
        Invoke-DevSetupProcess $info 'Maven offline' -ShowOutput
    }
}

function New-DevSetupInfrastructure([string]$Root, [string]$ImageId, [Security.SecureString]$ControlPassword) {
    $controlFile = Join-Path $Root 'control-init.secret'
    Write-DevSetupNewFile $controlFile (ConvertFrom-DevSetupPassword $ControlPassword)
    $label = 'identipat.dev.setup=' + [Guid]::NewGuid().ToString()
    $null = Invoke-DevSetupDocker @('network','create','--driver','bridge','--subnet','172.30.84.0/24','identipat_dev_v18_net') 'creación de red'
    foreach ($volume in @('identipat_dev_v18_data','identipat_dev_v18_tls')) {
        $null = Invoke-DevSetupDocker @('volume','create','--label',$label,$volume) 'creación de volumen DEV'
        $owner = Invoke-DevSetupDocker @('volume','inspect','--format','{{index .Labels "identipat.dev.setup"}}',$volume) 'verificación del volumen nuevo'
        if ("identipat.dev.setup=$owner" -cne $label) { throw 'El volumen DEV ya existe y no pertenece a este intento.' }
    }
    $certCommand = 'umask 077; test ! -e /cert/server.key; test ! -e /cert/server.crt; openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 365 -subj /CN=localhost -addext subjectAltName=DNS:localhost,IP:127.0.0.1 -keyout /cert/server.key -out /cert/server.crt; openssl x509 -in /cert/server.crt -noout -checkend 86400 -checkhost localhost -checkip 127.0.0.1; chown postgres:postgres /cert/server.key /cert/server.crt; chmod 600 /cert/server.key; chmod 644 /cert/server.crt'
    $null = Invoke-DevSetupDocker @('run','--rm','--pull','never','--network','none','--tmpfs','/var/lib/postgresql/data','--user','root',
        '--mount','type=volume,source=identipat_dev_v18_tls,target=/cert','--entrypoint','sh',$ImageId,'-ec',$certCommand) 'generación del certificado local'
    Assert-DevSetupBind
    # Docker owns the actual exclusive loopback publication. Failure stops the setup.
    $null = Invoke-DevSetupDocker @('run','-d','--pull','never','--name','identipat_dev_v18_pg','--restart','unless-stopped',
        '--network','identipat_dev_v18_net','--ip','172.30.84.10','-p','127.0.0.1:55434:55434/tcp',
        '--mount','type=volume,source=identipat_dev_v18_data,target=/var/lib/postgresql/data',
        '--mount','type=volume,source=identipat_dev_v18_tls,target=/cert,readonly',
        '--mount',"type=bind,source=$controlFile,target=/run/secrets/control,readonly",
        '-e','POSTGRES_USER=identipat_v18_control','-e','POSTGRES_DB=postgres','-e','POSTGRES_PASSWORD_FILE=/run/secrets/control',
        '-e','POSTGRES_INITDB_ARGS=--auth=scram-sha-256',$ImageId,
        '-p','55434','-c','ssl=on','-c','ssl_cert_file=/cert/server.crt','-c','ssl_key_file=/cert/server.key') 'inicio del PostgreSQL nuevo'
    $cert = Invoke-DevSetupDocker @('exec','identipat_dev_v18_pg','cat','/cert/server.crt') 'lectura de CA pública'
    $readOnlyTls = Invoke-DevSetupDocker @('container','inspect','--format',
        '{{range .Mounts}}{{if eq .Destination "/cert"}}{{.Name}}|{{.RW}}{{end}}{{end}}',
        'identipat_dev_v18_pg') 'verificación del montaje TLS'
    if ($readOnlyTls -cne 'identipat_dev_v18_tls|false') { throw 'El montaje TLS de la instancia debe ser solo lectura.' }
    Write-DevSetupNewFile (Join-Path $Root 'postgresql\root.crt') ($cert + "`n")
    Assert-DevDatabase $Root
}

function Wait-DevSetupPostgres {
    $deadline = [DateTime]::UtcNow.AddSeconds(90)
    do {
        try {
            $null = Invoke-DevSetupDocker @('exec','identipat_dev_v18_pg','pg_isready','-q','-h','127.0.0.1','-p','55434','-d','postgres','-U','identipat_v18_control','-t','2') 'espera inicial PostgreSQL'
            return
        } catch {
            if ([DateTime]::UtcNow -ge $deadline) { throw 'PostgreSQL no quedó listo en 90 segundos. Conserva el contenedor para diagnóstico.' }
            Start-Sleep -Seconds 2
        }
    } while ($true)
}

function New-DevSetupRoles([hashtable]$Passwords) {
    $command = 'PGPASSWORD=$(cat /run/secrets/control); export PGPASSWORD; exec psql -X -q -w -v ON_ERROR_STOP=1 -p 55434 -U identipat_v18_control -d postgres "$@"'
    $prefix = @('exec','-i','identipat_dev_v18_pg','sh','-ec',$command,'dev-roles')
    $sql = 'BEGIN; CREATE ROLE identipat_v18_owner LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS; CREATE ROLE identipat_v18_runtime LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS; COMMIT;'
    $null = Invoke-DevSetupDocker ($prefix + @('-c',$sql)) 'creación exclusiva de roles'
    foreach ($account in @('OWNER','RUNTIME')) {
        $plain = ConvertFrom-DevSetupPassword $Passwords[$account]
        try {
            $role = 'identipat_v18_' + $account.ToLowerInvariant()
            # psql encrypts the password locally. With docker exec -i and no TTY it reads the two prompts from stdin.
            $null = Invoke-DevSetupDocker ($prefix + @('-c',"\password $role")) "asignación segura $account" -InputText "$plain`n$plain`n"
        } finally { $plain = $null }
    }
}

function Invoke-DevSetupJava($Context, [string[]]$Arguments, [hashtable]$Environment, [string]$Stage) {
    $Environment.APPDATA = $Context.Root
    $info = New-DevProcessInfo $Context.Java (Join-DevSetupArgs (@('-cp','target/classes;target/provisioning-lib/*') + $Arguments)) (Join-Path $Context.Repo 'backend') $Environment
    try { return Invoke-DevSetupProcess $info $Stage }
    finally { $Environment.Clear() }
}

function Invoke-DevSetupCli($Context, [string]$Action, $Target, [string]$Receipt, [hashtable]$Passwords, $Manifest, $Open) {
    Assert-DevSetupDigest $Target.Path $Target.Digest
    $inputs = @{ IDENTIPAT_APPROVED_TARGET_SHA256=$Target.Digest }
    $arguments = @('com.mnk.identipatia.provisioning.ProvisioningCli',$Action,$Target.Path,$Receipt)
    if ($Action -eq 'create' -and (Test-Path -LiteralPath $Receipt)) { throw 'El recibo ya existe.' }
    try {
        $inputs.IDENTIPAT_MIGRATOR_PASSWORD = ConvertFrom-DevSetupPassword $Passwords.OWNER
        if ($Action -eq 'create') { $inputs.IDENTIPAT_CONTROL_PASSWORD = ConvertFrom-DevSetupPassword $Passwords.CONTROL }
        if ($Action -in @('bootstrap','open')) {
            Assert-DevSetupDigest $Manifest.Path $Manifest.Digest
            $inputs.IDENTIPAT_APPROVED_MANIFEST_SHA256 = $Manifest.Digest
            $inputs.IDENTIPAT_ADMIN_PASSWORD = ConvertFrom-DevSetupPassword $Passwords.ADMIN
            if ($Action -eq 'open') {
                Assert-DevSetupDigest $Open.Path $Open.Digest
                $arguments += $Open.Path
                $inputs.IDENTIPAT_APPROVED_OPEN_SHA256 = $Open.Digest
            }
            $arguments += $Manifest.Path
        }
        $null = Invoke-DevSetupJava $Context $arguments $inputs "CLI D.4 $Action"
    } finally { $inputs.Clear() }
}

function Invoke-DevSetupProbe($Context, [string]$Phase, [Security.SecureString]$Password, [long]$Oid = 0, $Open) {
    $inputs = @{}
    try {
        $inputs.DB_PASSWORD = ConvertFrom-DevSetupPassword $Password
        if ($Phase -eq 'runtime') {
            $inputs.IDENTIPAT_ENV = 'E_ISOLATED'
            $inputs.IDENTIPAT_OPEN_AUTH_PATH = $Open.Path
            $inputs.IDENTIPAT_OPEN_AUTH_SHA256 = $Open.Digest
            $inputs['SPRING_DATASOURCE_URL'] = 'jdbc:postgresql://127.0.0.1:55434/identipat_dev_v18?sslmode=verify-full&targetServerType=primary'
            $inputs['SPRING_DATASOURCE_USERNAME'] = 'identipat_v18_runtime'
            $inputs['SPRING_DATASOURCE_PASSWORD'] = $inputs.DB_PASSWORD
            $inputs['SPRING_DATASOURCE_DRIVER_CLASS_NAME'] = 'org.postgresql.Driver'
        }
        return Invoke-DevSetupJava $Context @((Join-Path $Context.Repo 'scripts\DevV18SetupProbe.java'),$Phase,([string]$Oid)) $inputs "verificación JDBC $Phase"
    } finally { $inputs.Clear() }
}

function Initialize-DevSetupEnv([string]$Repo) {
    $path = Join-Path $Repo '.env'
    & git -C $Repo check-ignore --quiet -- .env
    if ($LASTEXITCODE -ne 0) { throw '.env debe estar ignorado por Git antes de escribir configuración local.' }
    if (Test-Path -LiteralPath $path) {
        $item = Get-Item -LiteralPath $path -Force
        if ($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw '.env existente debe ser un archivo local sin enlace.'
        }
        $utf8 = [Text.UTF8Encoding]::new($false, $true)
        $content = $utf8.GetString([IO.File]::ReadAllBytes($path)).TrimStart([char]0xFEFF)
        if ($content.Contains([char]0)) { throw 'Usa UTF-8 para editar .env local.' }
        $missing = @(@('JWT_SECRET','STANDARD_SESSION_PEPPER') | Where-Object { $content -notmatch "(?im)^[ \t]*$_[ \t]*=" })
        if ($missing.Count -and (Read-Host 'Para agregar solo las claves JWT/session ausentes a .env escribe AGREGAR CLAVES') -ceq 'AGREGAR CLAVES') {
            $stream = [IO.File]::Open($path,[IO.FileMode]::Open,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
            try {
                $reader = [IO.StreamReader]::new($stream,$utf8,$false,1024,$true)
                try { $current = $reader.ReadToEnd().TrimStart([char]0xFEFF) } finally { $reader.Dispose() }
                if ($current -cne $content) { throw '.env cambió durante la confirmación. Revisa sus claves manualmente.' }
                $writer = [IO.StreamWriter]::new($stream,$utf8,1024,$true)
                try {
                    $null = $stream.Seek(0,[IO.SeekOrigin]::End)
                    foreach ($name in $missing) { $writer.WriteLine("`n$name=$(New-DevSetupSecret)") }
                } finally { $writer.Dispose() }
            } finally { $stream.Dispose(); $content = $null; $current = $null }
        }
        Write-Host 'Se conservan las claves existentes. Completa manualmente los valores vacíos y la configuración funcional que falte.'
        return
    }
    if ((Read-Host 'Para crear un .env DEV ignorado con secretos JWT y session nuevos, escribe CREAR ENV') -cne 'CREAR ENV') {
        Write-Host 'Prepara .env manualmente antes de usar el launcher.'
        return
    }
    $content = [IO.File]::ReadAllText((Join-Path $Repo '.env.example'))
    $content = [regex]::Replace($content, '(?m)^JWT_SECRET=[^\r\n]*', "JWT_SECRET=$(New-DevSetupSecret)")
    $content = [regex]::Replace($content, '(?m)^STANDARD_SESSION_PEPPER=[^\r\n]*', "STANDARD_SESSION_PEPPER=$(New-DevSetupSecret)")
    $content = [regex]::Replace($content, '(?m)^IDENTIPAT_AI_ENABLED=[^\r\n]*', 'IDENTIPAT_AI_ENABLED=false')
    try { Write-DevSetupNewFile $path $content } finally { $content = $null }
    Write-Host '.env DEV creado con IA desactivada. Configura tu proveedor y credenciales antes de habilitarla.'
}

function Invoke-DevSetup([string]$Repo, [string]$Root, [switch]$Plan) {
    Write-Host '1/6 Preflight DEV V18'
    & git --no-optional-locks -C $Repo rev-parse --verify HEAD
    if ($LASTEXITCODE -ne 0) { throw 'Se necesita una copia Git de IDENTIPAT-IA.' }
    $preflight = Get-DevSetupPreflight $Repo $Root
    Write-Host "Estado DEV: $($preflight.State)"
    if ($preflight.State -eq 'EXISTENTE') {
        Write-Host 'Los recursos ya existen. Si esta instalación ya fue verificada, usa el launcher cotidiano.'
        return
    }
    if ($preflight.State -ne 'NUEVO') { throw 'Hay una instalación parcial o colisión. Diagnostica los recursos existentes antes de continuar.' }
    Write-Host "Destino local identipat_dev_v18, puerto 127.0.0.1:55434, PostgreSQL escucha en 55434. Imagen $($preflight.ImageId)."
    if (-not $preflight.Maven.Available) {
        Write-Host 'Falta la distribución Maven Wrapper en caché. Prepara Maven y las dependencias de forma explícita según el runbook.'
        if (-not $Plan) { throw 'Maven Wrapper offline no disponible.' }
    }
    if ($Plan) { return }

    $lock = Enter-DevSetupLock
    $passwords = @{}
    $stage = 'confirmación'
    try {
        $imageId = $preflight.ImageId
        $null = Confirm-DevSetupValue "Para crear exclusivamente identipat_dev_v18 en 127.0.0.1:55434 con la imagen mostrada escribe identipat_dev_v18 $imageId" "identipat_dev_v18 $imageId"
        Read-DevSetupPasswords $passwords
        $checked = Get-DevSetupPreflight $Repo $Root
        if ($checked.State -ne 'NUEVO' -or $checked.ImageId -cne $imageId -or -not $checked.Maven.Available) {
            throw 'El destino o los requisitos cambiaron desde la autorización.'
        }
        $stage = 'classpath offline'
        Build-DevSetupClasspath $Repo $checked
        $stage = 'infraestructura'
        $checked = Get-DevSetupPreflight $Repo $Root
        if ($checked.State -ne 'NUEVO' -or $checked.ImageId -cne $imageId) { throw 'El destino cambió durante la preparación.' }
        Write-Host '2/6 Infraestructura nueva, TLS y roles'
        New-DevSetupDirectory $Root
        Write-DevSetupNewFile (Join-Path $Root 'postgres-image.id') $imageId
        New-DevSetupInfrastructure $Root $imageId $passwords.CONTROL
        Wait-DevSetupPostgres
        $context = @{ Repo=$Repo; Root=$Root; Java=$checked.Java.Executable }
        $address = Invoke-DevSetupProbe $context 'maintenance' $passwords.CONTROL
        if ($address -cne '172.30.84.10/32') { throw 'La identidad TLS observada no coincide con la IP dedicada.' }
        New-DevSetupRoles $passwords
        $null = Invoke-DevSetupProbe $context 'roles' $passwords.CONTROL
        $stage = 'target y create'
        Write-Host '3/6 Aprobación de target y migración D.4'
        $operation = [Guid]::NewGuid().ToString()
        $reference = "DEV-LOCAL/$operation"
        $targetDocument = [ordered]@{ environment='E_ISOLATED'; host='127.0.0.1'; port=55434; database='identipat_dev_v18'
            maintenanceDatabase='postgres'; controlRole='identipat_v18_control'; migratorRole='identipat_v18_owner'
            runtimeRole='identipat_v18_runtime'; operationId=$operation; approvalReference=$reference; expectedServerAddress=$address }
        $target = Approve-DevSetupDocument $Root 'target' $targetDocument "Crear y migrar V1–V18 en identipat_dev_v18, operación $operation."
        $receipt = Join-Path $Root 'receipt.json'
        Assert-DevDatabase $Root
        Invoke-DevSetupCli $context 'create' $target $receipt $passwords
        $observed = Get-Content -LiteralPath $receipt -Raw | ConvertFrom-Json
        if ($observed.operationId -ne $operation -or $observed.environment -ne 'E_ISOLATED' -or
            $observed.database -ne 'identipat_dev_v18' -or $observed.address -cne $address -or
            $observed.port -ne 55434 -or [long]$observed.oid -le 0) { throw 'El recibo CLI no corresponde al target aprobado.' }
        $oid = [long]$observed.oid
        $null = Invoke-DevSetupProbe $context 'migrated' $passwords.OWNER $oid
        $stage = 'manifest y ACL'
        Write-Host '4/6 Aprobación de siembra sintética y preparación de ACL'
        $fixturePath = Join-Path $Root 'fixture-content.json'
        $null = & (Join-Path $PSScriptRoot 'e-fixture-build.ps1') -OutputPath $fixturePath
        $fixture = Get-Content -LiteralPath $fixturePath -Raw -Encoding UTF8 | ConvertFrom-Json
        $manifestDocument = [ordered]@{ operationId=$operation; environment='E_ISOLATED'; approvalReference=$reference
            sourceReference='LOCAL_DEV_SYNTHETIC_F2_BD_01F'; sourceVersion='1.0'; fixture=$true
            guides=$fixture.guides; disclaimer=$fixture.disclaimer; legal=$fixture.legal; admin=$fixture.admin }
        $manifest = Approve-DevSetupDocument $Root 'manifest' $manifestDocument "Sembrar contenido sintético y preparar ACL para OID $oid."
        Assert-DevDatabase $Root
        Invoke-DevSetupCli $context 'bootstrap' $target $receipt $passwords $manifest
        Invoke-DevSetupCli $context 'prepare-permissions' $target $receipt $passwords
        $null = Invoke-DevSetupProbe $context 'seeded' $passwords.OWNER $oid
        $stage = 'open'
        Write-Host '5/6 Aprobación de apertura y verificación runtime'
        $openDocument = [ordered]@{ operationId=$operation; environment='E_ISOLATED'; database='identipat_dev_v18'; oid=$oid
            address=$address; port=55434; runtimeRole='identipat_v18_runtime'; bootstrapManifestSha256=$manifest.Digest
            approvalReference="$reference/open" }
        $open = Approve-DevSetupDocument $Root 'open-authorization' $openDocument "Abrir CONNECT runtime para OID $oid y manifiesto $($manifest.Digest)."
        Assert-DevDatabase $Root
        Invoke-DevSetupCli $context 'open' $target $receipt $passwords $manifest $open
        $null = Invoke-DevSetupProbe $context 'runtime' $passwords.RUNTIME $oid $open
        $stage = 'entrega local'
        Write-Host '6/6 Entrega para los launchers'
        Assert-DevSetupDigest $open.Path $open.Digest
        Write-DevSetupNewFile (Join-Path $Root 'idempotency-hmac.secret') (New-DevSetupSecret)
        Write-DevSetupNewFile (Join-Path $Root 'open-authorization.sha256') $open.Digest
        $null = Read-DevPrivateInputs $Root $Repo
        Write-DevSetupNewFile (Join-Path $Root 'setup-complete.txt') "OID=$oid PORT=55434 MIGRATIONS=18 SEED=18 TLS=verified RUNTIME_GATE=verified"
        Initialize-DevSetupEnv $Repo
        Write-Host "BD DEV lista en 127.0.0.1:55434, OID $oid. 18 migraciones, 18 filas iniciales, ACL, TLS y gate verificados."
        Write-Host 'Para uso cotidiano ejecuta run-dev-hot-reload-ps51.ps1 o run-backend-dev-ps51.ps1 desde scripts.'
    } catch {
        Write-Warning "Setup detenido en $stage. Si se crearon recursos, consérvalos y consulta -Plan antes de diagnosticar."
        throw
    } finally {
        foreach ($password in $passwords.Values) { $password.Dispose() }
        $passwords.Clear()
        $lock.ReleaseMutex()
        $lock.Dispose()
    }
}

# Dot-sourcing exposes functions for the pure setup tests.
if ($MyInvocation.InvocationName -ne '.') {
    $repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
    Invoke-DevSetup $repoRoot (Join-Path $env:LOCALAPPDATA 'IDENTIPAT-IA\dev-v18') -Plan:$Plan
}
