param([ValidateSet('up','status','info','activate','resend-root','resend-staff','stop','config')][string]$Action='up')
$ErrorActionPreference='Stop'
$repoRoot=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$stateRoot=Join-Path $repoRoot '.demo/staff-docker'
$statePath=Join-Path $stateRoot 'instance.json'
if(-not (Test-Path -LiteralPath $statePath)){
    if($Action -notin @('up','config')){throw 'Run up before using this separate Staff preview.'}
    New-Item -ItemType Directory -Path $stateRoot -Force | Out-Null
    $instance=[guid]::NewGuid().ToString()
    [ordered]@{instance=$instance;project=('argopost-staff-'+$instance.Replace('-','').Substring(0,12))}|ConvertTo-Json|Set-Content -LiteralPath $statePath -Encoding UTF8
}
$state=Get-Content -LiteralPath $statePath -Raw|ConvertFrom-Json
if($state.instance -notmatch '^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$' -or $state.project -cne ('argopost-staff-'+$state.instance.Replace('-','').Substring(0,12))){throw 'Invalid Staff preview identity; no Docker action performed.'}
if(Test-Path -LiteralPath (Join-Path $repoRoot '.demo/iam-docker/instance.json')){
    $iamState=Get-Content -LiteralPath (Join-Path $repoRoot '.demo/iam-docker/instance.json') -Raw|ConvertFrom-Json
    if($iamState.instance -eq $state.instance -or $iamState.project -eq $state.project){throw 'Staff preview must be separate from the IAM preview.'}
}
$env:ARGOPOST_IAM_INSTANCE_ID=$state.instance
$env:ARGOPOST_IAM_HTTPS_PORT='9443'
$env:ARGOPOST_IAM_INBOX_PORT='9025'
$composeArgs=@('compose','--project-name',$state.project,'--file',(Join-Path $repoRoot 'infra/compose/iam-local.yaml'),'--file',(Join-Path $repoRoot 'infra/compose/iam-staff-local.yaml'))
switch($Action){
    'up' { & docker @composeArgs up --build --wait --wait-timeout 180; if($LASTEXITCODE -ne 0){throw 'Staff Docker preview startup failed; inspect logs.'}; Write-Output 'Staff preview Admin: https://127.0.0.1:9443/admin/login'; Write-Output 'Staff activation/login: https://127.0.0.1:9443/staff/login'; Write-Output 'Separate test inbox: http://127.0.0.1:9025'; Write-Output 'New preview only: verify Root and Staff via their emails, then run staff-docker.ps1 activate for Root.' }
    'status' { & docker @composeArgs ps -a }
    'info' { & docker @composeArgs --profile tools run --rm operator info }
    'activate' { & docker @composeArgs --profile tools run --rm operator activate }
    'resend-root' { & docker @composeArgs --profile tools run --rm operator resend-root }
    'resend-staff' { & docker @composeArgs --profile tools run --rm operator resend-staff }
    'stop' { & docker @composeArgs down }
    'config' { & docker @composeArgs config --quiet }
}
if($LASTEXITCODE -ne 0){throw 'Staff Docker action failed.'}
