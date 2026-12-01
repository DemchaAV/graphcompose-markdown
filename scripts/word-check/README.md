# Microsoft Word check

`word-check.ps1` opens a copy of a DOCX in its own, separate Microsoft Word and records whether
Word accepts it. For an accepted file it also saves Word's page count, the PDF Word exports and an
image of every page. It is a local tool: CI does not use it. A LibreOffice result does not replace
it.

It needs Windows, Microsoft Word and Windows PowerShell 5.1 (`powershell.exe`, not `pwsh`).
Windows itself makes the page images, so nothing else has to be installed.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\word-check\word-check.ps1 `
    -InputFile build\guide.docx -OutDir build\word-check
```

`-OutDir` must be new or empty. `-TimeoutSeconds` (default 180, from 60 to 3600) limits how long
Word may take, including its start. If Word is not ready by then, it can be left running.
`-RecoveryManifest` is described under "AutoRecover files". `-TestFault` is for the tests only.

**Run one check at a time.** The script does not reliably stop a second check from running at the
same time. Before a manual run, make sure that no other check is running on the computer. If checks
on this computer share a lock for Word, hold that lock for the whole run. The test with two Words
is the only exception: it starts both checks itself, and the second one must refuse.

## Result

`OutDir` holds `result.json`, `word.pdf`, `page-001.png` and so on, the checked copy, and two
working files (`job.json`, `status.json`). **Look at every page image:** the check compares the
number of images with Word's page count, but it does not judge what is on the pages.

| `outcome` | Exit code | Meaning |
|---|---|---|
| `ok` | 0 | Word opened the file without repair, and there is an image of every page |
| `error` | 1 | a step failed, or the number of images differs from Word's page count |
| `refused` | 2 | a safety rule stopped the check; a non-empty `OutDir` gives this exit code but no `result.json` |
| `rejected` | 3 | Word returned an error when it opened the file (`errorCode`); a lost connection to Word is an `error` |
| `prompt` | 4 | a Word dialog stayed visible for 5 s, outside the page count and the export; see below |
| `timeout` | 5 | Word did not finish in time |

An input file that cannot be found or read gives exit code 1 and no `result.json`. A visible dialog
window of Word is a prompt once it has been shown for 5 s; one that closes sooner is a progress
window. While Word counts the pages or exports the PDF, no window is a prompt, because Word can show
a progress window for as long as that work takes. If Word stays in one of those steps, the run ends
as `timeout` instead, also when a real dialog waits there, and `prompts` stays empty. A dialog still
shown when such a step has ended is a prompt 5 s later.

`result.json` also holds the Word version and build, the input's SHA-256, how Word was closed
(`cleanup`), the id of a Word process that was left running (`leftRunning`), and the other Word
processes before and after the run. `recoveryChange` is empty if the recovery data was checked
after Word had ended and had not changed. Otherwise it says what changed, or why this is not known.
Such a run is never `ok`.

**`ok` means "opened without repair", not "undamaged".** The file is opened with repair turned
off, but Word still accepts some damage without saying so: a missing image, a missing image
relationship or a missing styles part, for example. `word-check.Tests.ps1` lists every kind of
damage that was tried and its result.

## Safety rules

- **No start while there is recovery data.** A Word that starts can take over the recovery data of
  an earlier crash, and on a private desktop nobody would see the offer to recover a document.
  If Word has a document recovery entry or an AutoRecover (`.asd`) file, the script does not start
  it. Open Word yourself and deal with the recovery data first. The script checks this as the last
  step before the start, and again after Word has ended. If something changed, do not run the
  check again before you have looked at it. The script looks in Word's default folders and in a
  folder set by the user or by a policy for the user. It does not start Word if a folder that was
  set cannot be reached. A crash of another Word between the check and the start is not covered.
- **No start while any Word has a document open.** In the tests (Word 16, AutoRecover on), a Word
  with an open document had a document recovery entry, so the rule above also refuses while a
  document is open in any Word, including your own, with the message about recovery entries. This
  is deliberate: the script cannot tell such an entry from one left by a crash. Save your documents
  and close Word, then run the check. Do not open documents in Word during a check either: the
  comparison after the check then finds the entry, and the run is never `ok`. Where Word writes
  no such entry, the rules below still keep other Word processes and their documents alone.
- **A desktop of its own.** Windows hands a file the user opens to a Word that already runs on the
  same desktop, even a hidden one. Word therefore starts on a new private desktop.
- **Its own process only.** The script keeps the handle of the process it created. Before it opens
  anything, it checks the process id and start time, and that Word's object model and active
  window belong to that process. The process must not have been running before, and Word must
  hold only its empty, unedited start-up document. If any of this fails, the script opens and
  closes nothing.
- **No other document is closed.** The script closes only the copy, once its unique name is
  proved, and the start-up document if it is still empty. Word quits only when it reports that no document is
  open. If a value cannot be read, Word does not quit. Word is ended by force only if all its
  windows could be listed and every document window is known. This rule sees windows only: it
  cannot find a document without a window. Otherwise Word is left running and the script prints
  its process id. That Word is on the private desktop, so it has no visible window. Never end Word
  processes by name.
- **Only a copy is opened**, read-only, with a hidden document window, and with Word told not to
  add it to its recent files. Word can still save a shortcut of the copy elsewhere; see "What
  Word itself saves". The check fails if the input file changes.
- **No change to the user's Word settings by the script.** Macros and alerts are turned off for
  this Word only. Word's option to update links is saved for the user, so the script leaves it
  alone and refuses files with external relationships other than hyperlinks. It does not look at
  fields that name a file or an address, at embedded documents, or at relationship parts that
  cannot be read, and none of this when the package cannot be read as a ZIP file at all. Check
  files you did not create for these yourself. The script also refuses files marked as
  downloaded, instead of going around Protected View.

If the script itself is ended (not its Word), its Word can stay running.

### AutoRecover files

If the owner of the AutoRecover files has decided that they may stay, one run can accept exactly
those files. There is no switch that ignores AutoRecover files in general, and nothing accepts a
document recovery entry. List the files in a JSON manifest, outside the repository because it
holds private paths, and pass it with `-RecoveryManifest` for that one run:

```json
{ "files": [ {
    "path": "C:\\full\\path\\name.asd",
    "size": 12345,
    "lastWriteTimeUtc": "2026-01-02T03:04:05.0000000Z",
    "sha256": "64 hexadecimal digits"
} ] }
```

`lastWriteTimeUtc` is what `(Get-Item -LiteralPath $path).LastWriteTimeUtc.ToString('o')` prints.
Word starts only if the files that exist are exactly the files in the list, with the same path,
size, time and SHA-256. A changed, missing or extra file stops the check, and so does a manifest
that cannot be read. The script reads a listed file only to calculate its hash. It never opens it
in Word, copies it, moves it or changes it.

## What Word itself saves

Word, not the script, can write to the user's profile. The script does not undo these entries:

- A shortcut of the opened copy in Office's recent folder (`%APPDATA%\Microsoft\Office\Recent`),
  and a change to that folder's `index.dat`. Word can add the shortcut although the script tells
  it not to add the file to its recent files; Word's own recent files list is not changed. The
  shortcut is named after the copy (`word-check-` and 32 hexadecimal digits). The number of
  shortcuts there can stay the same, so a new one can push out an older one, which may be one of
  the user's own.
- The path and reading position of the opened copy, in Word's `Reading Locations` list, also with
  the document window hidden. The list is limited, so a new entry can replace an older one.
- A document recovery entry, if Word is ended by force while a file is open. This can happen after
  a real timeout or dialog. The next Word may then offer to recover the copy, and until the
  entry is gone the script does not start Word again.
- With alerts on, Word also added damaged files to its list of disabled items when it was ended
  during its dialog. This is why the script turns alerts off.

## Tests

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\word-check\word-check.Tests.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\word-check\word-check.Tests.ps1 -Word
```

The first command never starts Word. It tests the rules with made-up values, processes, documents,
windows and recovery files. Where it runs the whole script, it uses a copy that cannot start any
process, reads no real recovery data and sees no real Word processes. Those tests need an installed
Word.

With `-Word`, the tests also run the real check on files they create: a good file, every kind of
damage, a hang before the file is opened, an error after it, and a second Word that holds its
document open: a check started meanwhile must refuse before it starts Word, and the second Word
must keep its document and quit normally. The second Word also belongs to the tests and has its
own private desktop. Because of that refusal, ending the check's own Word while another Word has a
document open is tested only with made-up processes and windows. A timeout with a file open is
tested only with made-up values too, because ending a real Word then can leave recovery data
behind. Each real check is first tested for changed recovery data, a Word that was left running
and other Word processes that ended. After a test with real Word fails, no further Word is
started.

`-Name` runs only the tests whose name matches a wildcard, for example
`-Word -Name "damage 'malformed-xml'*"`. `-RecoveryManifest` is passed on to the real checks. After
the run, read the `Tests run` line: a run with failures, or without any test, exits with code 1.
After a failure the files of the run are kept, and the script prints where they are.
