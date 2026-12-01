# Safety rules of the Word check, and the functions that read the data they need. The
# Get-*Refusal functions and Get-FailureOutcome only look at the values they are given, so the
# tests run them against made-up data without starting Word. Nothing here changes anything.
#
# A process identity is an object with Id and StartTicks (UTC ticks, as a string).
# Each Get-*Refusal function returns $null when the action is allowed, otherwise the reason.

function New-ProcessIdentity([int]$Id, [string]$StartTicks) {
    [pscustomobject]@{ Id = $Id; StartTicks = $StartTicks }
}

function Get-ProcessIdentity([int]$Id) {
    try {
        $process = Get-Process -Id $Id -ErrorAction Stop
        New-ProcessIdentity $process.Id ([string]$process.StartTime.ToUniversalTime().Ticks)
    } catch {
        $null
    }
}

function Get-WordIdentities {
    foreach ($process in @(Get-Process -Name WINWORD -ErrorAction SilentlyContinue)) {
        $ticks = try { [string]$process.StartTime.ToUniversalTime().Ticks } catch { '' }
        New-ProcessIdentity $process.Id $ticks
    }
}

# Is the process that runs now the one this script created? Being new is not enough: $Created
# must come from the handle CreateProcess returned, never from a process listing.
function Get-OwnershipRefusal($Created, $Current, $Before) {
    if (-not $Created -or -not $Created.StartTicks) { return 'the created process has no known start time' }
    if (@($Before | Where-Object { $_.Id -eq $Created.Id }).Count) {
        return "process $($Created.Id) was already running before the start"
    }
    if (-not $Current) { return "process $($Created.Id) is no longer running" }
    if ($Current.Id -ne $Created.Id) { return "process $($Current.Id) is not the created process $($Created.Id)" }
    if ($Current.StartTicks -ne $Created.StartTicks) {
        return "process $($Created.Id) has another start time: its id was reused"
    }
    $null
}

# May the script use this Word object model? $Instance holds what the object model reports:
# ModelPid (owner of the window it was reached through), ActivePid (owner of its active window),
# Documents and Blank (the one document it starts with, from Get-DocumentState).
function Get-AttachRefusal($Created, $Current, $Before, $Instance) {
    $refusal = Get-OwnershipRefusal $Created $Current $Before
    if ($refusal) { return $refusal }
    if ($Instance.ModelPid -ne $Created.Id) { return "the Word window belongs to process $($Instance.ModelPid)" }
    if ($Instance.ActivePid -ne $Created.Id) { return "the active Word window belongs to process $($Instance.ActivePid)" }
    if ($Instance.Documents -ne 1) { return "a new Word has one blank document, this one has $($Instance.Documents)" }
    Get-BlankRefusal $Instance.Blank
}

# Is this document really empty? A document Word recovered can be unsaved and unedited too, but
# it has content: an empty document has exactly one character, its last paragraph mark.
function Get-BlankRefusal($Document) {
    if ($Document.Path -isnot [string] -or $Document.Path) { return 'the document Word started with is a saved file' }
    if ($Document.Saved -ne $true) { return 'the document Word started with was edited' }
    if ($Document.Characters -ne 1 -or $Document.Shapes -ne 0) {
        return 'the document Word started with is not empty'
    }
    $null
}

# May Word quit? Only when it is known that nothing is open any more. Word can hand a file the user
# opens to an instance that is already running, so being our process is not enough to quit it.
function Get-QuitRefusal($OpenDocuments) {
    if ($OpenDocuments -isnot [int]) { return 'the number of open documents is unknown' }
    if ($OpenDocuments -ne 0) { return "Word still has $OpenDocuments document(s) open" }
    $null
}

# What does a failure in this stage mean? Only an error Word itself returned from opening the file
# means that it rejected the file. A lost connection (an RPC error code) or an error in the script
# does not.
function Get-FailureOutcome([string]$Stage, [Exception]$Cause) {
    if ($Stage -ne 'open' -or $Cause -isnot [Runtime.InteropServices.COMException]) { return 'error' }
    $facility = ($Cause.HResult -shr 16) -band 0x1FFF
    $code = $Cause.HResult -band 0xFFFF
    if ($facility -eq 1 -or ($facility -eq 7 -and $code -ge 1700 -and $code -le 1999)) { return 'error' }
    'rejected'
}

# The state the process that talks to Word saved last, or $null while it cannot be read. A read
# can block that process from replacing the file for a moment; it repeats the replacement.
function Read-Status([string]$Path) {
    try { Get-Content -LiteralPath $Path -Raw -Encoding UTF8 | ConvertFrom-Json } catch { $null }
}

# Which dialogs of Word wait for an answer? A visible dialog window counts once it has been shown
# for 5 s; one that closes sooner is a progress window. While Word counts the pages or exports the
# PDF, no window counts: Word can show a progress window for as long as that takes, and a hang
# there ends at the timeout. A dialog still shown when that step ends counts 5 s later. The step is
# read from $StatusFile, and only while a dialog is shown; a step that cannot be read counts as
# any other step. $ShownSince maps each window handle to the time it was first seen, and is updated.
function Get-PromptWindows($Windows, [hashtable]$ShownSince, [double]$Now, [string]$StatusFile) {
    $dialogs = @($Windows | Where-Object { $_.Visible -and $_.ClassName -match '^(#32770|NUIDialog|bosa_sdm_.*)$' })
    if ($dialogs.Count -and [string](Read-Status $StatusFile).stage -in 'pages', 'export') { $dialogs = @() }
    foreach ($key in @($ShownSince.Keys)) {
        if (@($dialogs | Where-Object { $_.Hwnd -eq $key }).Count -eq 0) { $ShownSince.Remove($key) }
    }
    foreach ($dialog in $dialogs) {
        if (-not $ShownSince.ContainsKey($dialog.Hwnd)) { $ShownSince[$dialog.Hwnd] = $Now }
    }
    @($dialogs | Where-Object { $Now - $ShownSince[$_.Hwnd] -ge 5 })
}

# May the created process be ended by force? Every document window must be known: the checked
# copy (its name holds $Token), the start-up document recorded when ownership was proved, or a
# frame without a document. $Windows must come from a strict listing.
function Get-KillRefusal($Created, $Current, $Before, $Windows, $Token, $Blank) {
    $refusal = Get-OwnershipRefusal $Created $Current $Before
    if ($refusal) { return $refusal }
    if (-not $Token) { return 'the name of the checked copy is unknown' }
    foreach ($window in @($Windows | Where-Object { $_.ClassName -eq 'OpusApp' })) {
        if ($window.Title -eq '' -or $window.Title -eq 'Word') { continue }
        if ($window.Title.Contains($Token)) { continue }
        if ($Blank -and $window.Hwnd -eq $Blank.Hwnd -and $window.Title -eq $Blank.Title) { continue }
        return "Word shows a document the check did not open: '$($window.Title)'"
    }
    $null
}

# Must Word be left running? $WorkerProblem says why the state of the process that talks to Word
# is unknown. $Outcome and $Message come from the attach step, $NotQuit from the attempt to quit,
# $KillRefusal from Get-KillRefusal.
function Get-CleanupRefusal([string]$WorkerProblem, [string]$Outcome, [string]$Message, [string]$NotQuit, [string]$KillRefusal) {
    if ($WorkerProblem) {
        return $WorkerProblem
    }
    if ($Outcome -eq 'refused') {
        return "ownership was not proved: $Message"
    }
    if ($NotQuit) {
        return $NotQuit
    }
    if ($KillRefusal) {
        return $KillRefusal
    }
    $null
}

# May Word start, and is its recovery data still the same? A starting Word can take over the
# recovery data of an earlier crash. On the private desktop the user would not see the offer to
# recover a document. $Accepted holds the files of the manifest given for this one run: they must
# be exactly the files that exist. Nothing can accept a recovery entry.
function Get-RecoveryRefusal([int]$Entries, $Files, $Accepted) {
    if ($Entries) { return "Word has $Entries document recovery entries; open Word and deal with them first" }
    $found = @($Files | Where-Object { $_ })
    $listed = @($Accepted | Where-Object { $_ })
    if ($found.Count -and -not $listed.Count) {
        return "Word has $($found.Count) AutoRecover file(s); open Word and deal with them first"
    }
    foreach ($file in $found) {
        $match = @($listed | Where-Object { [string]::Equals($_.path, $file.path, 'OrdinalIgnoreCase') })
        if ($match.Count -ne 1) { return 'an AutoRecover file is not listed exactly once in the manifest' }
        if ("$($match[0].size)" -cne "$($file.size)") { return 'a listed AutoRecover file has another size' }
        if ($match[0].lastWriteTimeUtc -cne $file.lastWriteTimeUtc) { return 'a listed AutoRecover file has another time' }
        if ($match[0].sha256 -ne $file.sha256) { return 'a listed AutoRecover file has another SHA-256' }
    }
    if ($listed.Count -ne $found.Count) { return 'a listed AutoRecover file is missing' }
    $null
}

# Reads the manifest. An incomplete one is an error, so it can never match less strictly.
function Read-RecoveryManifest([string]$Path) {
    $files = @((Get-Content -LiteralPath $Path -Raw -Encoding UTF8 | ConvertFrom-Json).files)
    foreach ($file in $files) {
        if (-not $file.path -or "$($file.size)" -notmatch '^\d+$' -or "$($file.sha256)" -notmatch '^[0-9a-fA-F]{64}$' -or
            "$($file.lastWriteTimeUtc)" -notmatch '^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{7}Z$') {
            throw 'every file needs a path, size, lastWriteTimeUtc and sha256'
        }
    }
    $files
}

# The keys and values directly under one key of the current user; 0 when there is no such key.
function Get-RegistryItemCount([string]$Path) {
    $key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey($Path)
    if (-not $key) { return 0 }
    try { $key.SubKeyCount + $key.ValueCount } finally { $key.Dispose() }
}

# The user's profile folders as Windows knows them. Environment variables can point elsewhere.
function Get-ProfileFolders {
    foreach ($name in 'ApplicationData', 'LocalApplicationData') {
        $folder = [Environment]::GetFolderPath($name)
        if (-not $folder) { throw "Windows does not know the folder $name" }
        $folder
    }
}

# The AutoRecover folders that the user or a policy has set.
function Get-CustomRecoveryFolders([string]$OfficeVersion) {
    foreach ($root in 'Software\Microsoft', 'Software\Policies\Microsoft') {
        $options = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey("$root\Office\$OfficeVersion\Word\Options")
        if ($options) {
            try { [string]$options.GetValue('AUTOSAVE-PATH') } finally { $options.Dispose() }
        }
    }
}

# Every folder that can hold AutoRecover files. Word creates its default folders when it needs
# them, so they may be missing. A folder that was set but cannot be reached is an error.
function Get-RecoveryFolders([string]$OfficeVersion) {
    $roaming, $local = Get-ProfileFolders
    foreach ($folder in "$roaming\Microsoft\Word", "$local\Microsoft\Office\UnsavedFiles") {
        if (Test-Path -LiteralPath $folder -ErrorAction Stop) { $folder }
    }
    foreach ($folder in @(Get-CustomRecoveryFolders $OfficeVersion | Where-Object { $_ })) {
        if (-not (Test-Path -LiteralPath $folder -PathType Container -ErrorAction Stop)) {
            throw 'the AutoRecover folder set for Word cannot be reached'
        }
        $folder
    }
}

# Hashes a file without stopping anyone else from writing, renaming or deleting it meanwhile.
function Get-SharedSha256([string]$Path) {
    $stream = New-Object IO.FileStream($Path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]'ReadWrite, Delete')
    try { (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash.ToLowerInvariant() } finally { $stream.Dispose() }
}

# Reads the recovery data and changes nothing. Only files in $HashPaths are opened, to hash them.
# A place that cannot be read is an error, so Word does not start.
function Get-RecoveryState([string]$OfficeVersion, [string[]]$HashPaths) {
    $files = New-Object 'Collections.Generic.Dictionary[string,object]' ([StringComparer]::OrdinalIgnoreCase)
    foreach ($folder in @(Get-RecoveryFolders $OfficeVersion)) {
        foreach ($file in @(Get-ChildItem -LiteralPath $folder -Filter *.asd -Recurse -File -Force -ErrorAction Stop)) {
            $files[$file.FullName] = [pscustomobject]@{
                path             = $file.FullName
                size             = $file.Length
                lastWriteTimeUtc = $file.LastWriteTimeUtc.ToString('o')
                sha256           = if ($HashPaths -contains $file.FullName) { Get-SharedSha256 $file.FullName } else { '' }
            }
        }
    }
    [pscustomobject]@{
        Entries = Get-RegistryItemCount "Software\Microsoft\Office\$OfficeVersion\Word\Resiliency\DocumentRecovery"
        Files   = @($files.Values)
    }
}

# Word follows links to outside content when it opens a document. Its setting for that is saved
# for the user, so the script may not change it and refuses such files instead. Returns the
# external targets that are not hyperlinks. A package that cannot be read returns nothing:
# it is damaged, and reporting what Word does with it is the point of the check.
function Get-ExternalTargets([string]$Path) {
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = $null
    try {
        $zip = [IO.Compression.ZipFile]::OpenRead($Path)
    } catch {
        return
    }
    try {
        foreach ($entry in @($zip.Entries | Where-Object { $_.FullName -like '*.rels' })) {
            try {
                $reader = New-Object IO.StreamReader($entry.Open())
                try { $rels = [xml]$reader.ReadToEnd() } finally { $reader.Dispose() }
            } catch {
                continue
            }
            foreach ($rel in @($rels.DocumentElement.ChildNodes)) {
                if ($rel.TargetMode -eq 'External' -and $rel.Type -notlike '*/hyperlink') {
                    "$($rel.Type.Split('/')[-1]): $($rel.Target)"
                }
            }
        }
    } finally {
        $zip.Dispose()
    }
}
