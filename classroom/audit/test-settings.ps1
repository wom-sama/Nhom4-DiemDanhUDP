# Run from a clean checkout. Never replace a user's own .env.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath "$PSScriptRoot/../..").Path
$path = Join-Path $root '.env'
if (Test-Path -LiteralPath $path) { throw 'Use a clean checkout without a local .env.' }
$runner = Join-Path $root 'classroom/Run-Classroom.ps1'
$keys = 'LTM_LOAD_NETWORK','LTM_LOAD_PEOPLE','LTM_LOAD_NODES'
$saved = @{}
foreach ($key in $keys) {
    $saved[$key] = [Environment]::GetEnvironmentVariable($key)
    [Environment]::SetEnvironmentVariable($key, $null)
}
function Assert-LoadRun([string]$Expected, [string[]]$Extra = @()) {
    $log = & powershell.exe -NoProfile -File $runner load -Run 11 @Extra
    if ($LASTEXITCODE -ne 0 -or !(($log -join ' ') -match "$Expected-100-1-11,")) { throw "Expected profile $Expected" }
    Write-Output "PASS $Expected"
}
try {
    Assert-LoadRun 'CLASS'
    Set-Content -LiteralPath $path -Value @('# Local test','LTM_LOAD_NETWORK=WAIT80','LTM_LOAD_PEOPLE=100','LTM_LOAD_NODES=1') -Encoding ascii
    Assert-LoadRun 'WAIT80'
    $env:LTM_LOAD_NETWORK = 'PACED80'
    Assert-LoadRun 'PACED80'
    Assert-LoadRun 'CLASS' @('-Network','FAST')
    [Environment]::SetEnvironmentVariable('LTM_LOAD_NETWORK',$null)
    foreach($line in @('LTM_LOAD_NETWORK=bad','LTM_LOAD_PEOPLE=people','LTM_LOAD_NODES=4',
        'LTM_LOAD_NODES=01',"LTM_LOAD_NETWORK=WAIT80`nLTM_LOAD_NETWORK=FAST",
        'OTHER=FAST','LTM_LOAD_PEOPLE=$(Get-Random)')) {
        Set-Content -LiteralPath $path -Value $line -Encoding ascii
        $feedback = & powershell.exe -NoProfile -File $runner load -Run 11 2>&1
        if ($LASTEXITCODE -eq 0 -or !(($feedback -join ' ') -match 'Load configuration')) {throw 'Expected rejection by the configuration parser'}
    }
    Write-Output 'PASS 7 invalid inputs'
} finally {
    foreach ($key in $keys) { [Environment]::SetEnvironmentVariable($key,$saved[$key]) }
    if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path }
}

# The final child process deliberately rejects an invalid test case.
exit 0
