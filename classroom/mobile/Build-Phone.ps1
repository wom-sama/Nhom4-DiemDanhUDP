param([string]$Sdk = "$env:LOCALAPPDATA\Android\Sdk")
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $root
$tools="$Sdk\build-tools\36.0.0"
$api="$Sdk\platforms\android-36\android.jar"
$dest=Join-Path $root 'build\classphone'
New-Item -ItemType Directory "$dest\classes","$dest\dex" -Force | Out-Null
function Invoke-JavaLabStep([string]$exe,[string[]]$params){
    & $exe @params
    if($LASTEXITCODE -ne 0){throw "$exe failed ($LASTEXITCODE)"}
}
$common=@('src/main/java/ltm/Wire.java','src/main/java/ltm/Client.java','src/main/java/ltm/Form.java','src/main/java/ltm/Reject.java','classroom/mobile/KeyActivity.java')
Invoke-JavaLabStep 'javac' (@('-encoding','UTF-8','--release','8','-Xlint:-options','-cp',$api,'-d',"$dest/classes")+$common)
$list=(Get-ChildItem -File "$dest/classes/ltm/*.class").FullName
Invoke-JavaLabStep 'java' (@('-Xmx384m','-cp',"$tools/lib/d8.jar",'com.android.tools.r8.D8','--min-api','30','--lib',$api,'--output',"$dest/dex")+$list)
Invoke-JavaLabStep "$tools/aapt2.exe" @('link','-o',"$dest/lab-unsigned.apk",'-I',$api,'--manifest',"$root/classroom/mobile/AndroidManifest.xml")
Push-Location "$dest/dex"
try{Invoke-JavaLabStep "$tools/aapt.exe" @('add',"$dest/lab-unsigned.apk",'classes.dex')}finally{Pop-Location}
Invoke-JavaLabStep "$tools/zipalign.exe" @('-f','4',"$dest/lab-unsigned.apk","$dest/lab-aligned.apk")
$env:LTM_SIGN=[guid]::NewGuid().ToString()
$k="$dest/" + [guid]::NewGuid().ToString() + ".p12"
try{
    $homeLine=(& java -XshowSettings:properties -version 2>&1 | Select-String '^\s*java\.home\s*=' | Select-Object -First 1)
    $keytool=Join-Path ($homeLine.ToString().Split('=',2)[1].Trim()) 'bin/keytool.exe'
    Invoke-JavaLabStep $keytool @('-genkeypair','-alias','trial','-keyalg','EC','-groupname','secp256r1','-dname','CN=Lab','-validity','1','-keystore',$k,'-storepass:env','LTM_SIGN','-noprompt')
    Invoke-JavaLabStep 'java' @('-jar',"$tools/lib/apksigner.jar",'sign','--ks',$k,'--ks-pass','env:LTM_SIGN','--out',"$dest/lab-test.apk","$dest/lab-aligned.apk")
    Invoke-JavaLabStep 'java' @('-jar',"$tools/lib/apksigner.jar",'verify',"$dest/lab-test.apk")
}finally{
    if(Test-Path -LiteralPath $k){Remove-Item -LiteralPath $k}
    $env:LTM_SIGN=$null
}
Get-Item "$dest/lab-test.apk" | Select-Object Name,Length
