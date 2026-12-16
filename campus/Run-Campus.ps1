[CmdletBinding()]
param([ValidateSet('policy','api','network','cohort','tap','all')][string]$Mode='all')
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
try {
    $h2=Join-Path $root 'lib\h2-2.5.252.jar'
    $qr=Join-Path $root 'campus\core-3.5.4.jar'
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $h2).Hash -ne '90B11DC413DA82070EF15FC943282C1408E6FFD34FA68998335FEA8603B5FF20'){throw 'Invalid H2 SHA-256'}
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $qr).Hash -ne '71DE5D89341B5FCF5DD89DA7F44E84D825D0E084CDF3EC77C9ABE26B0F0CEB13'){throw 'Invalid ZXing SHA-256'}
    $jdk=if($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")){"$env:JAVA_HOME\bin"}else{Split-Path (Get-Command javac.exe).Source}
    $classes=Join-Path $root 'build\campus'
    $dir=Join-Path $root 'build\run\campus'
    New-Item -ItemType Directory -Force -Path $classes,$dir | Out-Null
    $sources=(Get-ChildItem -File 'src/ltm/*.java','test/ltm/*.java','campus/*.java').FullName
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp "$h2;$qr" -d $classes $sources
    if($LASTEXITCODE -ne 0){throw 'Build failed. Requires JDK 21+.'}
    Set-Location -LiteralPath $dir
    $runs=[ordered]@{policy='PolicyTest';api='CampusTest';network='NetworkTest';cohort='CohortTest';tap='TapTest'}
    foreach($k in $runs.Keys){
        if($Mode -ne 'all' -and $Mode -ne $k){continue}
        $file=Join-Path $dir "$k.txt"
        $lines=& "$jdk\java.exe" -Xmx192m '-Djava.awt.headless=true' '-Dfile.encoding=UTF-8' -cp "$classes;$h2;$qr" "ltm.$($runs[$k])"
        if($LASTEXITCODE -ne 0){ $lines | Select-Object -Last 6; throw "Failed $k. Discard previous $k results." }
        $lines | Set-Content -Encoding utf8 -LiteralPath $file
        $lines | Select-Object -Last 1
    }
    Write-Output "New results in $dir"
} finally { Pop-Location }
