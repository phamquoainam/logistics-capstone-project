[CmdletBinding()]
param([switch]$OwnedLocalCheck)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
if(-not $OwnedLocalCheck){throw 'Use -OwnedLocalCheck explicitly. This runs disposable PG/SMTP/HTTPS/Edge checks, not user preview setup.'}
if($PSVersionTable.PSVersion.Major -lt 7 -or -not $IsWindows){throw 'PowerShell 7 on Windows with Edge is required.'}
$PSNativeCommandUseErrorActionPreference=$false
$repoRoot=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$webRoot=Join-Path $repoRoot 'app/frontend/web'
$backendRoot=Join-Path $repoRoot 'app/backend'
$saved=@{}
foreach($key in @('PATH','MAVEN_USER_HOME','TASK_C_EXECUTION_ID','TASK_C_PRIVATE_DIRECTORY','C04_SAFE_REPORT')){$saved[$key]=[Environment]::GetEnvironmentVariable($key)}
$result=$null
$phase='PREFLIGHT'
try{
    if($env:NODE_OPTIONS -or $env:DOCKER_HOST -or $env:DOCKER_TLS_VERIFY -or $env:DOCKER_CERT_PATH){throw 'Custom Node/Docker remote configuration is not accepted by this local checker.'}
    $cachedNode=Join-Path $repoRoot '.demo/toolchain/node-v24.13.0-win-x64'
    if(Test-Path -LiteralPath (Join-Path $cachedNode 'node.exe')){$env:PATH=$cachedNode+';'+$env:PATH}
    if((& node --version) -cne 'v24.13.0'){throw 'Node 24.13.0 is required.'}
    $node=(Get-Command node -CommandType Application | Select-Object -First 1).Source
    $npm=(Get-Command npm.cmd -CommandType Application | Select-Object -First 1).Source
    $python=Join-Path $repoRoot '.demo/toolchain/python-3.13.0/python.exe'
    $mavenRepository=Join-Path $repoRoot '.demo/iam-onboarding/m2'
    $mavenHome=Join-Path $repoRoot '.demo/iam-onboarding/maven-home'
    foreach($path in @($python,$mavenRepository,$mavenHome,(Join-Path $webRoot 'node_modules/@playwright/test/cli.js'))){if(-not(Test-Path -LiteralPath $path)){throw 'Existing local toolchain/dependencies/cache are required; see the core-check runbook.'}}
    $contextHost=& docker context inspect --format '{{.Endpoints.docker.Host}}'
    if($LASTEXITCODE -ne 0 -or $contextHost -notmatch '^npipe://'){throw 'A local Docker Desktop Linux Engine context is required.'}
    if((& docker info --format '{{.OSType}}') -cne 'linux' -or $LASTEXITCODE -ne 0){throw 'Docker Desktop Linux Engine must be running.'}
    $execution=[guid]::NewGuid().ToString()
    $runRoot=Join-Path $repoRoot ('.demo/menu6-review/core-check-'+$execution)
    New-Item -ItemType Directory -Path $runRoot | Out-Null
    $env:MAVEN_USER_HOME=$mavenHome
    $env:TASK_C_EXECUTION_ID=$execution
    $env:TASK_C_PRIVATE_DIRECTORY=Join-Path $runRoot 'postgres'
    New-Item -ItemType Directory -Path $env:TASK_C_PRIVATE_DIRECTORY | Out-Null
    $gates=[Collections.Generic.List[object]]::new()
    $result=[ordered]@{status='running';execution=$execution;scope='SELECTED_CORE_SOURCE_TEST_NOT_MANUAL_UAT_OR_FULL_SPEC_ACCEPTANCE';gates=$gates}
    function Save-Result { $result | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $runRoot 'safe-result.json') -Encoding utf8 }
    function Invoke-CoreGate([string]$name,[string]$executable,[string[]]$arguments,[string]$directory=$repoRoot){
        $script:phase=$name
        Write-Output ('CORE_START '+$name)
        $started=[DateTimeOffset]::UtcNow
        Push-Location -LiteralPath $directory
        try{& $executable @arguments *> (Join-Path $runRoot ($name+'.private.log'));$code=$LASTEXITCODE}finally{Pop-Location}
        $gates.Add([ordered]@{name=$name;status=$(if($code -eq 0){'passed'}else{'failed'});exitCode=$code;seconds=[math]::Round(([DateTimeOffset]::UtcNow-$started).TotalSeconds,2)})
        Save-Result
        if($code -ne 0){throw ('CORE_GATE_FAILED:'+ $name)}
        Write-Output ('CORE_PASS '+$name)
    }
    function Get-SourceSnapshot {
        $files=& git -C $repoRoot ls-files --cached --others --exclude-standard -- app/backend/src app/frontend/web/src app/frontend/web/unit-tests app/frontend/web/ui-unit-tests app/frontend/web/runtime-tests app/frontend/web/tests app/frontend/web/package.json app/frontend/web/playwright-unit.config.ts app/frontend/web/playwright-customer-ui.config.ts contracts scripts/dev infra/docker/iam-local.Dockerfile infra/compose/iam-local.yaml infra/compose/iam-staff-local.yaml infra/compose/iam-configuration-check.yaml infra/compose/iam-core-check.yaml
        if($LASTEXITCODE -ne 0){throw 'CORE_SOURCE_INVENTORY_FAILED'}
        $snapshot=[ordered]@{}
        foreach($file in ($files | Sort-Object -Unique)){$snapshot[$file]=(Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $repoRoot $file)).Hash.ToLowerInvariant()}
        return ($snapshot | ConvertTo-Json -Compress -Depth 3)
    }
    function Get-PreviewSnapshot {
        $rows=& docker ps -a --format '{{.ID}}|{{.Label "com.docker.compose.project"}}'
        if($LASTEXITCODE -ne 0){throw 'CORE_PREVIEW_INVENTORY_FAILED'}
        $ids=@($rows | Where-Object {$_ -match '\|argopost-(iam|staff)-[a-f0-9]{12}$'} | ForEach-Object {($_ -split '\|')[0]})
        if($ids.Count -eq 0){return ''}
        $snapshot=& docker inspect --format '{{.Id}}|{{.Image}}|{{.State.Status}}|{{.State.StartedAt}}' @ids
        if($LASTEXITCODE -ne 0){throw 'CORE_PREVIEW_SNAPSHOT_FAILED'}
        return (($snapshot | Sort-Object) -join "`n")
    }
    $sourceBefore=Get-SourceSnapshot
    [IO.File]::WriteAllText((Join-Path $runRoot 'source-fingerprints.json'),$sourceBefore)
    $previewBefore=Get-PreviewSnapshot
    foreach($contract in @('identity-access','admin-staff-directory','admin-security-events','iam-operations-review','platform-configuration-review','admin-work-notifications-review')){Invoke-CoreGate ('contract-'+$contract) $node @('contracts/'+$contract+'/validate.mjs')}
    Invoke-CoreGate 'report-inventory' $python @('-X','utf8','-m','unittest','discover','-s','scripts/ci','-p','test_verify_reports.py','-k','inventory')
    Invoke-CoreGate 'lint' $npm @('run','lint') $webRoot
    Invoke-CoreGate 'build' $npm @('run','build') $webRoot
    $playwright=Join-Path $webRoot 'node_modules/@playwright/test/cli.js'
    function Invoke-CoreWeb([string]$name,[string]$config,[string[]]$files){
        $env:C04_SAFE_REPORT=Join-Path $runRoot ($name+'-safe-browser-results.json')
        Invoke-CoreGate $name $node (@($playwright,'test','--config',$config,'--reporter','./tests/support/safe-reporter.ts','--forbid-only','--retries=0','--workers=1')+$files) $webRoot
        $report=Get-Content -LiteralPath $env:C04_SAFE_REPORT -Raw | ConvertFrom-Json
        if($report.status -cne 'passed' -or $report.passed -lt 1 -or $report.failed -ne 0 -or @($report.cases | Where-Object {$_.status -cne 'passed'}).Count -ne 0){throw 'CORE_WEB_REPORT_NOT_ALL_PASSED'}
        $result[$name+'Cases']=$report.passed
        Remove-Item Env:C04_SAFE_REPORT
    }
    Invoke-CoreWeb 'frontend-unit' 'playwright-unit.config.ts' @('admin-dashboard.spec.ts','iam-invitation.spec.ts','iam-operations.spec.ts','staff-directory.spec.ts','security-events.spec.ts','platform-configuration.spec.ts','work-notifications.spec.ts','audit-navigation.spec.ts','internal-navigation.spec.ts')
    Invoke-CoreWeb 'frontend-ui' 'playwright-customer-ui.config.ts' @('admin-personnel-security.spec.ts','iam-activation.spec.ts','iam-operations.spec.ts','staff-directory.spec.ts','security-events.spec.ts','platform-configuration.spec.ts','work-notifications.spec.ts','admin-dashboard.spec.ts')
    $pgMethods=@('iamOnboardingProvisionResendActivationAndDelivery','iamOnboardingRealHttpsBrowserLifecycle','staffDirectoryScopeMaskAuditAndRollback','staffDirectoryGenuineHttpsLifecycle','securityEventsOwnHistoryScopePaginationReplayAndRollback','iamOperationsScopeTransportAuditAndRollback','iamOperationsReadTimeoutFailsClosedAndRecovers','iamOperationsConcurrentReaderRevocationIsSerialized','adminConfigurationScopeSnapshotBindingAndNoWrites','adminConfigurationFinalExpirySourceFailureAndClockBack','adminConfigurationTimeoutRecoveryAndConcurrentRevocation','adminNotificationsCurrentEventReplayReassignmentAndReadPurity','adminNotificationsOtherReviewerAuthorityDisabledAndRevokedScope','adminNotificationsConcurrentReassignmentFailsWithoutMixedPage','adminNotificationsSourceTimeoutRecoversAndExpiredScopeDenies','adminNotificationsOldRevisionDisappearsAfterRealResubmission','merchantV42RealHttpsReviewerFlow','merchantV42RealHttpsIndependentRejection','merchantV43RealHttpsIndependentApproval')
    $unitClasses=@('architecture.ArchitectureTests','identity.internal.AdminConfigurationTests','identity.internal.IamOnboardingConfigurationTests','identity.internal.IamOperationsConfigurationTests','identity.internal.SecurityEventsConfigurationTests','identity.internal.StaffDirectoryConfigurationTests','identity.internal.AdminWorkFeedBindingTests','identity.internal.application.IdentityAdministrationTests','identity.internal.application.IamOperationsTests','identity.internal.application.SecurityEventsTests','identity.internal.application.StaffDirectoryTests','identity.internal.infrastructure.IamInvitationJobsTests','identity.internal.web.IamInvitationHttpTests','identity.internal.web.IamOperationsHttpTests','identity.internal.web.SecurityEventsHttpTests','identity.internal.web.StaffDirectoryHttpTests','platform.internal.infrastructure.StartupConfigurationFactsTests','workflow.internal.web.AdminConfigurationHttpTests','notifications.internal.application.CurrentAdminWorkNotificationsTests','workflow.internal.web.AdminWorkNotificationsHttpTests') | ForEach-Object {'com.elogistic.backend.'+$_}
    $pgClass='com.elogistic.backend.identity.internal.infrastructure.IdentityGrantApplicationTests'
    $selection=($unitClasses -join ',')+','+$pgClass+'#'+($pgMethods -join '+')
    $backendStartedAt=[DateTime]::UtcNow
    Invoke-CoreGate 'backend-postgres-native' (Join-Path $backendRoot 'mvnw.cmd') @('-o',('-Dmaven.repo.local='+$mavenRepository),'-Ptestcontainers-postgres',('-Dtest='+$selection),'test') $backendRoot
    $total=0
    $reportRoot=Join-Path $runRoot 'junit'
    New-Item -ItemType Directory -Path $reportRoot | Out-Null
    foreach($class in (@($unitClasses)+$pgClass)){
        $reportPath=Join-Path $backendRoot ('target/surefire-reports/TEST-'+$class+'.xml')
        if((Get-Item -LiteralPath $reportPath).LastWriteTimeUtc -lt $backendStartedAt.AddSeconds(-2)){throw 'CORE_BACKEND_STALE_REPORT'}
        [xml]$xml=Get-Content -LiteralPath $reportPath -Raw
        if($xml.DocumentElement.GetAttribute('name') -cne $class){throw 'CORE_BACKEND_REPORT_CLASS_MISMATCH'}
        $cases=@($xml.SelectNodes('/testsuite/testcase'))
        if($cases.Count -lt 1 -or $xml.SelectNodes('//testcase/failure|//testcase/error|//testcase/skipped').Count -ne 0){throw 'CORE_BACKEND_REPORT_NOT_ALL_PASSED'}
        if($class -ceq $pgClass -and (($cases | ForEach-Object {$_.GetAttribute('name')} | Sort-Object) -join '|') -cne (($pgMethods | Sort-Object) -join '|')){throw 'CORE_POSTGRES_METHOD_INVENTORY_MISMATCH'}
        $total+=$cases.Count
        Copy-Item -LiteralPath $reportPath -Destination $reportRoot
    }
    $result.backendCases=$total
    $result.postgresCases=$pgMethods.Count
    $manifest=Get-Content -LiteralPath (Join-Path $env:TASK_C_PRIVATE_DIRECTORY 'task-c-runtime.txt')
    $runLine=@($manifest | Where-Object {$_ -match '^taskRun=[a-f0-9-]{36}$'})
    if($runLine.Count -ne 1){throw 'CORE_OWNED_PG_MANIFEST_INVALID'}
    $taskRun=$runLine[0].Substring(8)
    # Ryuk can finish after the Maven JVM exits. Observe only this execution; never delete as fallback.
    $cleanupDeadline=[DateTime]::UtcNow.AddSeconds(30)
    do{
        $clean=$true
        foreach($kind in @('container','volume')){
            $left=if($kind -ceq 'container'){& docker ps -aq --filter ('label=com.elogistic.task-c.run='+$taskRun)}else{& docker volume ls -q --filter ('label=com.elogistic.task-c.run='+$taskRun)}
            if($LASTEXITCODE -ne 0){throw 'CORE_OWNED_PG_CLEANUP_INSPECTION_FAILED'}
            if(@($left | Where-Object {$_ -and $_.Trim()}).Count -gt 0){$clean=$false}
        }
        if($clean){break}
        Start-Sleep -Milliseconds 500
    }while([DateTime]::UtcNow -lt $cleanupDeadline)
    if(-not $clean){throw 'CORE_OWNED_PG_CLEANUP_FAILED'}
    Invoke-CoreGate 'docker-image' 'docker' @('build','--file','infra/docker/iam-local.Dockerfile','--tag','argopost-core-check:local','--tag','argopost-configuration-check:local','.')
    foreach($kind in @('staff','configuration')){
        $flag=if($kind -ceq 'staff'){'--owned-local-core-check'}else{'--owned-local-configuration-check'}
        Invoke-CoreGate ('docker-'+$kind) $node @((('scripts/dev/verify-'+$kind+'-docker.mjs')),$flag)
        $log=Get-Content -LiteralPath (Join-Path $runRoot ('docker-'+$kind+'.private.log')) -Raw
        $pattern=if($kind -ceq 'staff'){'STAFF_DOCKER_SMOKE_PASS (argopost-staff-check-[a-f0-9]{12})'}else{'CONFIGURATION_DOCKER_PASS (argopost-configuration-check-[a-f0-9]{12})'}
        if($log -notmatch $pattern){throw 'CORE_DOCKER_SUCCESS_RECEIPT_MISSING'}
        $project=$Matches[1]
        $ownedDir=Join-Path $repoRoot ('.demo/menu6-review/'+$project)
        $safe=Get-Content -LiteralPath (Join-Path $ownedDir 'safe-result.json') -Raw | ConvertFrom-Json
        $cleanup=Get-Content -LiteralPath (Join-Path $ownedDir 'safe-cleanup.json') -Raw | ConvertFrom-Json
        if($safe.status -cne 'passed' -or $cleanup.project -cne $project -or -not $cleanup.containersAbsent -or -not $cleanup.volumesAbsent){throw 'CORE_DOCKER_RESULT_OR_CLEANUP_INVALID'}
        $result['docker'+$kind+'Project']=$project
    }
    $phase='FINAL_PRESERVATION'
    if((Get-SourceSnapshot) -cne $sourceBefore){throw 'CORE_SOURCE_CHANGED_DURING_EXECUTION'}
    if((Get-PreviewSnapshot) -cne $previewBefore){throw 'CORE_EXISTING_PREVIEW_STATE_CHANGED_NO_AUTOMATIC_RESTORE'}
    $result.sourceUnchanged=$true
    $result.existingPreviewStateUnchanged=$true
    $result.ownedPostgresAbsent=$true
    $result.status='passed'
    Save-Result
    Write-Output ('CORE_ALL_SELECTED_GATES_PASS '+$runRoot)
}catch{
    if($null -ne $result){$result.status='failed';$result.failurePhase=$phase;Save-Result;Write-Output ('CORE_FAILED '+$phase+' '+$runRoot)}
    throw
}finally{
    foreach($key in $saved.Keys){[Environment]::SetEnvironmentVariable($key,$saved[$key])}
}
