param([ValidateSet('up','status','activate','resend-root','stop','config')][string]$Action='up')
$ErrorActionPreference='Stop'
$repoRoot=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$stateRoot=Join-Path $repoRoot '.demo/iam-docker'
$statePath=Join-Path $stateRoot 'instance.json'
$composePath=Join-Path $repoRoot 'infra/compose/iam-local.yaml'
if(-not (Test-Path -LiteralPath $statePath)){
    if($Action -ne 'up' -and $Action -ne 'config'){throw 'Run up before using this preview.'}
    New-Item -ItemType Directory -Path $stateRoot -Force | Out-Null
    $instance=[guid]::NewGuid().ToString()
    $state=[ordered]@{instance=$instance;project=('argopost-iam-'+$instance.Replace('-','').Substring(0,12))}
    $state|ConvertTo-Json|Set-Content -LiteralPath $statePath -Encoding UTF8
}
$state=Get-Content -LiteralPath $statePath -Raw|ConvertFrom-Json
if($state.instance -notmatch '^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$' -or $state.project -cne ('argopost-iam-'+$state.instance.Replace('-','').Substring(0,12))){throw 'Invalid preview identity; no Docker action performed.'}
$env:ARGOPOST_IAM_INSTANCE_ID=$state.instance
$env:ARGOPOST_IAM_HTTPS_PORT='8443'
$env:ARGOPOST_IAM_INBOX_PORT='8025'
$composeArgs=@('compose','--project-name',$state.project,'--file',$composePath)
switch($Action){
    'up' { & docker @composeArgs up --build --wait --wait-timeout 180; if($LASTEXITCODE -ne 0){throw 'Docker preview startup failed; inspect status/logs.'}; Write-Output 'ArgoPost IAM: https://127.0.0.1:8443/admin/login'; Write-Output 'Test inbox: http://127.0.0.1:8025'; Write-Output 'Open the Root invitation in the inbox, set its password, then run: .\scripts\dev\iam-docker.ps1 activate' }
    'status' { & docker @composeArgs ps -a }
    'activate' { & docker @composeArgs --profile tools run --rm operator activate }
    'resend-root' { & docker @composeArgs --profile tools run --rm operator resend-root }
    'stop' { & docker @composeArgs down }
    'config' { & docker @composeArgs config --quiet }
}
if($LASTEXITCODE -ne 0){throw 'Docker action failed.'}
