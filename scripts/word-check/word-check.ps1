#Requires -Version 5.1
#Requires -PSEdition Desktop
<#
.SYNOPSIS
Opens a copy of a DOCX in a separate Microsoft Word, checks that Word accepts it without asking
to repair it, and saves the PDF and the page images Word produces. README.md describes the rules.
#>
param(
    [Parameter(Mandatory = $true)][string]$InputFile,
    [Parameter(Mandatory = $true)][string]$OutDir,
    [ValidateRange(60, 3600)][int]$TimeoutSeconds = 180,
    # Lists the AutoRecover files that may exist during this one run; see README.md.
    [string]$RecoveryManifest = '',
    # For the tests only: hang before the file is opened; or, with the file open, fail or wait
    # for a file named "release" in the output folder and then go on.
    [ValidateSet('none', 'hang', 'throw', 'hold')][string]$TestFault = 'none'
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'WordCheck.Rules.ps1')
Add-Type -Path (Join-Path $PSScriptRoot 'WordCheck.Native.cs')

$exitCodes = @{ ok = 0; error = 1; refused = 2; rejected = 3; prompt = 4; timeout = 5 }
$promptClasses = '^(#32770|NUIDialog|bosa_sdm_.*)$'
$promptSeconds = 5     # a dialog that closes sooner is a progress window
$exitSeconds = 60      # Word can need more than 5 s to exit, also after a kill

# Renders every page of the PDF with the PDF component that is part of Windows.
function Export-PageImages([string]$Pdf, [string]$Directory) {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    [void][Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
    [void][Windows.Data.Pdf.PdfDocument, Windows.Data.Pdf, ContentType = WindowsRuntime]
    [void][Windows.Data.Pdf.PdfPageRenderOptions, Windows.Data.Pdf, ContentType = WindowsRuntime]
    $asTask = [WindowsRuntimeSystemExtensions].GetMethods() |
        Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 }
    $withResult = $asTask | Where-Object { $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' }
    $withoutResult = $asTask | Where-Object { $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncAction' }
    function Wait-Result($Operation, [type]$Type) {
        $withResult.MakeGenericMethod($Type).Invoke($null, @($Operation)).GetAwaiter().GetResult()
    }

    $file = Wait-Result ([Windows.Storage.StorageFile]::GetFileFromPathAsync($Pdf)) ([Windows.Storage.StorageFile])
    $document = Wait-Result ([Windows.Data.Pdf.PdfDocument]::LoadFromFileAsync($file)) ([Windows.Data.Pdf.PdfDocument])
    for ($i = 0; $i -lt $document.PageCount; $i++) {
        $image = Join-Path $Directory ('page-{0:d3}.png' -f ($i + 1))
        $page = $document.GetPage($i)
        $stream = [IO.File]::Open($image, 'Create', 'ReadWrite')
        try {
            $options = New-Object Windows.Data.Pdf.PdfPageRenderOptions
            $options.DestinationWidth = 1240
            $target = [IO.WindowsRuntimeStreamExtensions]::AsRandomAccessStream($stream)
            $rendering = $page.RenderToStreamAsync($target, $options)
            [void]$withoutResult.Invoke($null, @($rendering)).GetAwaiter().GetResult()
        } finally {
            $stream.Dispose()
            $page.Dispose()
        }
        $image
    }
}

function Read-Status([string]$Path) {
    try { Get-Content -LiteralPath $Path -Raw -Encoding UTF8 | ConvertFrom-Json } catch { $null }
}

# Compares the recovery data with what this run accepts: nothing, or the files in the manifest.
function Get-CurrentRecoveryRefusal {
    try {
        $state = Get-RecoveryState $officeVersion @($accepted | ForEach-Object { $_.path })
        Get-RecoveryRefusal $state.Entries $state.Files $accepted
    } catch {
        "the recovery data cannot be read: $($_.Exception.Message)"
    }
}

# Ends the process that talks to Word. Returns the reason when it may still be running.
function Stop-Worker($Process) {
    try {
        if (-not $Process.HasExited) { $Process.Kill() }
    } catch {
        # It can end on its own in between. The wait below decides.
    }
    try {
        if ($Process.WaitForExit(10000)) { return '' }
    } catch {
        return "the process that talks to Word may still run: $($_.Exception.Message)"
    }
    'the process that talks to Word still runs'
}

function Get-Sha256([string]$Path) {
    (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

$source = (Resolve-Path -LiteralPath $InputFile).ProviderPath
$out = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutDir)
if ((Test-Path -LiteralPath $out) -and @(Get-ChildItem -LiteralPath $out -Force).Count) {
    "refused: the output folder is not empty: $out"
    exit $exitCodes.refused
}
[void](New-Item -ItemType Directory -Path $out -Force)

$token = 'word-check-' + [guid]::NewGuid().ToString('N')
$copy = Join-Path $out "$token.docx"
$pdf = Join-Path $out 'word.pdf'
$jobFile = Join-Path $out 'job.json'
$statusFile = Join-Path $out 'status.json'
$result = [ordered]@{
    outcome = 'error'; message = ''; stage = 'start'
    input = [IO.Path]::GetFileName($source); inputSha256 = Get-Sha256 $source; inputUnchanged = $null
    errorCode = ''; wordVersion = ''; wordBuild = ''; compatibilityMode = 0; updateLinksAtOpen = $null; prompts = @()
    pages = 0; pdf = ''; images = @()
    wordProcess = $null; cleanup = 'Word was not started'; leftRunning = $null
    recoveryChange = ''
    otherWordBefore = @(); otherWordAfter = @()
}
$desktop = [IntPtr]::Zero
$word = $null
$worker = $null
$created = $null
$before = @()
$status = $null
$accepted = @()
$recoveryAccepted = $false

try {
    if (Get-Item -LiteralPath $source -Stream Zone.Identifier -ErrorAction SilentlyContinue) {
        $result.outcome = 'refused'
        throw 'the file is marked as downloaded, and the check does not go around Protected View'
    }
    Copy-Item -LiteralPath $source -Destination $copy
    $external = @(Get-ExternalTargets $copy)
    if ($external.Count) {
        $result.outcome = 'refused'
        throw "Word would load content from outside the file: $($external -join '; ')"
    }
    $appPath = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\Winword.exe'
    $registered = Get-Item -LiteralPath $appPath -ErrorAction SilentlyContinue
    if (-not $registered) {
        $result.outcome = 'refused'
        throw 'Microsoft Word is not installed'
    }
    $executable = $registered.GetValue('').Trim('"')
    $result.wordVersion = (Get-Item -LiteralPath $executable).VersionInfo.ProductVersion

    $officeVersion = "$($result.wordVersion.Split('.')[0]).0"
    if ($RecoveryManifest) {
        try {
            $accepted = @(Read-RecoveryManifest $RecoveryManifest)
        } catch {
            $result.outcome = 'refused'
            throw "the recovery manifest cannot be used: $($_.Exception.Message)"
        }
    }

    # Windows hands a file the user opens to a Word that already runs on the same desktop, so this
    # Word gets a desktop of its own. /w starts a new instance, /a loads no add-ins or global
    # templates and locks the setting files, /q shows no splash screen.
    $desktop = [WordCheckNative]::OpenNewDesktop($token)
    $before = @(Get-WordIdentities)
    $result.otherWordBefore = $before

    # This check stays the last step before the start.
    $recoveryRefusal = Get-CurrentRecoveryRefusal
    if ($recoveryRefusal) {
        $result.outcome = 'refused'
        throw $recoveryRefusal
    }
    $recoveryAccepted = $true
    $result.cleanup = 'the start of Word failed'
    $word = [WordCheckNative]::StartOnDesktop($executable, '/w /a /q', $token)
    $result.cleanup = 'pending'
    $created = New-ProcessIdentity $word.Process.Id ([string]$word.Process.StartTime.ToUniversalTime().Ticks)
    $result.wordProcess = $created

    [ordered]@{
        created = $created; before = $before; copy = $copy; pdf = $pdf; status = $statusFile
        fault = $TestFault; release = (Join-Path $out 'release')
    } | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $jobFile -Encoding UTF8
    $workerScript = Join-Path $PSScriptRoot 'word-worker.ps1'
    $worker = [WordCheckNative]::StartOnDesktop((Join-Path $PSHOME 'powershell.exe'),
        "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File `"$workerScript`" -JobFile `"$jobFile`"", $token)

    $clock = [Diagnostics.Stopwatch]::StartNew()
    $shownSince = @{}
    while (-not $worker.Process.WaitForExit(500)) {
        $now = $clock.Elapsed.TotalSeconds
        $dialogs = @([WordCheckNative]::TopLevelWindows($desktop, $created.Id, $false) |
            Where-Object { $_.Visible -and $_.ClassName -match $promptClasses })
        foreach ($key in @($shownSince.Keys)) {
            if (@($dialogs | Where-Object { $_.Hwnd -eq $key }).Count -eq 0) { $shownSince.Remove($key) }
        }
        foreach ($dialog in $dialogs) {
            if (-not $shownSince.ContainsKey($dialog.Hwnd)) { $shownSince[$dialog.Hwnd] = $now }
        }
        $prompts = @($dialogs | Where-Object { $now - $shownSince[$_.Hwnd] -ge $promptSeconds })
        if ($prompts.Count) {
            $result.prompts = @($prompts | ForEach-Object { "$($_.ClassName): $($_.Title)" })
            $result.outcome = 'prompt'
            throw "Word shows a dialog and waits for an answer: $($result.prompts -join '; ')"
        }
        if ($now -ge $TimeoutSeconds) {
            $result.outcome = 'timeout'
            throw "Word did not finish within $TimeoutSeconds s"
        }
    }
    $status = Read-Status $statusFile
    if (-not $status -or -not $status.outcome) { throw 'the process that talks to Word ended without a result' }
    $result.outcome = $status.outcome
    $result.message = $status.message
} catch {
    $result.message = $_.Exception.Message
} finally {
    # Stop the worker first, so nothing else talks to Word while the cleanup decides.
    $workerProblem = ''
    if ($worker) {
        $workerProblem = Stop-Worker $worker.Process
        if (-not $status) { $status = Read-Status $statusFile }
        if (-not $workerProblem -and -not $status) { $workerProblem = 'the state of the process that talks to Word cannot be read' }
    }
    if ($word) {
        try {
            # Word may still be exiting, also when quitting reported an error.
            if ($status -and ($status.quit -or $status.notQuit)) { [void]$word.Process.WaitForExit($exitSeconds * 1000) }
            if ($word.Process.HasExited) {
                $result.cleanup = if ($status -and $status.quit) { 'Word quit' } else { 'Word had already exited' }
            } else {
                $blank = if ($status) { $status.blank } else { $null }
                $killRefusal = Get-KillRefusal $created (Get-ProcessIdentity $word.Process.Id) $before `
                    ([WordCheckNative]::TopLevelWindows($desktop, $word.Process.Id, $true)) $token $blank
                $refusal = Get-CleanupRefusal $workerProblem $status.outcome $status.message $status.notQuit $killRefusal
                if ($refusal) {
                    $result.cleanup = "Word was left running: $refusal"
                } else {
                    $word.Process.Kill()
                    $result.cleanup = if ($word.Process.WaitForExit($exitSeconds * 1000)) { 'own Word process ended by force' }
                        else { "own Word process did not end within $exitSeconds s" }
                }
            }
        } catch {
            $result.cleanup = "cleanup failed: $($_.Exception.Message)"
        }
        try {
            if (-not $word.Process.HasExited) { $result.leftRunning = $word.Process.Id }
        } catch {
            $result.leftRunning = $word.Process.Id
        }
    }
    if ($recoveryAccepted) {
        $result.recoveryChange = [string](Get-CurrentRecoveryRefusal)
        if (-not $result.recoveryChange -and $result.leftRunning) {
            $result.recoveryChange = 'not known while Word is still running'
        }
    }
    foreach ($process in @($worker, $word | Where-Object { $_ })) { $process.Dispose() }
    [WordCheckNative]::CloseOwnDesktop($desktop)
}

if ($status) {
    $result.stage = $status.stage
    $result.errorCode = $status.errorCode
    $result.wordBuild = $status.build
    $result.compatibilityMode = $status.compatibilityMode
    $result.updateLinksAtOpen = $status.updateLinksAtOpen
    $result.pages = $status.pages
}
try {
    if ($result.outcome -eq 'ok') {
        $result.pdf = [IO.Path]::GetFileName($pdf)
        $result.images = @(Export-PageImages $pdf $out | ForEach-Object { [IO.Path]::GetFileName($_) })
        if ($result.pages -lt 1 -or $result.images.Count -ne $result.pages) {
            throw "Word counts $($result.pages) page(s), but there are $($result.images.Count) page image(s)"
        }
        if ($result.leftRunning) { throw $result.cleanup }
        if ($result.recoveryChange) { throw "recovery data after the check: $($result.recoveryChange)" }
    }
    $result.inputUnchanged = (Get-Sha256 $source) -eq $result.inputSha256
    if (-not $result.inputUnchanged) { throw 'the input file changed during the check' }
} catch {
    $result.outcome = 'error'
    $result.message = $_.Exception.Message
}
$result.otherWordAfter = @(Get-WordIdentities | Where-Object { -not $created -or $_.Id -ne $created.Id })
$result | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $out 'result.json') -Encoding UTF8

"$($result.outcome): $($result.pages) page(s), Word $($result.wordVersion), $($result.cleanup)"
if ($result.message) { $result.message }
if ($result.recoveryChange) {
    "Recovery data after the check: $($result.recoveryChange)."
    'Do not run the check again before you have looked at it.'
}
if ($result.leftRunning) {
    "WINWORD.EXE process $($result.leftRunning) is still running on a hidden desktop. Check it before you end it."
}
exit $exitCodes[$result.outcome]
