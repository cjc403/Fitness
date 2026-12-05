# Guard against re-adding real administrator credentials to tracked files.
#
# Design constraints:
#  - Never hard-code a real password in this script, tests or the repository;
#  - Read candidate admin passwords at runtime from the private handover document
#    that lives outside the repository;
#  - Print only file paths and line numbers, never the secret value.
#
# Usage (from the repository root):
#   powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/check-tracked-credentials.ps1
# Exit codes: 0 = clean, 1 = suspected credential found, 2 = private source missing (skipped).

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$handover = Join-Path (Split-Path -Parent $repo) ([char]0x4EA4 + [char]0x63A5 + [char]0x6587 + [char]0x6863 + '\FitChain_' + [char]0x9879 + [char]0x76EE + [char]0x4EA4 + [char]0x63A5 + [char]0x6587 + [char]0x6863 + '.md')

if (-not (Test-Path -LiteralPath $handover)) {
    Write-Output 'SKIP: private handover document not found; credential check not executed.'
    exit 2
}

$secrets = New-Object System.Collections.Generic.HashSet[string]
foreach ($line in Get-Content -LiteralPath $handover -Encoding UTF8) {
    if ($line -notmatch '^\s*\|') { continue }
    $cells = $line.Split('|') | ForEach-Object { $_.Trim() }
    if ($cells.Count -lt 4) { continue }
    if ($cells[1] -notmatch '^`?admin`?$') { continue }
    for ($i = $cells.Count - 2; $i -ge 2; $i--) {
        $cell = $cells[$i].Trim('`', ' ')
        # Passwords are at least 8 characters; role labels and placeholders are shorter
        # or contain non-ASCII text, which is excluded here.
        if ($cell.Length -ge 8 -and $cell -match '^[\x21-\x7E]+$' -and $cell -ne 'password') {
            [void]$secrets.Add($cell)
            break
        }
    }
}

if ($secrets.Count -eq 0) {
    Write-Output 'SKIP: no administrator credential candidates found in the private handover document.'
    exit 2
}

# Read Git's NUL-delimited UTF-8 output directly. PowerShell's native-command
# pipeline splits lines and Windows PowerShell uses the console encoding;
# neither preserves every filename. With -z, core.quotepath cannot escape names.
$gitInfo = New-Object System.Diagnostics.ProcessStartInfo
$gitInfo.FileName = 'git'
$gitInfo.Arguments = 'ls-files -z --cached --others --exclude-standard'
$gitInfo.WorkingDirectory = $repo
$gitInfo.UseShellExecute = $false
$gitInfo.CreateNoWindow = $true
$gitInfo.RedirectStandardOutput = $true
$gitInfo.RedirectStandardError = $true
$gitInfo.StandardOutputEncoding = New-Object System.Text.UTF8Encoding($false, $true)
$gitProcess = New-Object System.Diagnostics.Process
$gitProcess.StartInfo = $gitInfo
try {
    [void]$gitProcess.Start()
    $stdoutTask = $gitProcess.StandardOutput.ReadToEndAsync()
    $stderrTask = $gitProcess.StandardError.ReadToEndAsync()
    $gitProcess.WaitForExit()
    $fileList = $stdoutTask.GetAwaiter().GetResult()
    [void]$stderrTask.GetAwaiter().GetResult()
    if ($gitProcess.ExitCode -ne 0) {
        throw ('Unable to enumerate repository files (git exit {0}).' -f $gitProcess.ExitCode)
    }
} finally {
    $gitProcess.Dispose()
}
$files = $fileList.Split([char[]]@([char]0), [System.StringSplitOptions]::RemoveEmptyEntries)
$hits = 0
foreach ($relative in $files) {
    $path = Join-Path $repo $relative
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
    if ((Get-Item -LiteralPath $path).Length -gt 5MB) { continue }
    $lines = @(Get-Content -LiteralPath $path -Encoding UTF8 -ErrorAction SilentlyContinue)
    for ($n = 0; $n -lt $lines.Count; $n++) {
        foreach ($secret in $secrets) {
            if ($lines[$n].Contains($secret)) {
                Write-Output ('HIT: {0}:{1} (value redacted)' -f $relative, ($n + 1))
                $hits++
                break
            }
        }
    }
}

if ($hits -gt 0) {
    Write-Output ('FAIL: {0} tracked location(s) contain an administrator credential literal.' -f $hits)
    exit 1
}
Write-Output 'PASS: no tracked file contains an administrator credential literal.'
exit 0
