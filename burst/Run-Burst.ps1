[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
try {
    $lib=Join-Path $root 'lib\h2-2.5.252.jar'
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $lib).Hash -ne '90B11DC413DA82070EF15FC943282C1408E6FFD34FA68998335FEA8603B5FF20'){throw 'Invalid H2 SHA-256'}
    $jdk=if($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")){"$env:JAVA_HOME\bin"}else{Split-Path (Get-Command javac.exe).Source}
    $classes=Join-Path $root 'build\burst'
    $dir=Join-Path $root 'build\run'
    New-Item -ItemType Directory -Force -Path $classes,$dir | Out-Null
    $sources=(Get-ChildItem -File 'src/ltm/*.java','test/ltm/*.java','burst/*.java').FullName
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp $lib -d $classes $sources
    if($LASTEXITCODE -ne 0){throw 'Compilation failed. JDK 21 or newer required.'}
    Set-Location -LiteralPath $dir
    & "$jdk\java.exe" -Xmx192m '-Dfile.encoding=UTF-8' -cp "$classes;$lib" ltm.RowScope
    if($LASTEXITCODE -ne 0){throw 'Row query tests failed. Discard previous results in build/run/burst.'}
    & "$jdk\java.exe" -Xmx192m '-Dfile.encoding=UTF-8' -cp "$classes;$lib" ltm.Burst
    if($LASTEXITCODE -ne 0){throw 'Network tests failed. Discard previous results in build/run/burst.'}
    Write-Output "New results in $dir\burst"
} finally {
    Pop-Location
}
