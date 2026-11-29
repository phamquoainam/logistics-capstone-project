[CmdletBinding()]
param(
    [ValidateSet('up','status','verify','stop','config','cleanup')][string]$Action='status',
    [ValidatePattern('^[a-z0-9][a-z0-9-]{0,39}$')][string]$SessionName='current',
    [switch]$RemoveOwnedData
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$PSNativeCommandUseErrorActionPreference=$false
if($PSVersionTable.PSVersion.Major -lt 7){throw 'POWERSHELL_7_REQUIRED'}
if($RemoveOwnedData -and $Action -cne 'cleanup'){throw 'REMOVE_OWNED_DATA_IS_ONLY_VALID_FOR_CLEANUP'}
if($Action -ceq 'cleanup' -and -not $RemoveOwnedData){throw 'USE_CLEANUP_REMOVE_OWNED_DATA_EXPLICITLY'}
if($env:DOCKER_HOST -or $env:DOCKER_TLS_VERIFY -or $env:DOCKER_CERT_PATH){throw 'REMOTE_DOCKER_CONFIGURATION_NOT_ACCEPTED'}
$repoRoot=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$stateRoot=Join-Path $repoRoot ('.demo/merchant-scanner/'+$SessionName)
$statePath=Join-Path $stateRoot 'instance.json'
$scannerImage='clamav/clamav:1.5.5@sha256:9b2f34be1f8be02f58edb1c8868dca99d6e04f8f8daf191f8448c762f563dde3'
$savedProbeImage=$env:ARGOPOST_SCANNER_PROBE_IMAGE
try {
    $endpoint=& docker context inspect --format '{{.Endpoints.docker.Host}}'
    if($LASTEXITCODE -ne 0 -or $endpoint -notmatch '^npipe://'){throw 'LOCAL_DOCKER_DESKTOP_CONTEXT_REQUIRED'}
    $os=& docker info --format '{{.OSType}}'
    if($LASTEXITCODE -ne 0 -or $os -cne 'linux'){throw 'DOCKER_DESKTOP_LINUX_ENGINE_REQUIRED'}
    $fresh=-not(Test-Path -LiteralPath $statePath)
    if($fresh){
        if($Action -notin @('up','config')){throw 'SCANNER_NOT_INITIALIZED_USE_UP'}
        if(Test-Path -LiteralPath (Join-Path $stateRoot 'retired.json')){throw 'SCANNER_SESSION_RETIRED_USE_NEW_NAME'}
        $instance=[guid]::NewGuid().ToString()
        $probeImage=& docker image inspect argopost-admin-uat:local --format '{{.Id}}' 2>$null
        if($LASTEXITCODE -ne 0 -or $probeImage -notmatch '^sha256:[a-f0-9]{64}$'){throw 'BUILD_EXISTING_ADMIN_UAT_IMAGE_FIRST'}
        $state=[ordered]@{format='argopost-owned-merchant-scanner-v1';instance=$instance;project=('argopost-scanner-'+$instance.Replace('-','').Substring(0,12));probeImage=$probeImage;scannerImage=$scannerImage}
    } else {
        $state=Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json -AsHashtable
        if($state.format -cne 'argopost-owned-merchant-scanner-v1' -or $state.instance -cnotmatch '^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$' -or $state.project -cne ('argopost-scanner-'+$state.instance.Replace('-','').Substring(0,12)) -or $state.probeImage -cnotmatch '^sha256:[a-f0-9]{64}$' -or $state.scannerImage -cne $scannerImage){throw 'SCANNER_OWNERSHIP_MARKER_INVALID'}
    }
    $env:ARGOPOST_SCANNER_PROBE_IMAGE=$state.probeImage
    $compose=@('compose','--project-name',$state.project,'--file',(Join-Path $repoRoot 'infra/compose/admin-merchant-scanner.yaml'))
    function Invoke-ScannerDocker([string[]]$Arguments){& docker @compose @Arguments;if($LASTEXITCODE -ne 0){throw 'SCANNER_DOCKER_ACTION_FAILED'}}
    function Get-ScannerResources([string]$kind){
        $items=if($kind -ceq 'container'){& docker ps -aq --filter ('label=com.docker.compose.project='+$state.project)}else{& docker volume ls -q --filter ('label=com.docker.compose.project='+$state.project)}
        if($LASTEXITCODE -ne 0){throw 'SCANNER_OWNERSHIP_INSPECTION_FAILED'}
        return @($items | Where-Object {$_ -and $_.Trim()})
    }
    function Save-ScannerState {
        New-Item -ItemType Directory -Path $stateRoot -Force | Out-Null
        $state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding utf8
    }
    if($fresh -and (@(Get-ScannerResources 'container').Count -gt 0 -or @(Get-ScannerResources 'volume').Count -gt 0)){throw 'SCANNER_PROJECT_COLLISION'}
    switch($Action){
        'config' {Invoke-ScannerDocker @('--profile','tools','config','--quiet')}
        'up' {
            $probeImage=& docker image inspect $state.probeImage --format '{{.Id}}' 2>$null
            if($LASTEXITCODE -ne 0 -or $probeImage -cne $state.probeImage){throw 'BOUND_SCANNER_PROBE_IMAGE_MISSING'}
            Save-ScannerState
            Invoke-ScannerDocker @('up','--detach','--no-build','scanner')
            Write-Output 'SCANNER_START_REQUESTED_USE_STATUS_THEN_VERIFY_NO_MERCHANT_FLAGS_CHANGED'
        }
        'status' {Invoke-ScannerDocker @('ps','-a')}
        'verify' {
            $ids=@(& docker @compose ps -q scanner)
            if($LASTEXITCODE -ne 0 -or $ids.Count -ne 1 -or $ids[0] -notmatch '^[a-f0-9]{64}$'){throw 'ONE_OWNED_SCANNER_REQUIRED'}
            $health=& docker inspect $ids[0] --format '{{.State.Health.Status}}'
            if($LASTEXITCODE -ne 0 -or $health -cne 'healthy'){throw 'SCANNER_NOT_HEALTHY_USE_STATUS'}
            $ports=& docker inspect $ids[0] --format '{{json .HostConfig.PortBindings}}'
            if($LASTEXITCODE -ne 0 -or $ports -notin @('{}','null')){throw 'SCANNER_MUST_NOT_PUBLISH_PORTS'}
            $expected=& docker image inspect $scannerImage --format '{{.Id}}'
            if($LASTEXITCODE -ne 0){throw 'PINNED_SCANNER_IMAGE_MISSING'}
            $actual=& docker inspect $ids[0] --format '{{.Image}}'
            if($LASTEXITCODE -ne 0 -or $actual -cne $expected){throw 'SCANNER_IMAGE_MISMATCH'}
            $lines=& docker @compose --profile tools run --rm --no-deps probe
            if($LASTEXITCODE -ne 0){throw 'LIVE_SCANNER_PROBE_FAILED'}
            $json=@($lines | Where-Object {$_ -match '^\{'})
            if($json.Count -ne 1){throw 'SCANNER_PROBE_RECEIPT_INVALID'}
            $result=$json[0] | ConvertFrom-Json -AsHashtable
            if($result.status -cne 'passed' -or $result.scope -cne 'LIVE_SCANNER_COMPONENT_NOT_MERCHANT_UAT'){throw 'SCANNER_PROBE_RECEIPT_INVALID'}
            $result.project=$state.project;$result.scannerImage=$state.scannerImage;$result.probeImage=$state.probeImage;$result.noPublishedPorts=$true
            $result | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $stateRoot 'safe-result.json') -Encoding utf8
            $result | ConvertTo-Json -Depth 4
        }
        'stop' {Invoke-ScannerDocker @('stop')}
        'cleanup' {
            Invoke-ScannerDocker @('down','--volumes','--remove-orphans')
            if(@(Get-ScannerResources 'container').Count -gt 0 -or @(Get-ScannerResources 'volume').Count -gt 0){throw 'SCANNER_OWNED_CLEANUP_INCOMPLETE'}
            $state | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $stateRoot 'retired.json') -Encoding utf8
            Remove-Item -LiteralPath $statePath
            Write-Output 'SCANNER_OWNED_RESOURCES_REMOVED_SESSION_RETIRED'
        }
    }
} finally {$env:ARGOPOST_SCANNER_PROBE_IMAGE=$savedProbeImage}
