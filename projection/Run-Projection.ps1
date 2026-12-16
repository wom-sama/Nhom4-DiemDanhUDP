[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
try {
    $qr=Join-Path $root 'campus\core-3.5.4.jar'
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $qr).Hash -ne '71DE5D89341B5FCF5DD89DA7F44E84D825D0E084CDF3EC77C9ABE26B0F0CEB13'){throw 'Invalid ZXing SHA-256'}
    $jdk=if($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")){"$env:JAVA_HOME\bin"}else{Split-Path (Get-Command javac.exe).Source}
    $classes=Join-Path $root 'build\projection'
    $dir=Join-Path $root 'build\run\projection'
    New-Item -ItemType Directory -Force -Path $classes,$dir | Out-Null
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp "$qr" -d $classes .\campus\Projection.java .\projection\ProjectionTest.java
    if($LASTEXITCODE -ne 0){throw 'Build failed. Requires JDK 21+.'}
    $result=& "$jdk\java.exe" -Xmx128m '-Djava.awt.headless=true' '-Dfile.encoding=UTF-8' -cp "$classes;$qr" ltm.ProjectionTest
    $status=$LASTEXITCODE
    $result | Set-Content -LiteralPath "$dir\checks.txt" -Encoding UTF8
    $result
    if($status -ne 0){throw 'ProjectionTest failed.'}
} finally {Pop-Location}
