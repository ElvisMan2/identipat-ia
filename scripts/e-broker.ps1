param(
    [Parameter(Mandatory)][string]$ScopePath,
    [Parameter(Mandatory)][string]$ApprovedScopeSha256,
    [Parameter(Mandatory)][string]$ApprovalId,
    [Parameter(Mandatory)][string]$FixturePath,
    [Parameter(Mandatory)][ValidateSet('target','manifest','open')][string]$Phase,
    [Parameter(Mandatory)][ValidatePattern('^[a-z0-9_]{1,32}$')][string]$Scenario
)

$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Force
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\', '/')

function Read-ExternalJson([string]$Path) {
    $item = Get-Item -LiteralPath $Path -ErrorAction Stop
    if ($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'External input must be a regular file' }
    for ($part = $item.Directory; $null -ne $part; $part = $part.Parent) {
        if ($part.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'External input reparse path forbidden' }
    }
    $full = [IO.Path]::GetFullPath($item.FullName)
    if ($full.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase) -or $full.Equals($repoRoot, [StringComparison]::OrdinalIgnoreCase)) { throw 'External input inside repository' }
    $bytes = [IO.File]::ReadAllBytes($full)
    $parsed = [Text.Json.JsonDocument]::Parse([Text.Encoding]::UTF8.GetString($bytes))
    try { Assert-NoDuplicateJson $parsed.RootElement } finally { $parsed.Dispose() }
    return @{ bytes=$bytes; hash=(Get-ESha256 $bytes); value=([Text.Encoding]::UTF8.GetString($bytes) | ConvertFrom-Json -AsHashtable -DateKind String -Depth 30) }
}

function Assert-NoDuplicateJson([Text.Json.JsonElement]$Element) {
    if ($Element.ValueKind -eq [Text.Json.JsonValueKind]::Object) {
        $names = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach ($property in $Element.EnumerateObject()) {
            if (-not $names.Add($property.Name)) { throw 'Duplicate JSON field' }
            Assert-NoDuplicateJson $property.Value
        }
    } elseif ($Element.ValueKind -eq [Text.Json.JsonValueKind]::Array) {
        foreach ($child in $Element.EnumerateArray()) { Assert-NoDuplicateJson $child }
    }
}

function Invoke-Docker([string[]]$Arguments) {
    $output = @(& docker @Arguments 2>&1)
    if ($LASTEXITCODE -ne 0) { throw 'Independent Docker observation failed' }
    return ($output -join "`n").Trim()
}

function Invoke-Psql([string]$ContainerId, [string]$Database, [string]$Sql) {
    $output = Invoke-Docker -Arguments @('exec','--user','postgres',$ContainerId,'psql','-X','-A','-t','-v','ON_ERROR_STOP=1','-U','d5_control','-d',$Database,'-c',$Sql)
    if ($output -match "`n") { throw 'Unexpected independent SQL rows' }
    return $output
}

function Get-DbRows([string]$ContainerId, [string]$Database, [string]$Table) {
    if ($Table -cnotmatch '^[A-Z_]+$') { throw 'Table identifier invalid' }
    # ASCII transport keeps PostgreSQL UTF-8 bytes intact across native console code pages.
    $hex = Invoke-Psql $ContainerId $Database "SELECT encode(convert_to(COALESCE(jsonb_agg(to_jsonb(t))::text,'[]'),'UTF8'),'hex') FROM `"USR_IDENTIPAT_IA`".`"$Table`" t"
    return @(Convert-EDbRows $hex)
}

function Assert-BootstrapRows([string]$ContainerId, [string]$Database, $Fixture) {
    $guides = @(Get-DbRows $ContainerId $Database 'TC_GUIA_PROTECCION')
    if ($guides.Count -ne 7) { throw 'Independent guide count differs' }
    foreach ($guide in $Fixture.guides) {
        $matching = @($guides | Where-Object { $_.UU_ID_GUIA -ceq $guide.id })
        if ($matching.Count -ne 1) { throw 'Approved guide ID differs' }
        Assert-DbFields 'TC_GUIA_PROTECCION' $matching[0] $guide @{ VC_TIPO_PROTECCION='type'; NU_VERSION='version'; VC_ESTADO='status'; VC_DESCRIPCION_CORTA='description'; CL_CONTENIDO_PASOS_HTML='html'; CH_HASH_CONTENIDO='sha256' }
        if ($matching[0].VC_USR_INS -cne 'BST:GUIDE_BOOTSTRAP' -or $null -ne $matching[0].VC_USR_UPD) { throw 'Guide actor differs' }
    }
    $counters = @(Get-DbRows $ContainerId $Database 'TG_CONTADOR_VERSION_GUIA')
    if ($counters.Count -ne 7) { throw 'Guide counter count differs' }
    foreach ($guide in $Fixture.guides) {
        $matching = @($counters | Where-Object { $_.VC_TIPO_PROTECCION -ceq $guide.type })
        if ($matching.Count -ne 1 -or $matching[0].VC_USR_INS -cne 'BST:GUIDE_BOOTSTRAP') { throw 'Guide counter differs' }
        Assert-DbFields 'TG_CONTADOR_VERSION_GUIA' $matching[0] @{ nextVersion=([long]$guide.version + 1) } @{ NU_SIGUIENTE_VERSION='nextVersion' }
    }
    $disclaimer = @(Get-DbRows $ContainerId $Database 'TG_AVISO_REPORTE')
    if ($disclaimer.Count -ne 1) { throw 'Disclaimer count differs' }
    Assert-DbFields 'TG_AVISO_REPORTE' $disclaimer[0] $Fixture.disclaimer @{ UU_ID_AVISO='id'; NU_VERSION='version'; VC_TITULO='title'; CL_CONTENIDO='content'; CH_HASH_CONTENIDO='sha256' }
    if ($disclaimer[0].VC_ESTADO -cne 'ACTIVE' -or $disclaimer[0].VC_USR_INS -cne 'BST:REPORT_BOOTSTRAP') { throw 'Disclaimer state differs' }
    $legal = @(Get-DbRows $ContainerId $Database 'TG_DOCUMENTO_LEGAL')
    $history = @(Get-DbRows $ContainerId $Database 'TH_DOCUMENTO_LEGAL')
    if ($legal.Count -ne 1 -or $history.Count -ne 1) { throw 'Legal count differs' }
    Assert-DbFields 'TG_DOCUMENTO_LEGAL' $legal[0] $Fixture.legal @{ UU_ID_DOCUMENTO_LEGAL='id'; VC_TITULO='title'; CL_CONTENIDO_HTML='html'; CH_HASH_CONTENIDO='sha256' }
    Assert-DbFields 'TH_DOCUMENTO_LEGAL' $history[0] $Fixture.legal @{ VC_TITULO='title'; CL_CONTENIDO_HTML='html'; CH_HASH_CONTENIDO='sha256' }
    if ($legal[0].VC_USR_INS -cne 'BST:LEGAL_BOOTSTRAP' -or $history[0].VC_USR_INS -cne 'BST:LEGAL_BOOTSTRAP') { throw 'Legal actor differs' }
    $admins = @(Get-DbRows $ContainerId $Database 'TM_USUARIO')
    if ($admins.Count -ne 1) { throw 'ADMIN count differs' }
    Assert-DbFields 'TM_USUARIO' $admins[0] $Fixture.admin @{ VC_NOMBRES='firstName'; VC_APELLIDO_PATERNO='paternalLastName'; VC_APELLIDO_MATERNO='maternalLastName'; VC_TIPO_DOCUMENTO='documentType'; VC_DOCUMENTO_IDENTIDAD='document'; VC_GENERO='gender'; VC_CORREO='email'; VC_CELULAR='phone'; VC_PROFESION='profession' }
    if ($admins[0].VC_TIPO_USUARIO -cne 'ADMIN' -or $admins[0].VC_ESTADO -cne 'A' -or $admins[0].VC_USR_INS -cne 'BST:ADMIN_PROVISIONING' -or $admins[0].VC_CLAVE -cnotmatch '^\$2[aby]\$') { throw 'ADMIN state differs' }
}

function Test-PostgresTls([string]$ContainerId, [string]$TcpHost, [int]$Port) {
    $pem = Invoke-Docker -Arguments @('exec',$ContainerId,'cat','/tmp/d5-server.crt')
    $rootCertificate = [Security.Cryptography.X509Certificates.X509Certificate2]::CreateFromPem($pem)
    $client = [Net.Sockets.TcpClient]::new()
    $tls = $null
    $chainPolicy = $null
    try {
        $client.Connect([Net.IPAddress]::Parse('127.0.0.1'),$Port)
        $client.ReceiveTimeout=5000; $client.SendTimeout=5000
        $stream = $client.GetStream()
        [byte[]]$sslRequest = @(0,0,0,8,4,210,22,47)
        $stream.Write($sslRequest)
        if ($stream.ReadByte() -ne [int][char]'S') { throw 'PostgreSQL TCP did not accept TLS' }
        $chainPolicy = [Security.Cryptography.X509Certificates.X509ChainPolicy]::new()
        $chainPolicy.TrustMode=[Security.Cryptography.X509Certificates.X509ChainTrustMode]::CustomRootTrust
        $chainPolicy.CustomTrustStore.Add($rootCertificate)
        $chainPolicy.RevocationMode=[Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
        $options = [Net.Security.SslClientAuthenticationOptions]::new()
        $options.TargetHost=$TcpHost
        $options.CertificateChainPolicy=$chainPolicy
        $options.CertificateRevocationCheckMode=[Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
        $tls = [Net.Security.SslStream]::new($stream,$false)
        $tls.ReadTimeout=5000; $tls.WriteTimeout=5000
        $tls.AuthenticateAsClient($options)
        $observed = [Security.Cryptography.X509Certificates.X509Certificate2]::new($tls.RemoteCertificate)
        try {
            if (-not [Security.Cryptography.CryptographicOperations]::FixedTimeEquals($observed.RawData,$rootCertificate.RawData)) { throw 'TCP certificate differs from Docker certificate' }
        } finally { $observed.Dispose() }
        return $true
    } finally {
        if ($null -ne $tls) { $tls.Dispose() }
        $client.Dispose()
        $rootCertificate.Dispose()
    }
}

function Get-IndependentProof($Scope, [string]$Database) {
    if ($env:DOCKER_HOST -or $env:DOCKER_CONTEXT -or $env:TESTCONTAINERS_HOST_OVERRIDE) { throw 'Docker overrides forbidden' }
    $context = Invoke-Docker -Arguments @('context','show')
    if ($context -cne $Scope.dockerContext) { throw 'Docker context differs' }
    $ids = @((Invoke-Docker -Arguments @('ps','--filter',"publish=$($Scope.port)",'--no-trunc','-q')) -split "`n" | Where-Object { $_ })
    if ($ids.Count -ne 1) { throw 'Destination container is not unique' }
    $id = $ids[0]
    if ($id -cnotmatch '^[0-9a-f]{64}$') { throw 'Container identity invalid' }
    $item = Convert-EContainerInspect (Invoke-Docker -Arguments @('inspect',$id))
    $bindings = @($item.NetworkSettings.Ports["$($Scope.port)/tcp"])
    if ($bindings.Count -ne 1 -or $bindings[0].HostIp -cne '127.0.0.1' -or [int]$bindings[0].HostPort -ne $Scope.port -or $item.Image -cne $Scope.imageId) { throw 'Image or loopback binding differs' }
    if ($Scope.purpose -ceq 'E_HISTORICAL' -and
        @($item.NetworkSettings.Ports.Values | ForEach-Object { $_ } | Where-Object { $null -ne $_ }).Count -ne 1) {
        throw 'Historical container has additional published endpoints'
    }
    $addresses = @($item.NetworkSettings.Networks.Values | ForEach-Object { $_.IPAddress } | Where-Object { $_ })
    if ($addresses.Count -ne 1) { throw 'Container address ambiguous' }
    $certificateHost = (Invoke-Docker -Arguments @('exec',$id,'openssl','x509','-in','/tmp/d5-server.crt','-noout','-checkhost','localhost')) -match 'does match'
    $certificateIp = (Invoke-Docker -Arguments @('exec',$id,'openssl','x509','-in','/tmp/d5-server.crt','-noout','-checkip','127.0.0.1')) -match 'does match'
    $certificateChain = (Invoke-Docker -Arguments @('exec',$id,'openssl','verify','-CAfile','/tmp/d5-server.crt','/tmp/d5-server.crt')) -match ': OK$'
    $tcpTls = Test-PostgresTls $id $Scope.host $Scope.port
    $tls = Invoke-Psql $id 'postgres' 'SHOW ssl'
    $control = Invoke-Psql $id 'postgres' 'SELECT current_user'
    $oid = Invoke-Psql $id 'postgres' "SELECT COALESCE((SELECT oid FROM pg_database WHERE datname='$Database'),0)"
    $exists = [long]$oid -gt 0
    $migrator = ''; $runtime = ''; $history = 0; $tableCount = 0; $empty = $false; $operationalEmpty = $true; $bootstrapCount = 0; $connect = $false
    if ($exists) {
        $migrator = Invoke-Psql $id 'postgres' "SELECT CASE WHEN EXISTS(SELECT 1 FROM pg_roles WHERE rolname='d5_migrator') THEN 'd5_migrator' ELSE '' END"
        $runtime = Invoke-Psql $id 'postgres' "SELECT CASE WHEN EXISTS(SELECT 1 FROM pg_roles WHERE rolname='d5_runtime') THEN 'd5_runtime' ELSE '' END"
        $history = [int](Invoke-Psql $id $Database 'SELECT count(*) FROM public.flyway_schema_history WHERE success')
        $tableCount = [int](Invoke-Psql $id $Database "SELECT count(*) FROM information_schema.tables WHERE table_schema='USR_IDENTIPAT_IA' AND table_type='BASE TABLE'")
        $tables = @(Get-Content -LiteralPath (Join-Path $repoRoot 'backend/src/test/resources/provisioning/e/v18-audit-writers.tsv') | ForEach-Object { ($_ -split "`t")[0] })
        if ($tables.Count -ne 19 -or @($tables | Where-Object { $_ -cnotmatch '^[A-Z_]+$' }).Count -ne 0) { throw 'Broker table inventory invalid' }
        $counts = @{}
        foreach ($table in $tables) { $counts[$table] = [int](Invoke-Psql $id $Database "SELECT count(*) FROM `"USR_IDENTIPAT_IA`".`"$table`"") }
        $empty = @($counts.Values | Where-Object { $_ -ne 0 }).Count -eq 0
        $required = @{ TM_USUARIO=1; TG_CONTADOR_VERSION_GUIA=7; TC_GUIA_PROTECCION=7; TG_AVISO_REPORTE=1; TG_DOCUMENTO_LEGAL=1; TH_DOCUMENTO_LEGAL=1 }
        foreach ($table in $required.Keys) { if ($counts[$table] -eq $required[$table]) { $bootstrapCount++ } }
        foreach ($table in $tables) { if (-not $required.ContainsKey($table) -and $counts[$table] -ne 0) { $operationalEmpty = $false } }
        $connect = (Invoke-Psql $id 'postgres' "SELECT has_database_privilege('d5_runtime','$Database','CONNECT')") -ceq 't'
    }
    return @{ containerId=$id; imageId=$item.Image; context=$context; host=$Scope.host; hostPort=[int]$bindings[0].HostPort; bindAddress=$bindings[0].HostIp; serverAddress=($addresses[0] + '/32'); certificateHost=([bool]$certificateHost -and [bool]$certificateChain); certificateIp=([bool]$certificateIp -and [bool]$certificateChain); tlsEnabled=($tls -ceq 'on' -and $tcpTls); databaseExists=$exists; database=$(if($exists){$Database}else{''}); oid=[long]$oid; controlRole=$control; migratorRole=$migrator; runtimeRole=$runtime; historyCount=$history; tableCount=$tableCount; emptyTables=$empty; operationalEmpty=$operationalEmpty; bootstrapCount=$bootstrapCount; runtimeConnect=$connect }
}

function Write-NewFile([string]$Path, [byte[]]$Bytes) {
    $directory = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $directory -PathType Container)) { [IO.Directory]::CreateDirectory($directory) | Out-Null }
    for ($part = Get-Item -LiteralPath $directory; $null -ne $part; $part = $part.Parent) {
        if ($part.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Custody reparse path forbidden' }
    }
    $stream = [IO.File]::Open($Path, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try { $stream.Write($Bytes); $stream.Flush($true) } finally { $stream.Dispose() }
}

try {
    $scopeInput = Read-ExternalJson $ScopePath
    if ($scopeInput.hash -cne $ApprovedScopeSha256) { throw 'Scope bytes differ from external approval' }
    $scope = $scopeInput.value
    Assert-EScope $scope $ApprovedScopeSha256 $ApprovalId ([datetimeoffset]::UtcNow)
    Assert-ECustody $scope $repoRoot
    Assert-EProvisioningSources $scope $repoRoot
    if ($scope.purpose -ceq 'FLYWAY_LOCK_PILOT' -and
        ((Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-maven-lock-pilot.ps1') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.pilotRunnerSha256 -or
         (Get-FileHash -LiteralPath (Join-Path $repoRoot 'backend/src/test/java/com/mnk/identipatia/provisioning/e/FlywayLockPilotIT.java') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.pilotTestSha256)) { throw 'Pilot source differs' }
    $dockerCli = (Get-Command docker -ErrorAction Stop).Source
    if ($dockerCli -cne $scope.dockerCliPath -or (Get-FileHash -LiteralPath $dockerCli -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.dockerCliSha256) { throw 'Docker CLI differs from approved scope' }
    if ((Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'e-broker-core.psm1') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.brokerCoreSha256 -or (Get-FileHash -LiteralPath $PSCommandPath -Algorithm SHA256).Hash.ToLowerInvariant() -cne $scope.brokerCliSha256) { throw 'Broker source differs from approved scope' }
    if ((& git rev-parse HEAD).Trim() -cne $scope.commit) { throw 'Commit differs from scope' }
    $fixtureInput = Read-ExternalJson $FixturePath
    if ($fixtureInput.hash -cne $scope.fixtureSha256) { throw 'Fixture differs from scope' }
    $entry = @($scope.scenarios | Where-Object { $_.name -ceq $Scenario })
    if ($entry.Count -ne 1 -or ($entry[0].kind -cin @('V17','PILOT','HISTORICAL') -and $Phase -cne 'target')) { throw 'Scenario/phase outside scope' }
    $base = $scope.approvalRoot; $digestBase = $scope.digestRoot; $secretBase = $scope.secretRoot; $receiptBase = $scope.receiptRoot
    $scenarioDir = Join-Path $base $Scenario
    $digestDir = Join-Path $digestBase $Scenario
    $secretDir = Join-Path $secretBase $Scenario
    $receiptDir = Join-Path $receiptBase $Scenario
    $observationName = @{ target='01-target-observation.json'; manifest='02-provisioned-observation.json'; open='03-open-observation.json' }[$Phase]
    $observationInput = Read-ExternalJson (Join-Path $scenarioDir $observationName)
    Assert-EObservation $observationInput.value $Phase $Scenario
    $prior = $null
    if ($Phase -ne 'target') {
        $priorPath = Join-Path $receiptDir 'target.receipt.json'
        $prior = (Read-ExternalJson $priorPath).value
        $targetDocument = Read-ExternalJson (Join-Path $scenarioDir 'target.json')
        if ($targetDocument.hash -cne $prior.documentSha256 -or (Get-Content -LiteralPath (Join-Path $digestDir 'target.sha256') -Raw).Trim() -cne $prior.documentSha256) { throw 'Prior target bytes changed' }
        if ($Phase -eq 'open') {
            $manifestReceipt = (Read-ExternalJson (Join-Path $receiptDir 'manifest.receipt.json')).value
            if ($manifestReceipt.containerId -cne $prior.containerId -or $manifestReceipt.operationId -cne $prior.operationId) { throw 'Receipt chain differs' }
            $prior.manifestSha256 = $manifestReceipt.documentSha256
            $manifestDocument = Read-ExternalJson (Join-Path $scenarioDir 'manifest.json')
            if ($manifestDocument.hash -cne $prior.manifestSha256 -or (Get-Content -LiteralPath (Join-Path $digestDir 'manifest.sha256') -Raw).Trim() -cne $prior.manifestSha256) { throw 'Prior manifest bytes changed' }
            $secretApproval = Get-Item -LiteralPath (Join-Path $scenarioDir 'admin-password.txt') -ErrorAction Stop
            $secretCustody = Get-Item -LiteralPath (Join-Path $secretDir 'admin-password.txt') -ErrorAction Stop
            if (($secretApproval.Attributes -band [IO.FileAttributes]::ReparsePoint) -or ($secretCustody.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
                (Get-FileHash -LiteralPath $secretApproval.FullName -Algorithm SHA256).Hash.ToLowerInvariant() -cne $manifestReceipt.secretSha256 -or
                (Get-FileHash -LiteralPath $secretCustody.FullName -Algorithm SHA256).Hash.ToLowerInvariant() -cne $manifestReceipt.secretSha256) { throw 'ADMIN secret custody changed' }
        }
    }
    $database = if ($null -eq $prior) { 'd5_' + $Scenario } else { $prior.database }
    $proof = Get-IndependentProof $scope $database
    Assert-EIndependent $scope $observationInput.value $proof $Phase $Scenario $prior
    if ($Phase -eq 'open') { Assert-BootstrapRows $proof.containerId $database $fixtureInput.value }
    if ($Phase -eq 'manifest' -and $observationInput.value.startedAt -cnotmatch '^20[0-9]{2}-') { throw 'Provisioning timestamp invalid' }
    if ($Phase -eq 'target') {
        $usedV18 = @(Get-ChildItem -LiteralPath $receiptBase -Recurse -Filter 'target.receipt.json' -File | Where-Object { (Get-Content -LiteralPath $_.FullName -Raw | ConvertFrom-Json).kind -eq 'V18' }).Count
        $usedV17 = @(Get-ChildItem -LiteralPath $receiptBase -Recurse -Filter 'target.receipt.json' -File | Where-Object { (Get-Content -LiteralPath $_.FullName -Raw | ConvertFrom-Json).kind -eq 'V17' }).Count
        $usedPilot = @(Get-ChildItem -LiteralPath $receiptBase -Recurse -Filter 'target.receipt.json' -File | Where-Object { (Get-Content -LiteralPath $_.FullName -Raw | ConvertFrom-Json).kind -eq 'PILOT' }).Count
        if (($entry[0].kind -ceq 'V18' -and $usedV18 -ge $scope.maxV18) -or ($entry[0].kind -ceq 'PILOT' -and $usedPilot -ge $scope.maxV18) -or ($entry[0].kind -ceq 'V17' -and $usedV17 -ge $scope.maxV17)) { throw 'Run quota exhausted' }
    }
    Assert-ENewPublication $scenarioDir $digestDir $secretDir $receiptDir $Phase
    $document = New-EDocument $scope $observationInput.value $Phase $Scenario $prior $fixtureInput.value
    $bytes = [Text.Encoding]::UTF8.GetBytes(($document | ConvertTo-Json -Depth 30 -Compress))
    $sha = Get-ESha256 $bytes
    $receipt = [ordered]@{ runId=$scope.runId; scenario=$Scenario; kind=$entry[0].kind; phase=$Phase; operationId=$document.operationId; database=$database; oid=$(if($Phase -eq 'target'){0}else{$observationInput.value.oid}); containerId=$proof.containerId; imageId=$proof.imageId; observationSha256=$observationInput.hash; documentSha256=$sha; utc=[datetimeoffset]::UtcNow.ToString('O'); result='issued' }
    $secretBytes = $null
    if ($Phase -eq 'manifest') {
        $random = [byte[]]::new(32); [Security.Cryptography.RandomNumberGenerator]::Fill($random)
        $secretBytes = [Text.Encoding]::UTF8.GetBytes([Convert]::ToBase64String($random))
        $receipt.secretSha256 = Get-ESha256 $secretBytes
        [Array]::Clear($random)
    }
    $receiptBytes = [Text.Encoding]::UTF8.GetBytes(($receipt | ConvertTo-Json -Compress))
    if ((Read-ExternalJson (Join-Path $scenarioDir $observationName)).hash -cne $observationInput.hash -or (Read-ExternalJson $ScopePath).hash -cne $scopeInput.hash -or (Read-ExternalJson $FixturePath).hash -cne $fixtureInput.hash) { throw 'Input changed during authorization' }
    Assert-ECustody $scope $repoRoot
    Assert-EProvisioningSources $scope $repoRoot
    Assert-EScope $scope $ApprovedScopeSha256 $ApprovalId ([datetimeoffset]::UtcNow)
    Write-NewFile (Join-Path $scenarioDir "$Phase.json") $bytes
    if ($Phase -eq 'manifest') {
        Write-NewFile (Join-Path $secretDir 'admin-password.txt') $secretBytes
        Write-NewFile (Join-Path $scenarioDir 'admin-password.txt') $secretBytes
        [Array]::Clear($secretBytes)
    }
    Write-NewFile (Join-Path $receiptDir "$Phase.receipt.json") $receiptBytes
    Assert-EScope $scope $ApprovedScopeSha256 $ApprovalId ([datetimeoffset]::UtcNow)
    Write-NewFile (Join-Path $digestDir "$Phase.sha256") ([Text.Encoding]::ASCII.GetBytes($sha))
    Write-Output "Issued $Phase for $Scenario; receipt recorded."
} catch {
    $mismatch = $_.Exception.Data['FixtureMismatch']
    if ($null -ne $receiptBase -and (Test-Path -LiteralPath $receiptBase -PathType Container)) {
        try {
            $rejectDir = Join-Path $receiptBase $Scenario
            [IO.Directory]::CreateDirectory($rejectDir) | Out-Null
            $rejection = [ordered]@{ scenario=$Scenario; phase=$Phase; utc=[datetimeoffset]::UtcNow.ToString('O'); result='rejected'; reason='validation-failed' }
            if ($null -ne $mismatch) { $rejection.fixtureMismatch = $mismatch }
            Write-NewFile (Join-Path $rejectDir ("reject-" + [guid]::NewGuid().ToString('N') + '.json')) ([Text.Encoding]::UTF8.GetBytes(($rejection | ConvertTo-Json -Compress)))
        } catch { }
    }
    Write-Error ('Broker stopped: ' + $_.Exception.Message)
    exit 1
}
