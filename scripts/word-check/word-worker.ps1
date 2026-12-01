#Requires -PSEdition Desktop
# The part of the Word check that talks to Word. word-check.ps1 starts it on the same private
# desktop as Word; do not run it by hand. It saves its state after every step, so a timeout
# still shows which step Word stopped in.
param([Parameter(Mandatory = $true)][string]$JobFile)

$ErrorActionPreference = 'Stop'
$job = Get-Content -LiteralPath $JobFile -Raw -Encoding UTF8 | ConvertFrom-Json
. (Join-Path $PSScriptRoot 'WordCheck.Rules.ps1')
Add-Type -Path (Join-Path $PSScriptRoot 'WordCheck.Native.cs')
. (Join-Path $PSScriptRoot 'WordCheck.Model.ps1')

$missing = [Type]::Missing
$status = [ordered]@{
    stage = 'attach'; outcome = ''; message = ''; errorCode = ''; build = ''; pages = 0; blank = $null; opened = ''
    compatibilityMode = 0; updateLinksAtOpen = $null; quit = $false; notQuit = ''
}

# Replaces the status file in one step, so it is never missing or half written. Someone who reads
# it at that moment can block the step, so it is repeated.
function Save-Status {
    $temporary = "$($job.status).tmp"
    $status | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $temporary -Encoding UTF8
    for ($attempt = 1; ; $attempt++) {
        try {
            if (Test-Path -LiteralPath $job.status) {
                [IO.File]::Replace($temporary, $job.status, [NullString]::Value)
            } else {
                [IO.File]::Move($temporary, $job.status)
            }
            return
        } catch {
            if ($attempt -ge 20) { throw }
            Start-Sleep -Milliseconds 100
        }
    }
}

function Set-Stage([string]$Name) {
    $status.stage = $Name
    Save-Status
}

# Looks for the object model only in windows of the created process. A window that is not ready
# yet throws, so the search repeats until word-check.ps1 ends it at the timeout.
function Find-Word {
    while ($true) {
        foreach ($window in [WordCheckNative]::DocumentWindows($job.created.Id)) {
            try {
                $candidate = [WordCheckNative]::Read([WordCheckNative]::ObjectModelOf($window), 'Application')
                $documents = Get-WordValue $candidate 'Documents.Count'
                if ($documents -lt 1) { throw 'it has no document yet' }
                $blank = Get-DocumentState (Get-WordDocument $candidate 1)
                $active = [long](Get-WordValue $candidate 'ActiveWindow.Hwnd')
                $frame = @([WordCheckNative]::TopLevelWindows([IntPtr]::Zero, $job.created.Id, $true) |
                    Where-Object { $_.Hwnd -eq $active })[0]
                if (-not $frame -or -not $frame.Title.Contains($blank.Name)) { throw 'its window is not ready yet' }
                $instance = [pscustomobject]@{
                    App        = $candidate
                    Frame      = $frame
                    ModelPid   = [WordCheckNative]::ProcessIdOf($window)
                    ActivePid  = [WordCheckNative]::ProcessIdOf($active)
                    Documents  = $documents
                    Blank      = $blank
                }
                if (-not $instance.ModelPid -or -not $instance.ActivePid) { throw 'a window closed meanwhile' }
                return $instance
            } catch {
                $status.message = "waiting for Word: $($_.Exception.Message)"
            }
        }
        Save-Status
        if (-not (Get-ProcessIdentity $job.created.Id)) { throw 'Word exited before the check could attach' }
        Start-Sleep -Milliseconds 500
    }
}

$app = $null
$document = $null
Save-Status
try {
    $instance = Find-Word
    $refusal = Get-AttachRefusal $job.created (Get-ProcessIdentity $job.created.Id) $job.before $instance
    if ($refusal) {
        # Not proved: $app stays empty, so nothing below opens, closes or quits anything.
        $status.outcome = 'refused'
        $status.message = $refusal
    } else {
        $app = $instance.App
        $status.blank = @{ Hwnd = $instance.Frame.Hwnd; Title = $instance.Frame.Title; Name = $instance.Blank.Name }
        $status.message = ''
        Save-Status     # the cleanup needs this document to know that Word may be ended
        $status.build = Get-WordValue $app 'Build'
        $status.updateLinksAtOpen = Get-WordValue $app 'Options.UpdateLinksAtOpen'

        # These two belong to this instance; Word does not save them.
        Invoke-Word { $app.AutomationSecurity = 3 }    # macros off
        # With alerts off Word reports a damaged file as an error and can still quit normally. With
        # alerts on it waits in a dialog, and ending it there makes Word add the file to the
        # user's list of disabled items.
        Invoke-Word { $app.DisplayAlerts = 0 }

        # Before the file is opened: ending Word while a file is open adds it to the user's
        # document recovery list.
        if ($job.fault -eq 'hang') {
            Set-Stage 'fault'
            Start-Sleep -Seconds 3600
        }

        Set-Stage 'open'
        # FileName, ConfirmConversions, ReadOnly, AddToRecentFiles, document and template
        # passwords (a wrong one fails instead of asking), Revert, the two write passwords,
        # Format, Encoding, Visible (the document window stays hidden), OpenAndRepair, direction,
        # NoEncodingDialog.
        $result = Invoke-Word {
            ([WordCheckNative]::Read($app, 'Documents')).Open($job.copy, $false, $true, $false, 'none', 'none', $false, 'none', 'none',
                0, $missing, $false, $false, 0, $true)
        }
        # Only a document proved to be the copy may be closed. Until then Word may not quit.
        $status.notQuit = 'the opened document was not proved to be the copy'
        Set-Stage 'opened'
        $status.opened = Get-WordValue $result 'FullName'
        # The name is new for every run. The full name can be a web address in a synced folder.
        if ((Get-WordValue $result 'Name') -ne [IO.Path]::GetFileName($job.copy)) {
            throw "Word opened '$($status.opened)' instead of the copy"
        }
        $document = $result
        $status.notQuit = ''
        Save-Status
        $status.compatibilityMode = Get-WordValue $document 'CompatibilityMode'

        if ($job.fault -ne 'none') {
            Set-Stage 'fault'
            if ($job.fault -eq 'throw') { throw 'test fault after the file was opened' }
            while (-not (Test-Path -LiteralPath $job.release)) { Start-Sleep -Milliseconds 500 }
        }

        Set-Stage 'pages'
        [void](Invoke-Word { $document.Repaginate() })
        $status.pages = [int](Invoke-Word { $document.ComputeStatistics(2) })

        Set-Stage 'export'
        [void](Invoke-Word { $document.ExportAsFixedFormat($job.pdf, 17) })
        $status.outcome = 'ok'
    }
} catch {
    $cause = $_.Exception.GetBaseException()
    $status.message = $_.Exception.Message
    $status.errorCode = '0x{0:X8}' -f $cause.HResult
    $status.outcome = Get-FailureOutcome $status.stage $cause
}

if ($app -and -not $status.notQuit) {
    $endedIn = $status.stage
    try {
        Set-Stage 'close'
        $status.notQuit = [string](Close-Word $app $document $status.blank.Name)
        $status.quit = -not $status.notQuit
    } catch {
        $status.notQuit = "closing or quitting failed: $($_.Exception.Message)"
    }
    $status.stage = $endedIn
}
Save-Status
