#requires -Version 5.1
[CmdletBinding()]
param(
    [Parameter(Position=0, Mandatory=$true)]
    [ValidateSet('setup','start','status','stop','doctor')]
    [string]$Action,
    [Guid]$AdminId
)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$State = Join-Path $env:LOCALAPPDATA 'EcoTrack2-Dev'
$Launcher = Join-Path $PSScriptRoot 'windows\stack.mjs'
$Action = $Action.ToLowerInvariant()
$Bootstrap = $PSBoundParameters.ContainsKey('AdminId')
if ($Bootstrap -and $Action -ne 'start') { throw 'AdminId is for start only.' }

function Invoke-Stack([string]$Mode) {
    $options = @($Launcher, $Mode, $State)
    if ($Bootstrap) { $options += $AdminId.ToString() }
    & node.exe @options
    if ($LASTEXITCODE -ne 0) { throw "EcoTrack $Mode failed. See $State\logs and run doctor." }
}

function Initialize-PrivateDirectory {
    $sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
    if (-not (Test-Path -LiteralPath $State)) {
        New-Item -ItemType Directory -Path $State | Out-Null
    }
    $item = Get-Item -LiteralPath $State
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'State must be a real directory.' }
    $acl = Get-Acl -LiteralPath $State
    if (-not $acl.AreAccessRulesProtected) {
        if (Get-ChildItem -LiteralPath $State -Force) { throw 'Refusing to change permissions on an existing nonempty folder.' }
        $acl.SetAccessRuleProtection($true,$false)
        $rule = [System.Security.AccessControl.FileSystemAccessRule]::new($sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow')
        $acl.SetAccessRule($rule)
        Set-Acl -LiteralPath $State -AclObject $acl
    }
    foreach ($name in @('.','mail','images','identity-media','issuer-private','community-media','quarantine','logs')) {
        $dir = Join-Path $State $name
        if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }
        if ((Get-Item -LiteralPath $dir).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Unexpected link in $dir" }
        $permissions = Get-Acl -LiteralPath $dir
        foreach ($entry in $permissions.GetAccessRules($true,$true,[System.Security.Principal.SecurityIdentifier])) {
            if ($entry.AccessControlType -eq 'Allow' -and $entry.IdentityReference.Value -ne $sid.Value) { throw "Expected user-only permissions on $dir" }
        }
    }
}

function Stop-LocalApps {
    foreach ($file in Get-ChildItem -LiteralPath $State -Filter '*.pid' -File) {
        $stamp = Get-Content -LiteralPath $file.FullName -Raw
        if ($stamp -notmatch '^(\d+) ([0-9a-f-]{36})$') { throw "Invalid process record $file" }
        $processId = [int]$Matches[1]
        $tag = $Matches[2]
        $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$processId"
        if ($proc) {
            $isJava = $proc.Name -eq 'java.exe' -and $proc.CommandLine -like "*-Decotrack.run=$tag*"
            $isNode = $proc.Name -eq 'node.exe' -and $proc.CommandLine -like "*--title=ecotrack-$tag*"
            if ($isJava -or $isNode) {
                Stop-Process -Id $processId -ErrorAction Stop
            } else {
                Write-Warning "Skipping reused or unverifiable PID $processId"
            }
        }
        Remove-Item -LiteralPath $file.FullName
    }
}

Push-Location $Root
try {
    if ($Action -eq 'doctor') {
        Write-Host "Local state: $State"
        Get-PSDrive -PSProvider FileSystem | Select-Object Name,Free
        foreach ($tool in 'git.exe','java.exe','javac.exe','node.exe','npm.cmd','docker.exe') {
            Get-Command $tool -ErrorAction SilentlyContinue | Select-Object Name,Source
        }
        & docker.exe compose version
        & docker.exe info --format '{{.OSType}}'
        Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
            Where-Object { $_.LocalPort -in (@(5173,13306,15673,16379) + (8080..8089) + (9080..9089)) } |
            Select-Object LocalAddress,LocalPort,OwningProcess
        if (Test-Path -LiteralPath "$State\secrets.json") { Invoke-Stack status }
        return
    }
    $endpoint = & docker.exe context inspect --format '{{.Endpoints.docker.Host}}'
    if ($LASTEXITCODE -ne 0 -or $endpoint -notlike 'npipe://*' -or $env:DOCKER_HOST -or $env:DOCKER_CONTEXT) {
        throw 'Use a local Docker Desktop named-pipe context without DOCKER_HOST or DOCKER_CONTEXT overrides.'
    }
    if ($Action -ne 'setup' -and -not (Test-Path -LiteralPath "$State\secrets.json")) { throw 'Run setup first. Preserve existing secrets.' }
    Initialize-PrivateDirectory
    if ($Action -eq 'stop') {
        Stop-LocalApps
        Invoke-Stack stop
        return
    }
    if ($Action -eq 'status') { Invoke-Stack status; return }
    if (Get-ChildItem -LiteralPath $State -Filter '*.pid') { throw 'Run stop before setup or start.' }
    if (-not $env:JAVA_HOME) {
        $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent (Get-Command javac.exe).Source)
    }
    $compiler = Join-Path $env:JAVA_HOME 'bin\javac.exe'
    if (-not (Test-Path -LiteralPath $compiler) -or (& $compiler -version) -notmatch '^javac 21[.]|^javac 21$') { throw 'Set JAVA_HOME to a JDK 21 directory.' }
    if ((& node.exe -p 'process.versions.node') -notmatch '^24\.') { throw 'Node.js 24 required.' }
    if ((& docker.exe info --format '{{.OSType}}') -ne 'linux') { throw 'Start Docker Desktop in Linux container mode.' }
    if ($Action -eq 'setup') {
        if (-not (Test-Path -LiteralPath "$State\secrets.json")) {
            $existing = & docker.exe volume ls --filter label=com.docker.compose.project=ecotrackwin --quiet
            if ($LASTEXITCODE -ne 0 -or $existing) { throw 'Check Docker and restore the original secrets before using existing EcoTrack volumes.' }
        }
        Invoke-Stack init
        & .\mvnw.cmd -B -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw 'Maven package failed.' }
        Push-Location frontend
        try {
            & npm.cmd ci --prefer-offline --no-audit --no-fund
            if ($LASTEXITCODE -ne 0) { throw 'npm ci failed.' }
        } finally { Pop-Location }
    } else {
        Invoke-Stack start
    }
} finally { Pop-Location }
