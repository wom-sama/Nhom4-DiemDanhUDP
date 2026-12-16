[CmdletBinding()]
param(
    [ValidateSet(100,10000)][int]$People=100,
    [ValidateSet("READY","PRESS","ROOM","OVERLAP")][string]$Pathway="PRESS",
    [ValidateSet(1,4,8)][int]$Nodes=1,
    [ValidateRange(0,12)][int]$Run=1,
    [switch]$QueueTest,
    [ValidateSet("single","queue","group")][string]$Receiver="single"
)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
try {
    if($People -eq 100 -and $Nodes -ne 1){throw 'A class belongs to one node.'}
    $lib=Join-Path $root 'lib\h2-2.5.252.jar'
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $lib).Hash -ne '90B11DC413DA82070EF15FC943282C1408E6FFD34FA68998335FEA8603B5FF20'){throw 'Invalid H2 SHA-256'}
    $jdk=if($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")){"$env:JAVA_HOME\bin"}else{Split-Path (Get-Command javac.exe).Source}
    $classes=Join-Path $root 'build\scale'
    $dir=Join-Path $root 'build\run\scale'
    New-Item -ItemType Directory -Force -Path $classes,$dir | Out-Null
    $sources=(Get-ChildItem -File 'src/ltm/*.java','test/ltm/*.java','scale/*.java','campus/Federation.java','campus/Room.java','campus/CardDesk.java','campus/Campus.java').FullName
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp $lib -d $classes $sources
    if($LASTEXITCODE -ne 0){throw 'Build failed. JDK 21+ required.'}
    Set-Location -LiteralPath $dir
    if($QueueTest){
        & "$jdk\java.exe" -Xmx192m '-Dfile.encoding=UTF-8' -cp "$classes;$lib" ltm.QueueTest
        if($LASTEXITCODE -ne 0){throw 'Queue test failed'}
        return
    }
    & "$jdk\java.exe" -Xmx768m '-Dfile.encoding=UTF-8' '-Djdk.virtualThreadScheduler.parallelism=16' -cp "$classes;$lib" ltm.Scale $People $Pathway $Nodes $Run $Receiver
    if($LASTEXITCODE -ne 0){throw 'Scale experiment failed. Discard the files for this run.'}
} finally { Pop-Location }
