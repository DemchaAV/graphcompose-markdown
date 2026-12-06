# Prints the machine the performance scenario runs on, and what else is running.
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/perf/env.ps1 [-ProcessesOnly]
param([switch]$ProcessesOnly)

$ErrorActionPreference = 'Continue'

if (-not $ProcessesOnly) {
    $os = Get-CimInstance Win32_OperatingSystem
    $cs = Get-CimInstance Win32_ComputerSystem
    "os=$($os.Caption) $($os.Version) $($os.OSArchitecture)"
    foreach ($cpu in Get-CimInstance Win32_Processor) {
        "cpu=$($cpu.Name.Trim()) cores=$($cpu.NumberOfCores) logical=$($cpu.NumberOfLogicalProcessors) maxMHz=$($cpu.MaxClockSpeed)"
    }
    "ram.bytes=$($cs.TotalPhysicalMemory)"
    "ram.free.bytes=$([long]$os.FreePhysicalMemory * 1024)"
    $scheme = (powercfg /getactivescheme) 2>$null
    "power.plan=$scheme"
}
"cpu.load.percent=$((Get-CimInstance Win32_Processor | Measure-Object -Property LoadPercentage -Average).Average)"
# Builds, JVMs and office applications that would disturb a measurement.
$watch = '^(java|javaw|mvn|gradle|WINWORD|soffice|msbuild|cl|devenv|idea64)(\.exe)?$'
Get-CimInstance Win32_Process | Where-Object { $_.Name -match $watch } | ForEach-Object {
    $cmd = if ($_.CommandLine) { $_.CommandLine } else { '' }
    if ($cmd.Length -gt 240) { $cmd = $cmd.Substring(0, 240) + '...' }
    "process pid=$($_.ProcessId) name=$($_.Name) cmd=$cmd"
}
# The busiest processes right now, by CPU time over one second.
$a = Get-Process | Select-Object Id, ProcessName, CPU
Start-Sleep -Seconds 1
$b = Get-Process | Select-Object Id, ProcessName, CPU
$busy = foreach ($p in $b) {
    $prev = $a | Where-Object { $_.Id -eq $p.Id } | Select-Object -First 1
    if ($prev -and $p.CPU -and $prev.CPU) {
        [pscustomobject]@{ Id = $p.Id; Name = $p.ProcessName; Sec = [math]::Round($p.CPU - $prev.CPU, 2) }
    }
}
$busy | Sort-Object Sec -Descending | Select-Object -First 8 | ForEach-Object {
    "busy pid=$($_.Id) name=$($_.Name) cpuSecondsInOneSecond=$($_.Sec)"
}
