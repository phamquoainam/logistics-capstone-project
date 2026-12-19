#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName='measure')]
param(
    [Parameter(Mandatory,ParameterSetName='check')][switch]$CheckOnly,
    [Parameter(Mandatory,ParameterSetName='measure')][string]$OutputDirectory,
    [Parameter(Mandatory,ParameterSetName='measure')][string]$PublishedCommit,
    [string]$Lib = (Join-Path $env:TEMP 'argopost-rq4-lib')
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$IsWindows -or [Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64') {
    throw 'The pinned JNI library requires Windows x64.'
}
$root = (Resolve-Path "$PSScriptRoot/../../..").Path
$data = "$root/quality/datasets/rq4"
$Lib = [IO.Path]::GetFullPath($Lib, $PWD.Path)
[IO.Directory]::CreateDirectory($Lib) | Out-Null
$jars = foreach ($entry in Get-Content "$PSScriptRoot/lib.sha256") {
    $hash, $path = $entry -split ' '
    $jar = Join-Path $Lib (Split-Path $path -Leaf)
    if (!(Test-Path -LiteralPath $jar)) {
        Invoke-WebRequest "https://repo.maven.apache.org/maven2/$path" -OutFile $jar
    }
    if ((Get-FileHash -LiteralPath $jar).Hash -ne $hash) { throw "Jar mismatch $path" }
    $jar
}
$inputs = node "$PSScriptRoot/dataset.mjs"
$inputs
$build = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP "rq4-$([guid]::NewGuid())")).FullName
$cp = (@($build) + $jars) -join ';'
javac --release 21 -cp $cp -d $build "$PSScriptRoot/Rq4.java"
$opts = @("-Djava.io.tmpdir=$build", '-Xms128m', '-Xmx512m', '-cp', $cp, 'Rq4')
java @opts check
if ($CheckOnly) { return }
$sha = git -C $root rev-parse HEAD
if ($sha -cne $PublishedCommit -or (git -C $root status --porcelain -- quality/benchmarks/rq4 quality/datasets/rq4)) {
    throw 'Expected clean benchmark inputs at the published commit'
}
$out = (New-Item -ItemType Directory -Path $OutputDirectory).FullName
$cpu = (Get-ItemProperty 'HKLM:/HARDWARE/DESCRIPTION/System/CentralProcessor/0').ProcessorNameString
@(
    "commit=$sha"
    "cpu=$cpu"
    "os=$([Environment]::OSVersion.VersionString) processors=$([Environment]::ProcessorCount)"
    "jdk=$(java --version | Select-Object -First 1) node=$(node --version) pwsh=$($PSVersionTable.PSVersion)"
    'native Windows x64, no container, heap 128..512 MiB'
    'seed=20261219 graph=9x9 capacity=4*n depot=40 horizon_s=28800 max_stops=50'
    'OR-Tools=9.14.6206 PATH_CHEAPEST_ARC GREEDY_DESCENT limit_ms=2000'
    'processes=2 warmup_rounds=2 measured_rounds=7 per process'
    $inputs
) | Set-Content "$out/run.txt" -Encoding utf8NoBOM
foreach ($run in 1,2) {
    "start_$run=$([DateTimeOffset]::UtcNow.ToString('o'))" | Add-Content "$out/run.txt"
    java @opts $run $data "$out/raw-$run.csv"
    "end_$run=$([DateTimeOffset]::UtcNow.ToString('o'))" | Add-Content "$out/run.txt"
}
node "$PSScriptRoot/report.mjs" $out
