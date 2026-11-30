param([Parameter(Mandatory=$true)][string]$Worktree,[Parameter(Mandatory=$true)][string]$PrivateDirectory,[Parameter(Mandatory=$true)][string]$Tests)
$ErrorActionPreference='Stop'
$arguments=@('-o','-B','-ntp','--settings',(Join-Path $Worktree 'scripts/ci/maven-settings.xml'),'-Dmaven.repo.local=D:\TLCN\e-logistic\.demo\maven-repository','-Ptestcontainers-postgres',('-Dtest='+$Tests),'test')
Push-Location -LiteralPath (Join-Path $Worktree 'app/backend')
try {
    $started=[DateTime]::UtcNow
    & .\mvnw.cmd @arguments *> (Join-Path $PrivateDirectory 'maven.private.log')
    $code=$LASTEXITCODE
    $cases=@()
    foreach($file in Get-ChildItem 'target/surefire-reports/TEST-*.xml' -ErrorAction SilentlyContinue){
        if($file.LastWriteTimeUtc -lt $started){continue}
        Copy-Item -LiteralPath $file.FullName -Destination (Join-Path $PrivateDirectory $file.Name)
        [xml]$xml=[IO.File]::ReadAllText($file.FullName)
        foreach($case in $xml.testsuite.testcase){
            $status=if($case.failure){'FAIL'}elseif($case.error){'ERROR'}elseif($case.skipped){'SKIP'}else{'PASS'}
            $cases+=@{suite=[string]$case.classname;test=[string]$case.name;status=$status}
        }
    }
    $summary=@{mavenExit=$code;tests=$cases.Count;passed=@($cases|Where-Object status -eq 'PASS').Count;failed=@($cases|Where-Object status -in @('FAIL','ERROR')).Count;skipped=@($cases|Where-Object status -eq 'SKIP').Count;cases=$cases}
    $summary|ConvertTo-Json -Depth 5|Set-Content -LiteralPath (Join-Path $PrivateDirectory 'runner-completed.json') -Encoding UTF8
    Write-Output ('S1_SELECTED_MAVEN_EXIT='+$code+' CASES='+$cases.Count+' PASS='+$summary.passed+' FAIL='+$summary.failed+' SKIP='+$summary.skipped)
} finally {Pop-Location}
exit $code
