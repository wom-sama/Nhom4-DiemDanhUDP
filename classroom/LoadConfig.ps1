# Only load-test settings. Never evaluate a .env file as a PowerShell script.
function Read-LabLoadConfig([string]$File, [System.Collections.IDictionary]$Arguments) {
    $valid = @{
        LTM_LOAD_PEOPLE = @('100','10000')
        LTM_LOAD_NODES = @('1','4','8')
        LTM_LOAD_NETWORK = @('ONLINE','DELIVER','FAST','WAIT80','PAIR80','PACED80','RETRY80')
    }
    $local = @{}
    if (Test-Path -LiteralPath $File -PathType Leaf) {
        if ((Get-Item -LiteralPath $File -Force).Length -gt 4096) { throw 'Load configuration is too large.' }
        foreach ($line in [IO.File]::ReadAllLines($File)) {
            $entry=$line.Trim()
            if (!$entry -or $entry.StartsWith('#')) { continue }
            if ($entry -cnotmatch '^(LTM_LOAD_[A-Z]+)=([A-Z0-9]+)$') {throw 'Load configuration has an invalid entry.'}
            $key=$Matches[1]
            $value=$Matches[2]
            if (!$valid.ContainsKey($key) -or $local.ContainsKey($key) -or $value -cnotin $valid[$key]) {
                throw 'Load configuration contains an unknown key, duplicate or disallowed value.'
            }
            $local[$key]=$value
        }
    }
    $settings=@{}
    foreach($name in 'People','Nodes','Network'){
        $key='LTM_LOAD_'+$name.ToUpperInvariant()
        $value=$valid[$key][0]
        if ($local.ContainsKey($key)) {$value=$local[$key]}
        $processValue=[Environment]::GetEnvironmentVariable($key)
        if ($processValue) {$value=$processValue}
        if ($Arguments.ContainsKey($name)) {$value=([string]$Arguments[$name]).ToUpperInvariant()}
        if ($value -cnotin $valid[$key]) {throw "Load configuration value rejected for $key."}
        $settings[$name]=$value
    }
    if ($settings.People -eq '100' -and $settings.Nodes -ne '1') {throw 'Load configuration needs one node for one class.'}
    if ($settings.Network -in @('ONLINE','DELIVER') -and $settings.Nodes -ne '1') {throw 'ONLINE requires one code directory.'}
    return $settings
}