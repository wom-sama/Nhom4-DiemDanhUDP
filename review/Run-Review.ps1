[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
try {
    $hash='90B11DC413DA82070EF15FC943282C1408E6FFD34FA68998335FEA8603B5FF20'
    $lib=Join-Path $root 'lib\h2-2.5.252.jar'
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $lib).Hash -ne $hash){throw 'Invalid H2 SHA-256'}
    $jdk=if($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")){"$env:JAVA_HOME\bin"}else{Split-Path (Get-Command javac.exe).Source}
    $classes=Join-Path $root 'build\review'
    $dir=Join-Path $root 'build\run'
    New-Item -ItemType Directory -Force -Path $classes,$dir | Out-Null
    $javaFiles=(Get-ChildItem -File 'src/ltm/*.java','test/ltm/*.java','review/*.java').FullName
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp $lib -d $classes $javaFiles
    if($LASTEXITCODE -ne 0){throw 'Compilation failed. JDK 21 or newer required.'}
    Set-Location -LiteralPath $dir
    & "$jdk\java.exe" -Xmx192m '-Dfile.encoding=UTF-8' -cp "$classes;$lib" ltm.ReviewCheck
    if($LASTEXITCODE -ne 0){throw 'Review checks did not pass. Discard any previous results in build/run/review.'}
    & "$jdk\java.exe" -Xmx192m '-Dfile.encoding=UTF-8' -cp "$classes;$lib" ltm.CompareReview
    if($LASTEXITCODE -ne 0){throw 'Performance test failed. Discard any previous results in build/run/review.'}
    Write-Output "New measurements in $dir\review"
} finally {
    Pop-Location
}


