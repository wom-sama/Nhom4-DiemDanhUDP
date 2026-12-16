# Integration test for launching the local demo without an interactive console.
$ErrorActionPreference='Stop'
$root=Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$launcher=Join-Path $root 'Chay-demo.cmd'
if(-not (Test-Path -LiteralPath $launcher -PathType Leaf)){throw 'Missing direct launcher'}
$dir=Join-Path $root 'build\run\classroom'
$begin=[DateTime]::UtcNow
$oldEncoding=[Console]::OutputEncoding
try{
    [Console]::OutputEncoding=[Text.UTF8Encoding]::new($false)
    $log=& $launcher --no-pause
    if($LASTEXITCODE -ne 0){throw "Demo failed: $LASTEXITCODE"}
}finally{[Console]::OutputEncoding=$oldEncoding}
$log=$log -join [Environment]::NewLine
foreach($part in '127.0.0.1','HTTPS','UDP','TICKET_QR','RECORDED_DROPPED','RETRY_SAME_BYTES',
    '08:00:05','08:00:09','WAIT_NETWORK','409_PENDING','ABSENT_AFTER_IN_PERSON_CHECK',
    'FOUND_AFTER_3_ACK_LOSSES','BAD_TAG_NO_RECEIPT','HTTPS_SAME_FRAME','PASS network 20'){
    if(-not $log.Contains($part)){throw "Missing direct output: $part"}
}
if($log -match 'Bearer |BEGIN .*PRIVATE KEY|[A-Fa-f0-9]{32,}|[A-Za-z0-9_-]{44,}|\uFFFD'){throw 'Unexpected sensitive material or encoding error'}
foreach($f in 'trace.csv','trace-roster.csv','demo-qr.png','demo.txt'){
    if((Get-Item -LiteralPath (Join-Path $dir $f)).LastWriteTimeUtc -lt $begin){throw "Not regenerated: $f"}
}
$observed=Import-Csv -Encoding UTF8 -LiteralPath (Join-Path $dir 'trace.csv')
$archived=Import-Csv -Encoding UTF8 -LiteralPath (Join-Path $root 'classroom\evidence\trace.csv')
if($observed.Count -ne 30){throw 'Expected 30 events'}
for($i=0;$i -lt $observed.Count;$i++){
    foreach($k in 'seq','actor','operation','result','payload_bytes','first_two_hex','recorded_local'){
        if($archived[$i].$k -cne $observed[$i].$k){throw "Mismatch in $k at $i"}
    }
    if($observed[$i].sha256_12 -and -not $log.Contains($observed[$i].sha256_12)){throw "Missing frame fingerprint at $i"}
}
$book=Import-Csv -Encoding UTF8 -LiteralPath (Join-Path $dir 'trace-roster.csv')
if($book.Count -ne 2 -or $book[0].decision -ne 'SUPPORTED' -or $book[1].decision -ne 'ABSENT'){throw 'Wrong roster'}
Write-Output $log
Write-Output 'PASS direct local launcher, 30 live events, 2 results'
