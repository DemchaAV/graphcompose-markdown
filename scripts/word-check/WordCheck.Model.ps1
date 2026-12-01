# Access to Word's object model. Windows PowerShell 5.1 turns a property read that fails into
# $null without an error. A busy Word would then look like a Word without documents, so every
# property is read through WordCheckNative.Read, which throws. Failed method calls and property
# writes throw by themselves. The tests run these functions against made-up objects.

# Word was busy and did not run the call: RPC_E_CALL_REJECTED and RPC_E_SERVERCALL_RETRYLATER.
$notRun = -2147418111, -2147417846

# Repeats a call only when Word did not run it. Never return a Word collection from $Call:
# PowerShell would replace it with its items.
function Invoke-Word([scriptblock]$Call) {
    for ($attempt = 1; ; $attempt++) {
        try {
            return & $Call
        } catch {
            if ($_.Exception.GetBaseException().HResult -notin $notRun -or $attempt -ge 60) { throw }
            Start-Sleep -Milliseconds 500
        }
    }
}

# Reads a property, or a chain such as 'Documents.Count'.
function Get-WordValue($Object, [string]$Path) {
    Invoke-Word { [WordCheckNative]::Read($Object, $Path) }
}

function Get-WordDocument($App, [int]$Index) {
    Invoke-Word { [WordCheckNative]::Item($App, 'Documents', $Index) }
}

# What the rules need to know about a document that should be empty.
function Get-DocumentState($Document) {
    [pscustomobject]@{
        Name       = Get-WordValue $Document 'Name'
        # An unsaved document has no path, and Word may report that as no value at all. A failed
        # read still throws.
        Path       = Invoke-Word { [WordCheckNative]::ReadText($Document, 'Path') }
        Saved      = Get-WordValue $Document 'Saved'
        Characters = Get-WordValue $Document 'Characters.Count'
        Shapes     = Get-WordValue $Document 'Shapes.Count'
    }
}

# Closes the checked copy and the start-up document, and quits when nothing else is open. Returns
# the reason when Word may not quit. A failed read throws, so Word does not quit then either.
function Close-Word($App, $Document, [string]$BlankName) {
    if ($Document) { [void](Invoke-Word { $Document.Close(0) }) }
    if ((Get-WordValue $App 'Documents.Count') -eq 1) {
        # Word can keep its start-up document.
        $last = Get-WordDocument $App 1
        $state = Get-DocumentState $last
        if ($BlankName -and $state.Name -ceq $BlankName -and -not (Get-BlankRefusal $state)) {
            [void](Invoke-Word { $last.Close(0) })
        }
    }
    $refusal = Get-QuitRefusal (Get-WordValue $App 'Documents.Count')
    if ($refusal) { return $refusal }
    [void](Invoke-Word { $App.Quit(0) })
    ''
}
