[CmdletBinding()]
param([ValidateSet('demo','online','frames','evidence','routes','ledger','zone','wifi','review','proof','boundary','teaching','observations','stagger','cohort','network','roundtrip','term','load','phone','changed','preexisting','handoff','offline','all')][string]$Mode='all',
      [ValidateSet(100,10000)][int]$People=100,
      [ValidateSet(1,4,8)][int]$Nodes=1,
      [ValidateRange(0,12)][int]$Run=0,
      [ValidateSet('ONLINE','DELIVER','FAST','WAIT80','PAIR80','PACED80','RETRY80')][string]$Network='ONLINE')
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
try {
    if ($Mode -eq 'load') {
        . (Join-Path $PSScriptRoot 'LoadConfig.ps1')
        $settings = Read-LabLoadConfig (Join-Path $root '.env') $PSBoundParameters
        $People = [int]$settings.People
        $Nodes = [int]$settings.Nodes
        $Network = $settings.Network
    }
    $h2=Join-Path $root 'lib\h2-2.5.252.jar'
    $qr=Join-Path $root 'lib\core-3.5.4.jar'
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $h2).Hash -ne '90B11DC413DA82070EF15FC943282C1408E6FFD34FA68998335FEA8603B5FF20'){throw 'Invalid H2 SHA-256'}
    if((Get-FileHash -Algorithm SHA256 -LiteralPath $qr).Hash -ne '71DE5D89341B5FCF5DD89DA7F44E84D825D0E084CDF3EC77C9ABE26B0F0CEB13'){throw 'Invalid ZXing SHA-256'}
    if((Get-FileHash "$root/src/test/resources/cohorts.csv").Hash -ne 'D3B688431666CFA33750CE3F2FEC27CA145C3F6F0482BD76F272149453C7767C'){throw 'Old cohorts.csv changed'}
    if((Get-FileHash "$root/src/test/resources/ground-truth.csv.gz").Hash -ne '077F619C2886E9EC14DA874B2B390B6E1E34BB43EF4B95F5F8DF96364DC2A3D2'){throw 'Old ground truth changed'}
    $jdk=if($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")){"$env:JAVA_HOME\bin"}else{Split-Path (Get-Command javac.exe).Source}
    $classes=Join-Path $root 'build\classes\main'
    $tests=Join-Path $root 'build\classes\test'
    $dir=Join-Path $root 'build\run\classroom'
    New-Item -ItemType Directory -Force -Path $classes,$tests,$dir | Out-Null
    $sources=(Get-ChildItem -File 'src/main/java/ltm/*.java').FullName
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp "$h2;$qr" -d $classes $sources
    if($LASTEXITCODE -ne 0){throw 'Build failed. Requires JDK 21+.'}
    $testSources=(Get-ChildItem -File 'src/test/java/ltm/*.java').FullName
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp "$classes;$h2;$qr" -d $tests $testSources
    if($LASTEXITCODE -ne 0){throw 'Cannot compile the test clients.'}
    Set-Location -LiteralPath $dir
    $runs=[ordered]@{online='OnlineTest';frames='FrameTest';evidence='EvidenceTest';routes='RoutesTest';ledger='LedgerTest';zone='ZoneTest';wifi='ZoneSocketTest';review='ReviewTest';proof='ProofTest';boundary='BoundaryTest';teaching='TeachingTest';observations='ObservationTest';stagger='StaggerTest';cohort='ReplayTest';network='TraceTest';roundtrip='RoundTripTest';term='TermTest';load='LoadTest'}
    if($Mode -in @('phone','changed','preexisting','handoff','offline')){ $runs[$Mode]='PhoneTest' }
    if($Mode -eq 'demo'){
        $encodingBefore=[Console]::OutputEncoding
        try{
            [Console]::OutputEncoding=[Text.UTF8Encoding]::new($false)
            & "$jdk\java.exe" -Xmx384m "-Dlab.root=$root" '-Djava.awt.headless=true' '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' -cp "$tests;$classes;$h2;$qr" ltm.TraceTest --demo |
              Tee-Object -Variable display | Where-Object {$_ -notmatch '^OK [0-9]'}
            if($LASTEXITCODE -ne 0){ throw 'Demo failed. Discard previous output.' }
            $display | Set-Content -LiteralPath (Join-Path $dir 'demo.txt') -Encoding utf8
            Write-Output "CSV: $dir\trace.csv"
            Write-Output "CSV: $dir\trace-roster.csv"
        }finally{[Console]::OutputEncoding=$encodingBefore}
        return
    }
    foreach($k in $runs.Keys){
        if($Mode -ne 'all' -and $Mode -ne $k){continue}
        $file=Join-Path $dir "$k.txt"
        $extra=@()
        if($k -in @('phone','changed','preexisting','handoff','offline')){
            $extra=@("$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",$k)
        }
        if($k -eq 'load'){
            if($People -eq 100 -and $Nodes -ne 1){throw 'A single class needs one ledger.'}
            $networkMode=$Network.ToUpperInvariant()
            $extra=@($People,$Nodes,$Run,$networkMode)
            $stem=if($networkMode -eq "FAST"){"CLASS"}else{$networkMode}
            $file=Join-Path $dir "$stem-$People-$Nodes-$Run.txt"
        }
        $lines=& "$jdk\java.exe" -Xmx768m '-Djdk.virtualThreadScheduler.parallelism=16' "-Dlab.root=$root" '-Djava.awt.headless=true' '-Dfile.encoding=UTF-8' -cp "$tests;$classes;$h2;$qr" "ltm.$($runs[$k])" @extra
        if($LASTEXITCODE -ne 0){ $lines | Select-Object -Last 6; throw "Failed $k. Discard previous $k results." }
        $lines | Set-Content -Encoding utf8 -LiteralPath $file
        if($k -eq 'wifi' -and $Mode -eq 'wifi'){
            Import-Csv -LiteralPath "$dir/zone-sockets.csv" |
                Select-Object case,acks,first_supported,first_check,first_wait,review_rows,wrong_accept,closed | Format-Table -AutoSize
            Write-Output 'OUTSIDE: check the flagged person. BORDER: retry only. OUTAGE: defer.'
            Write-Output 'BOTH_WRONG: a matching but incorrect location can still pass.'
        }
        $lines | Select-Object -Last 1
    }
    Write-Output "New results in $dir"
} finally { Pop-Location }
