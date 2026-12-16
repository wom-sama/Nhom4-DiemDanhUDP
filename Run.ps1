[CmdletBinding()]
param([ValidateSet('test','demo','load','hundred','all','android','edge')][string]$Case='demo',
      [string]$Sdk="$env:LOCALAPPDATA\Android\Sdk")
$ErrorActionPreference='Stop'
$before=[Console]::OutputEncoding
Push-Location -LiteralPath $PSScriptRoot
try{
    [Console]::OutputEncoding=[Text.UTF8Encoding]::new($false)
    $e=[Text.UTF8Encoding]::new($false)
    $hash='90B11DC413DA82070EF15FC943282C1408E6FFD34FA68998335FEA8603B5FF20'
    if((Get-FileHash -Algorithm SHA256 -LiteralPath 'lib\h2-2.5.252.jar').Hash -ne $hash){throw 'Verify the H2 2.5.252 JAR from Maven Central'}
    $jdk=if($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")){"$env:JAVA_HOME\bin"}else{Split-Path (Get-Command javac.exe).Source}
    $files=(Get-ChildItem -File 'src/ltm/*.java','test/ltm/*.java').FullName
    New-Item -ItemType Directory -Force -Path 'build/classes','evidence'|Out-Null
    & "$jdk\javac.exe" -encoding UTF-8 --release 21 -cp lib/h2-2.5.252.jar -d build/classes $files
    if($LASTEXITCODE -ne 0){throw 'Compilation failed. JDK 21 or newer required.'}
    $classpath=(Join-Path $PSScriptRoot 'build\classes')+';'+(Join-Path $PSScriptRoot 'lib\h2-2.5.252.jar')
    New-Item -ItemType Directory -Force -Path 'build\run\evidence' | Out-Null
    Set-Location -LiteralPath (Join-Path $PSScriptRoot 'build\run')
    function Invoke-LtmCheck([string]$main,[string[]]$extra=@()){
        $log=& "$jdk\java.exe" -Xmx192m '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' -cp $classpath "ltm.$main" @extra
        $status=$LASTEXITCODE
        $log | Write-Output
        if($status -ne 0){throw "ltm.$main failed ($status)"}
        if($main -eq 'Check'){[IO.File]::WriteAllLines((Join-Path $PSScriptRoot 'build/run/evidence/checks.txt'),[string[]]$log,$e)}
    }
    if($Case -in @('all','test')){Invoke-LtmCheck 'Check'}
    if($Case -in @('all','demo')){Invoke-LtmCheck 'Demo'}
    if($Case -in @('all','load')){Invoke-LtmCheck 'Load'}
    if($Case -in @('all','hundred')){Invoke-LtmCheck 'Load' @('hundred')}
    if($Case -in @('android','edge')){
        $adb="$Sdk\platform-tools\adb.exe"
        $name=& $adb -s emulator-5580 emu avd name | Select-Object -First 1
        if(!$name -or $name.Trim() -ne 'G4Lab'){throw 'Run only on the disposable G4Lab AVD, emulator-5580'}
        if($Case -eq 'android'){Invoke-LtmCheck 'Guest' @($adb)}
        else {
            try{
                & $adb -s emulator-5580 emu network speed edge
                & $adb -s emulator-5580 emu network delay '80:180'
                & $adb -s emulator-5580 emu network status
                Invoke-LtmCheck 'Guest' @($adb,'edge')
            }finally{
                & $adb -s emulator-5580 emu network speed full
                & $adb -s emulator-5580 emu network delay none
            }
        }
    }
    Write-Output "New evidence in $PSScriptRoot\build\run\evidence"
}finally{Pop-Location;[Console]::OutputEncoding=$before}
