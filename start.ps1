# Launch the transcription web UI (Windows). Extra args pass through to
# webui.py (e.g. .\start.bat --port 9000 --no-browser).
param([Parameter(ValueFromRemainingArguments = $true)][string[]]$Rest)

$ErrorActionPreference = "Stop"
$RepoDir = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $Rest) { $Rest = @() }

$candidates = @(
    @{ Exe = "py";      Args = @("-3") },
    @{ Exe = "python";  Args = @() },
    @{ Exe = "python3"; Args = @() }
)
foreach ($c in $candidates) {
    $a = $c.Args
    try {
        & $c.Exe @a -c "import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)" 2>$null
        if ($LASTEXITCODE -eq 0) {
            & $c.Exe @a -u (Join-Path $RepoDir "app\webui.py") @Rest
            exit $LASTEXITCODE
        }
    } catch {}
}
Write-Host "Python 3.9+ not found. Run .\install.bat first." -ForegroundColor Red
exit 1
