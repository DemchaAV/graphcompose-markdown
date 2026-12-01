#Requires -Version 5.1
#Requires -PSEdition Desktop
<#
.SYNOPSIS
Tests of the Word check. Without -Word they never start Word. With -Word they also run the real
check, always on private desktops and only on files they create. -Name runs only the tests whose
name matches a wildcard. -RecoveryManifest is passed on to every real check.
#>
param([switch]$Word, [string]$Name = '*', [string]$RecoveryManifest = '')

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'WordCheck.Rules.ps1')
. (Join-Path $PSScriptRoot 'TestDocx.ps1')
Add-Type -Path (Join-Path $PSScriptRoot 'WordCheck.Native.cs')
. (Join-Path $PSScriptRoot 'WordCheck.Model.ps1')

$work = Join-Path ([IO.Path]::GetTempPath()) ('word-check-tests-' + [guid]::NewGuid().ToString('N'))
[void](New-Item -ItemType Directory -Path $work)
$script:run = 0
$script:failed = 0
$script:nameFilter = $Name
$script:stopped = ''     # why no further Word may start
$powershell = Join-Path $PSHOME 'powershell.exe'
$check = Join-Path $PSScriptRoot 'word-check.ps1'

function Test([string]$Name, [scriptblock]$Body) {
    if ($Name -notlike $script:nameFilter) { return }
    $script:run++
    try {
        & $Body
        "  ok    $Name"
    } catch {
        $script:failed++
        "  FAIL  $Name"
        "        $($_.Exception.Message)"
        if ($script:realWord) { $script:stopped = "the test '$Name' failed" }
    }
}

function Assert-Equal($Expected, $Actual, [string]$What) {
    if ($Expected -ne $Actual) { throw "${What}: expected '$Expected', got '$Actual'" }
}

function Assert-Allowed($Refusal) {
    if ($Refusal) { throw "expected no refusal, got '$Refusal'" }
}

function Assert-Refused($Refusal, [string]$Pattern) {
    if (-not $Refusal) { throw "expected a refusal matching '$Pattern', got none" }
    if ($Refusal -notmatch $Pattern) { throw "expected a refusal matching '$Pattern', got '$Refusal'" }
}

function Read-Result([string]$Out) {
    $file = Join-Path $Out 'result.json'
    if (-not (Test-Path -LiteralPath $file)) { throw "no result.json in $Out" }
    Get-Content -LiteralPath $file -Raw -Encoding UTF8 | ConvertFrom-Json
}

# The safety results of a real check. They are tested before anything else about it.
function Assert-Safe($Result) {
    if ($Result.recoveryChange) { throw "recovery data: $($Result.recoveryChange)" }
    if ($Result.leftRunning) { throw "Word process $($Result.leftRunning) was left running: $($Result.cleanup)" }
    $still = if ($Result.wordProcess) { Get-ProcessIdentity $Result.wordProcess.Id }
    if ($still -and $still.StartTicks -eq $Result.wordProcess.StartTicks) { throw "Word process $($still.Id) still runs" }
    foreach ($other in @($Result.otherWordBefore)) {
        $now = Get-ProcessIdentity $other.Id
        if (-not $now -or $now.StartTicks -ne $other.StartTicks) { throw "another Word, process $($other.Id), is no longer running" }
    }
}

# Runs the real script in its own process, as a user would. Only the tests with real Word may use
# it, and not after one of them failed.
function Invoke-Check([string]$InputFile, [string[]]$Options = @()) {
    if (-not $script:realWord) { throw 'the real script runs only in the tests with real Word' }
    if ($script:stopped) { throw "not started, because $script:stopped" }
    $out = Join-Path $work ([guid]::NewGuid().ToString('N'))
    if ($RecoveryManifest) { $Options += '-RecoveryManifest', $RecoveryManifest }
    $null = & $powershell -NoProfile -ExecutionPolicy Bypass -File $check -InputFile $InputFile -OutDir $out @Options
    $exitCode = $LASTEXITCODE
    $result = Read-Result $out
    Assert-Safe $result
    [pscustomobject]@{ ExitCode = $exitCode; Out = $out; Result = $result }
}

$created = New-ProcessIdentity 4000 '100'
$same = New-ProcessIdentity 4000 '100'
$usersWord = New-ProcessIdentity 1234 '50'

'Ownership rules'
Test 'the created process is owned' { Assert-Allowed (Get-OwnershipRefusal $created $same @($usersWord)) }
Test 'a process that ran before the start is never owned' {
    Assert-Refused (Get-OwnershipRefusal $created $same @($usersWord, $same)) 'already running'
}
Test 'a new Word process the script did not create is not owned' {
    Assert-Refused (Get-OwnershipRefusal $created (New-ProcessIdentity 5000 '101') @()) 'is not the created process'
}
Test 'a reused process id is not owned' {
    Assert-Refused (Get-OwnershipRefusal $created (New-ProcessIdentity 4000 '999') @()) 'reused'
}
Test 'a process that has exited is not owned' { Assert-Refused (Get-OwnershipRefusal $created $null @()) 'no longer running' }
Test 'a process without a known start time is not owned' {
    Assert-Refused (Get-OwnershipRefusal (New-ProcessIdentity 4000 '') (New-ProcessIdentity 4000 '') @()) 'no known start time'
}
Test 'process identity is stable and empty for an unknown id' {
    $me = Get-ProcessIdentity $PID
    Assert-Equal $me.StartTicks (Get-ProcessIdentity $PID).StartTicks 'start ticks'
    if (Get-ProcessIdentity 0x7FFFFFF0) { throw 'an unknown id has an identity' }
}

'Attach rules'
function New-Instance($ModelPid = 4000, $ActivePid = 4000, $Documents = 1, $BlankPath = '', $BlankSaved = $true,
        $Characters = 1, $Shapes = 0) {
    $blankState = [pscustomobject]@{ Path = $BlankPath; Saved = $BlankSaved; Characters = $Characters; Shapes = $Shapes }
    [pscustomobject]@{ ModelPid = $ModelPid; ActivePid = $ActivePid; Documents = $Documents; Blank = $blankState }
}
Test 'a new Word with one blank document may be used' {
    Assert-Allowed (Get-AttachRefusal $created $same @() (New-Instance))
}
Test 'an object model from another process is refused' {
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -ModelPid 1234)) 'belongs to process 1234'
}
Test 'an active window of another process is refused' {
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -ActivePid 1234)) 'active Word window'
}
Test 'a Word with a second document is refused' {
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -Documents 2)) 'this one has 2'
}
Test 'a Word with a saved file open is refused' {
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -BlankPath 'C:\Users\me')) 'saved file'
}
Test 'a Word with an edited document is refused' {
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -BlankSaved $false)) 'edited'
}
Test 'a Word with an unsaved document that has content is refused' {
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -Characters 2)) 'not empty'
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -Shapes 1)) 'not empty'
}
Test 'a Word whose document path is unknown is refused' {
    Assert-Refused (Get-AttachRefusal $created $same @() (New-Instance -BlankPath $null)) 'saved file'
}
Test 'attaching also requires ownership' {
    Assert-Refused (Get-AttachRefusal $created (New-ProcessIdentity 4000 '999') @() (New-Instance)) 'reused'
}

'Cleanup rules'
$token = 'word-check-0123456789abcdef'
$blank = [pscustomobject]@{ Hwnd = 77; Title = 'Document1 - Word' }
function New-Window([long]$Hwnd, [string]$Title, [string]$ClassName = 'OpusApp') {
    [pscustomobject]@{ Hwnd = $Hwnd; ClassName = $ClassName; Title = $Title; Visible = $true }
}
$known = @(
    (New-Window 1 ''), (New-Window 2 'Word'), (New-Window 77 'Document1 - Word'),
    (New-Window 3 "$token.docx  -  Read-Only - Word"), (New-Window 4 'Microsoft Word' 'NUIDialog')
)
Test 'Word may quit when no document is open' { Assert-Allowed (Get-QuitRefusal 0) }
Test 'Word may not quit while a document is open' { Assert-Refused (Get-QuitRefusal 1) '1 document' }
Test 'Word may not quit when the number of documents is unknown' { Assert-Refused (Get-QuitRefusal $null) 'unknown' }
Test 'a kill is allowed when every window is known' {
    Assert-Allowed (Get-KillRefusal $created $same @($usersWord) $known $token $blank)
}
Test 'a kill is refused while another document is open' {
    Assert-Refused (Get-KillRefusal $created $same @() ($known + (New-Window 9 'letter.docx - Word')) $token $blank) 'letter'
}
Test 'a kill is refused when the start-up window shows another document' {
    Assert-Refused (Get-KillRefusal $created $same @() @(New-Window 77 'letter.docx - Word') $token $blank) 'letter'
}
Test 'a kill is refused when another window looks like the start-up one' {
    Assert-Refused (Get-KillRefusal $created $same @() @(New-Window 78 'Document1 - Word') $token $blank) 'Document1'
}
Test 'a kill is refused before the start-up document is recorded' {
    Assert-Refused (Get-KillRefusal $created $same @() @(New-Window 77 'Document1 - Word') $token $null) 'Document1'
}
Test 'a kill is refused when the copy name is unknown' {
    Assert-Refused (Get-KillRefusal $created $same @() $known '' $blank) 'name of the checked copy'
}
Test 'a kill of a reused process id is refused' {
    Assert-Refused (Get-KillRefusal $created (New-ProcessIdentity 4000 '999') @() $known $token $blank) 'reused'
}
Test 'a kill of a process that ran before the start is refused' {
    Assert-Refused (Get-KillRefusal $created $same @($same) $known $token $blank) 'already running'
}
Test 'a Word whose ownership was not proved is left running' {
    Assert-Refused (Get-CleanupRefusal '' 'refused' 'reason' '' '') 'not proved: reason'
}
Test 'a Word that may not quit is left running' {
    Assert-Refused (Get-CleanupRefusal '' 'ok' '' 'Word still has 1 document(s) open' '') 'still has 1'
}
Test 'a Word that may not be killed is left running' {
    Assert-Refused (Get-CleanupRefusal '' 'timeout' '' '' 'another document is open') 'another document'
}
Test 'a hung Word without objections may be ended' { Assert-Allowed (Get-CleanupRefusal '' '' '' '' '') }
Test 'Word is left running when the state of the process that talks to it is unknown' {
    Assert-Refused (Get-CleanupRefusal 'it still runs' '' '' '' '') 'still runs'
}
# The timeout with a file open is tested only here: ending a real Word that way leaves recovery data.
function Get-TimeoutRefusal($Windows) {
    Get-CleanupRefusal '' '' '' '' (Get-KillRefusal $created $same @($usersWord) $Windows $token $blank)
}
Test 'at a timeout, Word may be ended when only the copy is open' {
    Assert-Allowed (Get-TimeoutRefusal @(New-Window 3 "$token.docx  -  Read-Only - Word"))
}
Test 'at a timeout, Word may be ended when the window of the copy is hidden' {
    $untitled = [pscustomobject]@{ Hwnd = 3; ClassName = 'OpusApp'; Title = ''; Visible = $false }
    Assert-Allowed (Get-TimeoutRefusal @((New-Window 77 'Document1 - Word'), $untitled))
    Assert-Allowed (Get-TimeoutRefusal @())
}
Test 'a window listing that failed is an error' {
    $none = [IntPtr](-2)     # not a desktop
    Assert-Equal 0 ([WordCheckNative]::TopLevelWindows($none, 4000, $false)).Count 'windows'
    $message = try { [void][WordCheckNative]::TopLevelWindows($none, 4000, $true); '' } catch { $_.Exception.Message }
    Assert-Refused $message 'could not be listed'
}
Test 'a complete window listing is accepted' {
    [void][WordCheckNative]::TopLevelWindows([IntPtr]::Zero, (Get-Process -Name explorer)[0].Id, $true)
}
Test 'at a timeout, Word is left running when the copy and another document are open' {
    Assert-Refused (Get-TimeoutRefusal @((New-Window 3 "$token.docx - Word"), (New-Window 9 'letter.docx - Word'))) 'letter'
}

'Prompt rules'
# Made-up dialog windows and status files. Times are seconds since Word started.
function Write-Stage([string]$Stage, [string]$Path = (Join-Path $work ('status-' + [guid]::NewGuid().ToString('N') + '.json'))) {
    @{ stage = $Stage } | ConvertTo-Json | Set-Content -LiteralPath $Path -Encoding UTF8
    $Path
}
# How many dialogs count as prompts at each time, when $Windows are shown from the first time on.
function Get-PromptCounts($Windows, [string]$StatusFile, [double[]]$Times) {
    $shownSince = @{}
    foreach ($time in $Times) { @(Get-PromptWindows $Windows $shownSince $time $StatusFile).Count }
}
$dialog = New-Window 50 'Microsoft Word' 'NUIDialog'
Test 'a dialog shown for 5 s is a prompt in every step but page counting and export' {
    foreach ($stage in 'attach', 'open', 'opened', 'fault', 'close') {
        Assert-Equal '0,0,1' ((Get-PromptCounts @($dialog) (Write-Stage $stage) 10, 14.9, 15) -join ',') "prompts in '$stage'"
    }
}
Test 'every kind of Word dialog window counts' {
    foreach ($class in '#32770', 'NUIDialog', 'bosa_sdm_msword') {
        Assert-Equal '0,1' ((Get-PromptCounts @(New-Window 51 'Microsoft Word' $class) (Write-Stage 'open') 0, 5) -join ',') $class
    }
}
Test 'a hidden dialog and a document window are no prompts' {
    $hidden = [pscustomobject]@{ Hwnd = 52; ClassName = 'NUIDialog'; Title = 'Microsoft Word'; Visible = $false }
    Assert-Equal '0,0' ((Get-PromptCounts @($hidden, (New-Window 3 "$token.docx - Word")) (Write-Stage 'open') 0, 600) -join ',') 'prompts'
}
Test 'while Word counts the pages or exports the PDF, no dialog is a prompt' {
    foreach ($stage in 'pages', 'export') {
        Assert-Equal '0,0,0' ((Get-PromptCounts @($dialog) (Write-Stage $stage) 0, 5, 600) -join ',') "prompts in '$stage'"
    }
}
Test 'a dialog still shown after the export counts 5 s after the step ended' {
    # The dialog appears before the pages are counted, so it also shows that the time it was seen
    # then is not kept through the export.
    $statusFile = Write-Stage 'opened'
    $shownSince = @{}
    Assert-Equal 0 @(Get-PromptWindows @($dialog) $shownSince 0 $statusFile).Count 'prompts at 0 s'
    [void](Write-Stage 'export' $statusFile)
    foreach ($time in 1, 50, 100) { Assert-Equal 0 @(Get-PromptWindows @($dialog) $shownSince $time $statusFile).Count "prompts at $time s" }
    [void](Write-Stage 'close' $statusFile)
    Assert-Equal 0 @(Get-PromptWindows @($dialog) $shownSince 101 $statusFile).Count 'prompts at 101 s'
    Assert-Equal 0 @(Get-PromptWindows @($dialog) $shownSince 105.9 $statusFile).Count 'prompts at 105.9 s'
    Assert-Equal 1 @(Get-PromptWindows @($dialog) $shownSince 106 $statusFile).Count 'prompts at 106 s'
}
Test 'a step that cannot be read counts as any other step' {
    $broken = Join-Path $work 'broken-status.json'
    Set-Content -LiteralPath $broken -Value '{ "stage": "exp'
    foreach ($statusFile in (Join-Path $work 'no-such-status.json'), $broken) {
        Assert-Equal '0,1' ((Get-PromptCounts @($dialog) $statusFile 0, 5) -join ',') "prompts with $statusFile"
    }
}
Test 'the steps without prompts are the ones the process that talks to Word saves' {
    $worker = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'word-worker.ps1'))
    foreach ($stage in 'pages', 'export') {
        if ($worker -notmatch "Set-Stage '$stage'") { throw "word-worker.ps1 has no step '$stage'" }
    }
}
Test 'a dialog that closes and opens again is timed anew' {
    $statusFile = Write-Stage 'open'
    $shownSince = @{}
    Assert-Equal 0 @(Get-PromptWindows @($dialog) $shownSince 0 $statusFile).Count 'prompts at 0 s'
    Assert-Equal 0 @(Get-PromptWindows @() $shownSince 3 $statusFile).Count 'prompts at 3 s'
    Assert-Equal 0 @(Get-PromptWindows @($dialog) $shownSince 4 $statusFile).Count 'prompts at 4 s'
    Assert-Equal 0 @(Get-PromptWindows @($dialog) $shownSince 8.9 $statusFile).Count 'prompts at 8.9 s'
    Assert-Equal 1 @(Get-PromptWindows @($dialog) $shownSince 9 $statusFile).Count 'prompts at 9 s'
}

function New-RecoveryFile($Path = 'C:\r\one.asd', $Size = 10, $Time = '2026-01-02T03:04:05.0000006Z', $Sha256 = ('a' * 64)) {
    [pscustomobject]@{ path = $Path; size = $Size; lastWriteTimeUtc = $Time; sha256 = $Sha256 }
}
$one = New-RecoveryFile
$two = New-RecoveryFile -Path 'C:\r\two.asd' -Sha256 ('b' * 64)

'Object model'
# Made-up objects that fail like Word does. Failures is how often Documents fails before it works.
Add-Type -TypeDefinition @'
using System.Collections.Generic;
using System.Runtime.InteropServices;
public class FakeCount { public int Value; public int Count { get { return Value; } } }
public class FakeDocument {
    public FakeDocuments Owner; public string Title = "Document1"; public string Folder = ""; public bool IsSaved = true;
    public FakeCount Text = new FakeCount { Value = 1 }, Drawings = new FakeCount();
    public string Name { get { return Title; } }
    public string Path { get { if (Folder == "failed") throw new COMException("failed", -1); return Folder; } }
    public bool Saved { get { return IsSaved; } }
    public FakeCount Characters { get { return Text; } }
    public FakeCount Shapes { get { return Drawings; } }
    public int Failures, Error = unchecked((int)0x80010001);
    public void Close(int save) {
        if (Failures-- > 0) throw new COMException("failed", Error);
        Owner.Open.Remove(this);
    }
}
public class FakeDocuments {
    public List<FakeDocument> Open = new List<FakeDocument>();
    public int Count { get { return Open.Count; } }
    public FakeDocument Item(int index) { return Open[index - 1]; }
    public FakeDocument Add() { var added = new FakeDocument { Owner = this }; Open.Add(added); return added; }
}
public class FakeWord {
    public FakeDocuments All = new FakeDocuments(); public int Failures, Reads, Error = unchecked((int)0x80010001);
    public bool HasQuit;
    public object Empty { get { return null; } }
    public FakeDocuments Documents {
        get { Reads++; if (Failures-- > 0) throw new COMException("failed", Error); return All; }
    }
    public int QuitFailures;
    public void Quit(int save) {
        if (QuitFailures-- > 0) throw new COMException("failed", Error);
        HasQuit = true;
    }
}
'@
$disconnected = -2147417848   # RPC_E_DISCONNECTED
Test 'a property read is repeated while Word is busy' {
    foreach ($busy in -2147418111, -2147417846) {
        $fake = New-Object FakeWord -Property @{ Failures = 2; Error = $busy }
        Assert-Equal 0 (Get-WordValue $fake 'Documents.Count') 'documents'
        Assert-Equal 3 $fake.Reads 'reads'
    }
}
Test 'closing and quitting are repeated while Word is busy' {
    foreach ($busy in -2147418111, -2147417846) {
        $fake = New-Object FakeWord -Property @{ QuitFailures = 1; Error = $busy }
        $copy = $fake.All.Add()
        $copy.Failures = 1
        $copy.Error = $busy
        Assert-Equal '' (Close-Word $fake $copy 'Document1') 'refusal'
        Assert-Equal $true $fake.HasQuit 'quit'
    }
}
Test 'no path value means an unsaved document, but a path that cannot be read is an error' {
    $fake = (New-Object FakeWord).All.Add()
    $fake.Folder = [NullString]::Value
    if ($null -ne $fake.Path) { throw 'the made-up document has a path' }
    Assert-Allowed (Get-BlankRefusal (Get-DocumentState $fake))
    $fake.Folder = 'failed'
    $caught = try { [void](Get-DocumentState $fake); '' } catch { 'error' }
    Assert-Equal 'error' $caught 'a path that cannot be read'
}
Test 'a property read that fails is an error, never an empty value' {
    $fake = New-Object FakeWord -Property @{ Failures = 1; Error = $disconnected }
    $caught = try { [void](Get-WordValue $fake 'Documents.Count'); '' } catch { $_.Exception.GetBaseException().HResult }
    Assert-Equal $disconnected $caught 'error'
    $caught = try { [void](Get-WordValue $fake 'Empty'); '' } catch { $_.Exception.Message }
    Assert-Refused $caught 'no value for Empty'
}
Test 'Word quits after its copy and its empty start-up document are closed' {
    $fake = New-Object FakeWord
    [void]$fake.All.Add()
    $copy = $fake.All.Add()
    Assert-Equal '' (Close-Word $fake $copy 'Document1') 'refusal'
    Assert-Equal $true $fake.HasQuit 'quit'
}
Test 'a document that only looks like the start-up document stays open, and Word does not quit' {
    foreach ($change in @{ Title = 'Document2' }, @{ Folder = 'C:\x' }, @{ IsSaved = $false },
            @{ Text = (New-Object FakeCount -Property @{ Value = 9 }) }, @{ Drawings = (New-Object FakeCount -Property @{ Value = 1 }) }) {
        $fake = New-Object FakeWord
        $other = $fake.All.Add()
        foreach ($key in $change.Keys) { $other.$key = $change[$key] }
        Assert-Refused (Close-Word $fake $null 'Document1') '1 document'
        Assert-Equal 1 $fake.All.Count "open documents with another $($change.Keys)"
        Assert-Equal $false $fake.HasQuit "quit with another $($change.Keys)"
    }
}
Test 'nothing is closed or quit when Word cannot say what is open' {
    $fake = New-Object FakeWord -Property @{ Failures = 1; Error = $disconnected }
    [void]$fake.All.Add()
    $caught = try { Close-Word $fake $null 'Document1' } catch { 'error' }
    Assert-Equal 'error' $caught 'result'
    Assert-Equal 1 $fake.All.Count 'open documents'
    Assert-Equal $false $fake.HasQuit 'quit'
}
Test 'only an error from Word while it opens the file means rejected' {
    function New-ComError([int]$Code) { New-Object Runtime.InteropServices.COMException('x', $Code) }
    $fromWord = New-ComError (-2146822496)     # 0x800A16A0: the file appears to be corrupted
    Assert-Equal 'rejected' (Get-FailureOutcome 'open' $fromWord) 'an error from Word'
    Assert-Equal 'error' (Get-FailureOutcome 'opened' $fromWord) 'an error after the file was opened'
    Assert-Equal 'error' (Get-FailureOutcome 'open' (New-ComError $disconnected)) 'a lost connection'
    Assert-Equal 'error' (Get-FailureOutcome 'open' (New-ComError (-2147023170))) 'a failed remote call'
    Assert-Equal 'error' (Get-FailureOutcome 'open' (New-Object Exception 'x')) 'an error in the script'
}

'Recovery rules'
Test 'Word may start when there is no recovery data' { Assert-Allowed (Get-RecoveryRefusal 0 @() @()) }
Test 'Word may not start while there is a recovery entry' {
    Assert-Refused (Get-RecoveryRefusal 1 @() @()) '1 document recovery entries'
}
Test 'Word may not start while there is an AutoRecover file' {
    Assert-Refused (Get-RecoveryRefusal 0 @($one) @()) '1 AutoRecover file'
}
Test 'Word may start when the files are exactly those in the manifest' {
    Assert-Allowed (Get-RecoveryRefusal 0 @($one, $two) @($two, $one))
}
Test 'a manifest never accepts a recovery entry' {
    Assert-Refused (Get-RecoveryRefusal 1 @($one, $two) @($one, $two)) '1 document recovery entries'
}
Test 'a listed file with another size is refused' {
    Assert-Refused (Get-RecoveryRefusal 0 @($one, (New-RecoveryFile $two.path 11 -Sha256 $two.sha256)) @($one, $two)) 'another size'
}
Test 'a listed file with another time is refused' {
    $changed = New-RecoveryFile $two.path -Time '2026-01-02T03:04:05.0000007Z' -Sha256 $two.sha256
    Assert-Refused (Get-RecoveryRefusal 0 @($one, $changed) @($one, $two)) 'another time'
}
Test 'a listed file with another hash is refused' {
    Assert-Refused (Get-RecoveryRefusal 0 @($one, (New-RecoveryFile $two.path)) @($one, $two)) 'another SHA-256'
}
Test 'a listed file that is missing is refused' {
    Assert-Refused (Get-RecoveryRefusal 0 @($one) @($one, $two)) 'is missing'
    Assert-Refused (Get-RecoveryRefusal 0 @() @($one)) 'is missing'
}
Test 'an extra file is refused' { Assert-Refused (Get-RecoveryRefusal 0 @($one, $two) @($one)) 'not listed exactly once' }
Test 'the same file at another path is refused' {
    Assert-Refused (Get-RecoveryRefusal 0 @(New-RecoveryFile 'C:\r\moved.asd') @($one)) 'not listed exactly once'
}
Test 'a file listed twice is refused' {
    Assert-Refused (Get-RecoveryRefusal 0 @($one) @($one, $one)) 'not listed exactly once'
}

function Write-Manifest($Files) {
    $path = Join-Path $work ('manifest-' + [guid]::NewGuid().ToString('N') + '.json')
    @{ files = @($Files) } | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath $path -Encoding UTF8
    $path
}
Test 'a manifest keeps every value' {
    Assert-Allowed (Get-RecoveryRefusal 0 @($one, $two) @(Read-RecoveryManifest (Write-Manifest @($one, $two))))
}
Test 'a manifest with a missing value is an error' {
    foreach ($bad in (New-RecoveryFile -Path ''), (New-RecoveryFile -Size ''), (New-RecoveryFile -Time '2026-01-02'),
            (New-RecoveryFile -Sha256 'aaaa')) {
        $path = Write-Manifest @($one, $bad)
        $message = try { [void](Read-RecoveryManifest $path); '' } catch { $_.Exception.Message }
        Assert-Refused $message 'every file needs'
    }
}

# Tests of the whole script run it from a copy that cannot start any process and reads no real
# recovery data. Its launcher changes the file in WORD_CHECK_TEST_CHANGE, if any, and then always
# fails. Its profile folders and recovery entries come from variables. They need an installed Word.
$safe = Join-Path $work 'safe'
[void](New-Item -ItemType Directory -Path $safe)
Copy-Item -Path (Join-Path $PSScriptRoot '*') -Destination $safe
$native = [IO.File]::ReadAllText((Join-Path $safe 'WordCheck.Native.cs'))
$launcher = [regex]'public static OwnedProcess StartOnDesktop\([^)]*\)\s*\{'
if ($launcher.Matches($native).Count -ne 1) { throw 'the launcher was not found' }
[IO.File]::WriteAllText((Join-Path $safe 'WordCheck.Native.cs'), $launcher.Replace($native, '$0
        string change = Environment.GetEnvironmentVariable("WORD_CHECK_TEST_CHANGE");
        if (!string.IsNullOrEmpty(change)) System.IO.File.AppendAllText(change, "x");
        if (executable != null) throw new Exception("the test launcher was reached");'))
$overrides = '
function Get-ProfileFolders { "$env:WORD_CHECK_TEST_PROFILE\roaming"; "$env:WORD_CHECK_TEST_PROFILE\local" }
function Get-CustomRecoveryFolders { $env:WORD_CHECK_TEST_CUSTOM }
function Get-RegistryItemCount { [int]$env:WORD_CHECK_TEST_ENTRIES }
'
[IO.File]::AppendAllText((Join-Path $safe 'WordCheck.Rules.ps1'), $overrides)
# Only the copy sees made-up Word processes: one with the id in WORD_CHECK_TEST_OTHER, if set.
[IO.File]::AppendAllText((Join-Path $safe 'WordCheck.Rules.ps1'), '
function Get-WordIdentities { if ($env:WORD_CHECK_TEST_OTHER) { New-ProcessIdentity ([int]$env:WORD_CHECK_TEST_OTHER) ''77'' } }
')
$good = Join-Path $work 'good.docx'
New-TestDocx $good

function Invoke-SafeCheck([string]$InputFile = $good, [string]$Manifest = '', [string]$Change = '', [int]$Entries = 0,
        [string]$Out = (Join-Path $work ([guid]::NewGuid().ToString('N')))) {
    $options = if ($Manifest) { '-RecoveryManifest', $Manifest } else { @() }
    $env:WORD_CHECK_TEST_CHANGE = $Change
    $env:WORD_CHECK_TEST_ENTRIES = "$Entries"
    $null = & $powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $safe 'word-check.ps1') `
        -InputFile $InputFile -OutDir $Out @options
    $exitCode = $LASTEXITCODE
    $result = if (Test-Path -LiteralPath (Join-Path $Out 'result.json')) { Read-Result $Out }
    [pscustomobject]@{ ExitCode = $exitCode; Result = $result }
}

function Assert-NotStarted($Run, [string]$Pattern) {
    Assert-Equal 2 $Run.ExitCode 'exit code'
    Assert-Equal 'refused' $Run.Result.outcome 'outcome'
    Assert-Refused $Run.Result.message $Pattern
    Assert-Equal 'Word was not started' $Run.Result.cleanup 'cleanup'
}

# Makes a profile with two made-up AutoRecover files and returns their paths. The functions of
# this test read it too.
function New-TestProfile {
    $env:WORD_CHECK_TEST_PROFILE = Join-Path $work ([guid]::NewGuid().ToString('N'))
    $env:WORD_CHECK_TEST_CUSTOM = ''
    foreach ($name in 'roaming\Microsoft\Word\report123\report.asd', 'local\Microsoft\Office\UnsavedFiles\notes.asd') {
        $path = Join-Path $env:WORD_CHECK_TEST_PROFILE $name
        [void](New-Item -ItemType Directory -Path (Split-Path $path) -Force)
        Set-Content -LiteralPath $path -Value 'x'
        $path
    }
}
Test 'the profile folders come from Windows, not from variables' {
    $saved = $env:APPDATA, $env:LOCALAPPDATA
    try {
        $env:APPDATA = $env:LOCALAPPDATA = 'C:\elsewhere'
        Assert-Equal "$([Environment]::GetFolderPath('ApplicationData'))|$([Environment]::GetFolderPath('LocalApplicationData'))" `
            (@(Get-ProfileFolders) -join '|') 'folders'
    } finally {
        $env:APPDATA, $env:LOCALAPPDATA = $saved
    }
}
Test 'registry items are counted as keys and values' {
    Assert-Equal 0 (Get-RegistryItemCount 'Software\No such key') 'a missing key'
    if (-not (Get-RegistryItemCount 'Software')) { throw 'subkeys are not counted' }
    if (-not (Get-RegistryItemCount 'Environment')) { throw 'values are not counted' }
}
# From here on, this test script reads the made-up profile too.
. ([scriptblock]::Create($overrides))
Test 'AutoRecover files are found with their size, time and hash' {
    $paths = New-TestProfile
    $files = @((Get-RecoveryState '0.0' @($paths[0])).Files | Sort-Object { $_.path -ne $paths[0] })
    Assert-Equal ($paths -join '|') ($files.path -join '|') 'paths'
    $item = Get-Item -LiteralPath $paths[0]
    Assert-Equal $item.Length $files[0].size 'size'
    Assert-Equal $item.LastWriteTimeUtc.ToString('o') $files[0].lastWriteTimeUtc 'time'
    Assert-Equal (Get-FileHash -LiteralPath $paths[0]).Hash $files[0].sha256 'hash of a listed file'
    Assert-Equal '' $files[1].sha256 'hash of a file that is not listed'
}
Test 'AutoRecover files in a folder that was set are found' {
    $paths = New-TestProfile
    $env:WORD_CHECK_TEST_CUSTOM = Join-Path $work 'custom'
    [void](New-Item -ItemType Directory -Path $env:WORD_CHECK_TEST_CUSTOM)
    Set-Content -LiteralPath (Join-Path $env:WORD_CHECK_TEST_CUSTOM 'third.asd') -Value 'x'
    Assert-Equal ($paths.Count + 1) (Get-RecoveryState '0.0' @()).Files.Count 'files'
}
Test 'a change that keeps size and time is still found' {
    $paths = New-TestProfile
    $accepted = (Get-RecoveryState '0.0' $paths).Files
    Assert-Allowed (Get-RecoveryRefusal 0 (Get-RecoveryState '0.0' $paths).Files $accepted)
    $time = (Get-Item -LiteralPath $paths[0]).LastWriteTimeUtc
    Set-Content -LiteralPath $paths[0] -Value 'y'
    (Get-Item -LiteralPath $paths[0]).LastWriteTimeUtc = $time
    Assert-Refused (Get-RecoveryRefusal 0 (Get-RecoveryState '0.0' $paths).Files $accepted) 'another SHA-256'
}
Test 'the script does not start Word while there are AutoRecover files' {
    [void](New-TestProfile)
    Assert-NotStarted (Invoke-SafeCheck) '2 AutoRecover file'
}
Test 'the script does not start Word when the folder that was set is unreachable' {
    New-TestProfile | Remove-Item
    $env:WORD_CHECK_TEST_CUSTOM = Join-Path $work 'no-such-folder'
    Assert-NotStarted (Invoke-SafeCheck) 'cannot be reached'
}
Test 'the script goes on when the manifest lists exactly the files' {
    $paths = New-TestProfile
    $run = Invoke-SafeCheck -Manifest (Write-Manifest (Get-RecoveryState '0.0' $paths).Files)
    Assert-Refused $run.Result.message 'test launcher was reached'
    Assert-Equal '' $run.Result.recoveryChange 'recovery change'
}
Test 'the script does not start Word when a listed file changed' {
    $paths = New-TestProfile
    $manifest = Write-Manifest (Get-RecoveryState '0.0' $paths).Files
    Add-Content -LiteralPath $paths[1] -Value 'x'
    Assert-NotStarted (Invoke-SafeCheck -Manifest $manifest) 'another size'
}
Test 'the script does not start Word while there is a recovery entry, with a manifest too' {
    $paths = New-TestProfile
    $manifest = Write-Manifest (Get-RecoveryState '0.0' $paths).Files
    Assert-NotStarted (Invoke-SafeCheck -Manifest $manifest -Entries 1) '1 document recovery entries'
}
Test 'the script does not start Word while there is a recovery entry, also with another Word running' {
    # A Word with a document open has a document recovery entry. Here both are made up. The refusal
    # comes from the entry alone; the other Word must only be seen and left alone.
    New-TestProfile | Remove-Item
    $env:WORD_CHECK_TEST_OTHER = '4321'
    try { $run = Invoke-SafeCheck -Entries 1 } finally { $env:WORD_CHECK_TEST_OTHER = '' }
    Assert-NotStarted $run '1 document recovery entries'
    Assert-Equal '4321' (@($run.Result.otherWordBefore).Id -join ',') 'the other Word'
    if ($run.Result.wordProcess) { throw 'a Word process was recorded' }
    Assert-Equal '' $run.Result.recoveryChange 'recovery change'
}
Test 'the script does not start Word without a manifest it can read' {
    New-TestProfile | Remove-Item
    Assert-NotStarted (Invoke-SafeCheck -Manifest (Join-Path $work 'no-such-manifest.json')) 'manifest cannot be used'
}
Test 'the script reports recovery data that changed after the first check' {
    $paths = New-TestProfile
    $run = Invoke-SafeCheck -Manifest (Write-Manifest (Get-RecoveryState '0.0' $paths).Files) -Change $paths[0]
    Assert-Refused $run.Result.message 'test launcher was reached'
    Assert-Refused $run.Result.recoveryChange 'another size'
}

'Input rules'
function New-LinkedDocx([string]$Name, [string]$Type) {
    $path = Join-Path $work $Name
    $parts = Read-Parts $good
    $rels = $utf8.GetString($parts['word/_rels/document.xml.rels'])
    $link = "<Relationship Id=`"rId9`" Type=`"$relationships/$Type`" Target=`"https://example.invalid/x`" TargetMode=`"External`"/>"
    $parts['word/_rels/document.xml.rels'] = $utf8.GetBytes($rels.Replace('</Relationships>', "$link</Relationships>"))
    Write-Parts $parts $path
    $path
}
Test 'hyperlinks are not external content' {
    Assert-Equal 0 @(Get-ExternalTargets (New-LinkedDocx 'hyperlink.docx' 'hyperlink')).Count 'external targets'
}
Test 'an external image is found' {
    Assert-Equal 'image: https://example.invalid/x' (Get-ExternalTargets (New-LinkedDocx 'found.docx' 'image')) 'targets'
}
New-TestProfile | Remove-Item
Test 'an external image is refused before Word starts' {
    Assert-NotStarted (Invoke-SafeCheck (New-LinkedDocx 'image.docx' 'image')) 'from outside the file'
}
Test 'a downloaded file is refused before Word starts' {
    $downloaded = Join-Path $work 'downloaded.docx'
    Copy-Item -LiteralPath $good -Destination $downloaded
    Set-Content -LiteralPath $downloaded -Stream Zone.Identifier -Value "[ZoneTransfer]`r`nZoneId=3"
    Assert-NotStarted (Invoke-SafeCheck $downloaded) 'marked as downloaded'
}
Test 'an output folder with files in it is refused and left alone' {
    $out = Join-Path $work 'used'
    [void](New-Item -ItemType Directory -Path $out)
    Set-Content -LiteralPath (Join-Path $out 'keep.txt') -Value 'keep'
    Assert-Equal 2 (Invoke-SafeCheck -Out $out).ExitCode 'exit code'
    Assert-Equal 'keep.txt' (@(Get-ChildItem -LiteralPath $out).Name -join ',') 'files in the folder'
}

$script:realWord = [bool]$Word
if ($Word) {
    'Real Word'
    Test 'a good file opens without repair and every page becomes an image' {
        $hash = (Get-FileHash -LiteralPath $good).Hash
        $run = Invoke-Check $good
        Assert-Equal 'ok' $run.Result.outcome "outcome ($($run.Result.message))"
        Assert-Equal 0 $run.ExitCode 'exit code'
        Assert-Equal 2 $run.Result.pages 'pages'
        Assert-Equal 'page-001.png,page-002.png' ($run.Result.images -join ',') 'images'
        foreach ($image in $run.Result.images) {
            $bytes = [IO.File]::ReadAllBytes((Join-Path $run.Out $image))
            Assert-Equal '137,80,78,71' ($bytes[0..3] -join ',') "PNG signature of $image"
        }
        Assert-Equal $hash (Get-FileHash -LiteralPath $good).Hash 'input hash'
        if ($run.Result.wordVersion -notmatch '^\d+\.\d+\.\d+\.\d+$') { throw "version '$($run.Result.wordVersion)'" }
        Assert-Equal 'Word quit' $run.Result.cleanup 'cleanup'
    }
    foreach ($kind in $damageKinds) {
        # Word opens these three without complaint, so the check cannot call them damaged. These
        # tests record that.
        $expected = if ($kind -in 'missing-image', 'missing-image-relationship', 'missing-styles') { 'ok' } else { 'rejected' }
        Test "damage '$kind' gives '$expected'" {
            $damaged = Join-Path $work "$kind.docx"
            New-DamagedDocx $good $damaged $kind
            $run = Invoke-Check $damaged
            Assert-Equal $expected $run.Result.outcome "outcome ($($run.Result.message))"
            Assert-Equal ($expected -eq 'rejected') ($run.Result.errorCode -ne '') 'an error code'
            Assert-Equal 'Word quit' $run.Result.cleanup 'cleanup'
        }
    }
    Test 'a hanging Word is ended at the timeout' {
        $run = Invoke-Check $good @('-TimeoutSeconds', '120', '-TestFault', 'hang')
        Assert-Equal 'timeout' $run.Result.outcome "outcome ($($run.Result.message))"
        Assert-Equal 5 $run.ExitCode 'exit code'
        Assert-Equal 'fault' $run.Result.stage 'stage'
        Assert-Equal 'own Word process ended by force' $run.Result.cleanup 'cleanup'
    }
    Test 'an error after opening the file still closes Word' {
        $run = Invoke-Check $good @('-TestFault', 'throw')
        Assert-Equal 'error' $run.Result.outcome 'outcome'
        Assert-Equal 1 $run.ExitCode 'exit code'
        Assert-Equal 'Word quit' $run.Result.cleanup 'cleanup'
    }
    Test 'another Word with a document open makes a check refuse, and keeps its document' {
        if ($script:stopped) { throw "not started, because $script:stopped" }
        # The other Word is a second check that keeps its file open until the release file
        # appears. A Word with a document open has a document recovery entry, so the check started
        # meanwhile must refuse before it starts Word. The other check can only finish with both
        # pages if its document stayed open, and it compares the recovery data after its Word quit.
        $out = Join-Path $work 'other'
        [void](New-Item -ItemType Directory -Path $out)
        $arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$check`" -InputFile `"$good`" -OutDir `"$out`"" +
            ' -TimeoutSeconds 600 -TestFault hold'
        if ($RecoveryManifest) { $arguments += " -RecoveryManifest `"$RecoveryManifest`"" }
        $other = Start-Process -FilePath $powershell -ArgumentList $arguments -WindowStyle Hidden -PassThru
        [void]$other.Handle     # keeps the exit code readable
        try {
            $statusFile = Join-Path $out 'status.json'
            $deadline = (Get-Date).AddSeconds(120)
            $stage = ''
            while ($stage -ne 'fault') {
                if ((Get-Date) -gt $deadline -or $other.HasExited) { throw "the other Word did not open its file (step '$stage')" }
                Start-Sleep -Seconds 1
                $stage = try { (Get-Content -LiteralPath $statusFile -Raw -Encoding UTF8 | ConvertFrom-Json).stage } catch { '' }
            }
            $otherWord = (Get-Content -LiteralPath (Join-Path $out 'job.json') -Raw -Encoding UTF8 | ConvertFrom-Json).created
            $second = Invoke-Check $good
            Assert-Equal 'refused' $second.Result.outcome "outcome ($($second.Result.message))"
            Assert-Equal 2 $second.ExitCode 'exit code'
            Assert-Refused $second.Result.message 'document recovery entries'
            Assert-Equal 'Word was not started' $second.Result.cleanup 'cleanup'
            if ($second.Result.wordProcess) { throw "the check started Word process $($second.Result.wordProcess.Id)" }
            if ($otherWord.Id -notin @($second.Result.otherWordBefore).Id) { throw 'the check did not see the other Word' }
        } finally {
            [IO.File]::WriteAllText((Join-Path $out 'release'), '')
            # Its timeout, and the time Word and the process that talks to it can need to end.
            $ended = $other.WaitForExit(780000)
            # Printed here, because an error above ends the test before its other results.
            if (-not $ended) { Write-Host "        the other check, process $($other.Id), still runs" }
            $left = if ($ended) { try { (Read-Result $out).leftRunning } catch { 'unknown: no result.json' } }
            if ($left) { Write-Host "        Word process of the other check left running: $left" }
        }
        if (-not $ended) { throw "the other check, process $($other.Id), still runs" }
        $result = Read-Result $out
        Assert-Safe $result
        Assert-Equal 'ok' $result.outcome "outcome of the other check ($($result.message))"
        Assert-Equal 2 $result.pages 'pages in the other Word'
        Assert-Equal $otherWord.StartTicks $result.wordProcess.StartTicks 'the other Word process'
        Assert-Equal 'Word quit' $result.cleanup 'cleanup of the other Word'
    }
} else {
    'Real Word: skipped (run with -Word)'
}

if ($failed) { "The files of this run were kept in $work" } else { Remove-Item -LiteralPath $work -Recurse -Force }
"Tests run: $run, Failed: $failed"
if ($run -eq 0 -or $failed) { exit 1 }
exit 0
