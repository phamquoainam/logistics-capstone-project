[CmdletBinding()]
param(
    [ValidateSet('build','up','status','info','activate','resend-root','resend-staff','technical-invitation','stop','config','cleanup')][string]$Action='status',
    [ValidatePattern('^[a-z0-9][a-z0-9-]{0,39}$')][string]$SessionName='current',
    [ValidateRange(10000,65535)][int]$HttpsPort=21443,
    [ValidateRange(10000,65535)][int]$InboxPort=21025,
    [switch]$RemoveOwnedData
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$PSNativeCommandUseErrorActionPreference=$false
if($PSVersionTable.PSVersion.Major -lt 7){throw 'POWERSHELL_7_REQUIRED'}
if($HttpsPort -eq $InboxPort){throw 'UAT_PORTS_MUST_DIFFER'}
if($RemoveOwnedData -and $Action -cne 'cleanup'){throw 'REMOVE_OWNED_DATA_IS_ONLY_VALID_FOR_CLEANUP'}
if($Action -ceq 'cleanup' -and -not $RemoveOwnedData){throw 'Cleanup removes only this sandbox data. Use cleanup -RemoveOwnedData explicitly.'}
if($env:DOCKER_HOST -or $env:DOCKER_TLS_VERIFY -or $env:DOCKER_CERT_PATH){throw 'REMOTE_DOCKER_CONFIGURATION_NOT_ACCEPTED'}
$repoRoot=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$image='argopost-admin-uat:local'
$stateRoot=Join-Path $repoRoot ('.demo/admin-uat/'+$SessionName)
$statePath=Join-Path $stateRoot 'instance.json'
$saved=@{}
foreach($name in @('ARGOPOST_IAM_INSTANCE_ID','ARGOPOST_IAM_HTTPS_PORT','ARGOPOST_IAM_INBOX_PORT')){$saved[$name]=[Environment]::GetEnvironmentVariable($name)}
try{
    $dockerHost=& docker context inspect --format '{{.Endpoints.docker.Host}}'
    if($LASTEXITCODE -ne 0 -or $dockerHost -notmatch '^npipe://'){throw 'LOCAL_DOCKER_DESKTOP_CONTEXT_REQUIRED'}
    $os=& docker info --format '{{.OSType}}'
    if($LASTEXITCODE -ne 0 -or $os -cne 'linux'){throw 'DOCKER_DESKTOP_LINUX_ENGINE_REQUIRED'}
    if($Action -ceq 'build'){
        & docker build --file (Join-Path $repoRoot 'infra/docker/iam-local.Dockerfile') --tag $image $repoRoot
        if($LASTEXITCODE -ne 0){throw 'UAT_IMAGE_BUILD_FAILED'}
        return
    }
    $newState=$false
    if(-not(Test-Path -LiteralPath $statePath)){
        if($Action -notin @('up','config')){throw 'UAT_SANDBOX_NOT_INITIALIZED_USE_UP'}
        if(Test-Path -LiteralPath (Join-Path $stateRoot 'retired.json')){throw 'UAT_SESSION_RETIRED_USE_A_NEW_SESSION_NAME'}
        $instance=[guid]::NewGuid().ToString()
        $state=[ordered]@{format='argopost-owned-manual-uat-v1';instance=$instance;project=('argopost-admin-uat-'+$instance.Replace('-','').Substring(0,12));httpsPort=$HttpsPort;inboxPort=$InboxPort;realmActivated=$false;technicalInvitation='NOT_REQUESTED';imageId=$null}
        $newState=$true
    }else{
        $state=Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json -AsHashtable
        if($state.format -cne 'argopost-owned-manual-uat-v1' -or $state.instance -cnotmatch '^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$' -or $state.project -cne ('argopost-admin-uat-'+$state.instance.Replace('-','').Substring(0,12))){throw 'UAT_OWNERSHIP_MARKER_INVALID'}
        foreach($portKey in @('httpsPort','inboxPort')){if($state[$portKey] -isnot [long] -and $state[$portKey] -isnot [int]){throw 'UAT_STORED_PORT_INVALID'};if($state[$portKey] -lt 10000 -or $state[$portKey] -gt 65535){throw 'UAT_STORED_PORT_INVALID'}}
        if($state.httpsPort -eq $state.inboxPort -or $PSBoundParameters.ContainsKey('HttpsPort') -and $HttpsPort -ne $state.httpsPort -or $PSBoundParameters.ContainsKey('InboxPort') -and $InboxPort -ne $state.inboxPort){throw 'UAT_STORED_PORT_MISMATCH'}
    }
    $env:ARGOPOST_IAM_INSTANCE_ID=$state.instance
    $env:ARGOPOST_IAM_HTTPS_PORT=[string]$state.httpsPort
    $env:ARGOPOST_IAM_INBOX_PORT=[string]$state.inboxPort
    $compose=@('compose','--project-name',$state.project,'--file',(Join-Path $repoRoot 'infra/compose/iam-local.yaml'),'--file',(Join-Path $repoRoot 'infra/compose/iam-staff-local.yaml'),'--file',(Join-Path $repoRoot 'infra/compose/admin-uat.yaml'))
    function Invoke-UatDocker([string[]]$arguments){& docker @compose @arguments;if($LASTEXITCODE -ne 0){throw 'UAT_DOCKER_ACTION_FAILED_CHECK_OWNED_PROJECT_STATUS'}}
    function Save-UatState {
        New-Item -ItemType Directory -Path $stateRoot -Force | Out-Null
        $state | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $statePath -Encoding utf8
    }
    function Get-UatResources([string]$kind){
        $found=if($kind -ceq 'container'){& docker ps -aq --filter ('label=com.docker.compose.project='+$state.project)}else{& docker volume ls -q --filter ('label=com.docker.compose.project='+$state.project)}
        if($LASTEXITCODE -ne 0){throw 'UAT_OWNERSHIP_INSPECTION_FAILED'}
        return @($found | Where-Object {$_ -and $_.Trim()})
    }
    function Get-UatInfo {
        $lines=& docker @compose --profile tools run --no-deps --rm operator info
        if($LASTEXITCODE -ne 0){throw 'UAT_INFO_UNAVAILABLE'}
        $json=@($lines | Where-Object {$_ -match '^\{'})
        if($json.Count -ne 1){throw 'UAT_INFO_RECEIPT_INVALID'}
        return ($json[0] | ConvertFrom-Json)
    }
    if($newState){
        if(@(Get-UatResources 'container').Count -gt 0 -or @(Get-UatResources 'volume').Count -gt 0){throw 'UAT_PROJECT_COLLISION'}
        if($Action -ceq 'up'){Save-UatState}
    }
    switch($Action){
        'config' {Invoke-UatDocker @('--profile','tools','config','--quiet')}
        'up' {
            $imageId=& docker image inspect $image --format '{{.Id}}' 2>$null
            if($LASTEXITCODE -ne 0 -or $imageId -notmatch '^sha256:[a-f0-9]{64}$'){throw 'UAT_IMAGE_MISSING_RUN_ADMIN_UAT_BUILD_FIRST'}
            if($state.imageId -and $state.imageId -cne $imageId){throw 'UAT_IMAGE_CHANGED_USE_A_NEW_SESSION_OR_REVIEW_UPGRADE'}
            $state.imageId=$imageId;Save-UatState
            Invoke-UatDocker @('up','--no-build','--wait','--wait-timeout','180')
            Write-Output ('UAT_ADMIN=https://127.0.0.1:'+$state.httpsPort+'/admin/login')
            Write-Output ('UAT_STAFF=https://127.0.0.1:'+$state.httpsPort+'/staff/login')
            Write-Output ('UAT_INBOX=http://127.0.0.1:'+$state.inboxPort)
            Write-Output 'Open the Root and Staff invitations in this test inbox. Each recipient verifies and chooses a password; no default password is created.'
            Write-Output 'After Root verification, run admin-uat.ps1 activate for this session. Manual UAT has not been accepted.'
        }
        'status' {Invoke-UatDocker @('ps','-a')}
        'info' {Get-UatInfo | ConvertTo-Json}
        'activate' {
            Invoke-UatDocker @('--profile','tools','run','--no-deps','--rm','operator','activate')
            $state.realmActivated=$true;Save-UatState
        }
        'resend-root' {Invoke-UatDocker @('--profile','tools','run','--no-deps','--rm','operator','resend-root')}
        'resend-staff' {Invoke-UatDocker @('--profile','tools','run','--no-deps','--rm','operator','resend-staff')}
        'technical-invitation' {
            if(-not $state.realmActivated){throw 'VERIFY_ROOT_AND_ACTIVATE_THIS_REALM_FIRST'}
            if($state.technicalInvitation -cne 'NOT_REQUESTED'){throw 'TECHNICAL_INVITATION_ALREADY_REQUESTED_OR_OUTCOME_UNKNOWN_CHECK_INBOX_NO_AUTOMATIC_DUPLICATE'}
            $info=Get-UatInfo
            if(-not $info.staffPreview -or $info.rootStatus -cne 'ACTIVE'){throw 'VERIFIED_ACTIVE_ROOT_REQUIRED'}
            $state.technicalInvitation='OUTCOME_UNKNOWN';Save-UatState
            Invoke-UatDocker @('--profile','tools','run','--no-deps','--rm','operator','configuration-invitation')
            $state.technicalInvitation='REQUESTED';Save-UatState
            Write-Output 'Open the invitation for d8-technical@example.invalid in this sandbox inbox. Use a separate browser profile for Technical Admin.'
        }
        'stop' {Invoke-UatDocker @('stop')}
        'cleanup' {
            # Explicit removal is bound to this marker's own project, not any IAM/Staff preview.
            Invoke-UatDocker @('down','--volumes','--remove-orphans')
            if(@(Get-UatResources 'container').Count -gt 0 -or @(Get-UatResources 'volume').Count -gt 0){throw 'UAT_OWNED_CLEANUP_INCOMPLETE'}
            $state | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $stateRoot 'retired.json') -Encoding utf8
            Remove-Item -LiteralPath $statePath
            Write-Output 'UAT_OWNED_PROJECT_AND_VOLUMES_REMOVED_SESSION_RETIRED'
        }
    }
}finally{
    foreach($name in $saved.Keys){[Environment]::SetEnvironmentVariable($name,$saved[$name])}
}
