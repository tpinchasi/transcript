<#
One-command installer for the transcript app (Windows).

  .\install.bat                  install/verify everything
  .\install.bat -Model small     also pre-download a whisper model
  .\install.bat -Start           launch the web UI when done
  .\install.bat -Gpu             use the CUDA build of whisper (NVIDIA GPU
                                 + recent driver required; much faster)

No admin rights and no PATH changes needed: portable binaries
(whisper-cli, ffmpeg, the sherpa-onnx speaker-labelling engine) are
downloaded from GitHub releases into .\bin\,
where the app finds them automatically. Python 3.9+ is the only real
prerequisite; the script installs it via winget if it's missing.
No pip packages are used (see SETUP.md for why).
#>
param(
    [ValidateSet("", "tiny", "base", "small", "medium", "large-v3")]
    [string]$Model = "",
    [switch]$Start,
    [switch]$Gpu
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"  # makes Invoke-WebRequest much faster

$RepoDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$BinDir  = Join-Path $RepoDir "bin"

# Pinned versions — bump deliberately, after testing.
$WhisperUrl = "https://github.com/ggml-org/whisper.cpp/releases/download/v1.9.2/whisper-bin-x64.zip"
if ($Gpu) {
    # CUDA build: runs on the GPU (NVIDIA only, needs a recent driver).
    # Bundles the CUDA DLLs, so the download is much larger (~hundreds of MB).
    $WhisperUrl = "https://github.com/ggml-org/whisper.cpp/releases/download/v1.9.2/whisper-cublas-12.4.0-bin-x64.zip"
}
$FfmpegUrl  = "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-n8.1-latest-win64-gpl-8.1.zip"

function Ok($msg)   { Write-Host "  [OK] $msg" -ForegroundColor Green }
function Info($msg) { Write-Host "  [..] $msg" -ForegroundColor Cyan }
function Fail($msg) { Write-Host "  [!!] $msg" -ForegroundColor Red; exit 1 }

function Refresh-Path {
    $env:Path = [Environment]::GetEnvironmentVariable("Path", "Machine") + ";" +
                [Environment]::GetEnvironmentVariable("Path", "User")
}

# Resolve a working Python 3.9+ interpreter. Ignores the Microsoft Store
# "python" alias stub, which exists on PATH but isn't a real interpreter.
# Returns @{ Exe = ...; Args = @(...) } or $null.
function Find-Python {
    $candidates = @(
        @{ Exe = "py";      Args = @("-3") },
        @{ Exe = "python";  Args = @() },
        @{ Exe = "python3"; Args = @() }
    )
    foreach ($c in $candidates) {
        try {
            $a = $c.Args
            $v = & $c.Exe @a -c "import sys; print('%d.%d' % sys.version_info[:2])" 2>$null
            if ($LASTEXITCODE -eq 0 -and $v -and [version]$v -ge [version]"3.9") { return $c }
        } catch {}
    }
    return $null
}

function Download-Zip($url, $what) {
    $zip = Join-Path $env:TEMP ("transcript-" + $what + ".zip")
    Info "downloading $what ..."
    Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    $dir = Join-Path $env:TEMP ("transcript-" + $what)
    if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
    Expand-Archive -Path $zip -DestinationPath $dir
    Remove-Item $zip
    return $dir
}

Write-Host "Checking prerequisites..."

# 1. Python 3.9+
$Python = Find-Python
if (-not $Python) {
    if (Get-Command winget -ErrorAction SilentlyContinue) {
        Info "Python not found — installing via winget (no admin needed)..."
        winget install -e --id Python.Python.3.12 --accept-source-agreements --accept-package-agreements
        Refresh-Path
        $Python = Find-Python
    }
    if (-not $Python) {
        Fail "Python 3.9+ not found. Install it (winget install Python.Python.3.12 or https://python.org), open a NEW terminal, and re-run this script."
    }
}
Ok ("Python ($($Python.Exe) $($Python.Args -join ' ')) - no pip packages needed, stdlib only".Trim())

# 2. whisper-cli — portable binary into bin\whisper\
# With -Gpu, always (re)install so a previous CPU install gets replaced.
$WhisperExe = Join-Path $BinDir "whisper\whisper-cli.exe"
if (-not $Gpu -and ((Test-Path $WhisperExe) -or (Get-Command whisper-cli -ErrorAction SilentlyContinue))) {
    Ok "whisper-cli"
} else {
    if ($Gpu -and (Test-Path (Join-Path $BinDir "whisper"))) {
        Remove-Item -Recurse -Force (Join-Path $BinDir "whisper")
    }
    $tmp = Download-Zip $WhisperUrl "whisper"
    # Zip layout: Release\whisper-cli.exe + the DLLs it needs. Keep them together.
    $release = Get-ChildItem -Path $tmp -Recurse -Filter "whisper-cli.exe" | Select-Object -First 1
    if (-not $release) { Fail "whisper-cli.exe not found inside the downloaded zip (layout changed?)" }
    New-Item -ItemType Directory -Force -Path (Join-Path $BinDir "whisper") | Out-Null
    Copy-Item -Path (Join-Path $release.DirectoryName "*") -Destination (Join-Path $BinDir "whisper") -Recurse -Force
    Remove-Item -Recurse -Force $tmp
    if ($Gpu) { Ok "whisper-cli (CUDA build) installed to bin\whisper\" }
    else      { Ok "whisper-cli installed to bin\whisper\" }
}

# 3. ffmpeg — portable binary into bin\ffmpeg\
$FfmpegExe = Join-Path $BinDir "ffmpeg\ffmpeg.exe"
if ((Test-Path $FfmpegExe) -or (Get-Command ffmpeg -ErrorAction SilentlyContinue)) {
    Ok "ffmpeg"
} else {
    $tmp = Download-Zip $FfmpegUrl "ffmpeg"
    $exe = Get-ChildItem -Path $tmp -Recurse -Filter "ffmpeg.exe" | Select-Object -First 1
    if (-not $exe) { Fail "ffmpeg.exe not found inside the downloaded zip (layout changed?)" }
    New-Item -ItemType Directory -Force -Path (Join-Path $BinDir "ffmpeg") | Out-Null
    Copy-Item -Path $exe.FullName -Destination (Join-Path $BinDir "ffmpeg") -Force
    Remove-Item -Recurse -Force $tmp
    Ok "ffmpeg installed to bin\ffmpeg\"
}

# 4. Optional model pre-download (otherwise it happens on first transcription)
if ($Model) {
    Info "pre-downloading '$Model' model to ~\.cache\whisper-models\ ..."
    $a = $Python.Args
    Push-Location (Join-Path $RepoDir "app")
    & $Python.Exe @a -c "from transcribe import ensure_model; ensure_model('$Model')"
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { Fail "model download failed" }
    Ok "model '$Model' ready"
} else {
    Info "no model pre-downloaded - the first transcription downloads one automatically (medium is ~1.5GB)"
}

# 5. Speaker-labelling engine (sherpa-onnx) + its models, ~50MB. Optional:
# if this fails, transcription still works and it's retried on first use.
Info "fetching speaker-labelling engine and models (~50MB, one-time)..."
$a = $Python.Args
Push-Location (Join-Path $RepoDir "app")
& $Python.Exe @a -c "from diarize import prepare; prepare()" | Out-Null
$code = $LASTEXITCODE
Pop-Location
if ($code -eq 0) { Ok "speaker labels ready (sherpa-onnx)" }
else { Info "couldn't fetch the speaker-labelling engine now - it will be retried on first use" }

Write-Host ""
Write-Host "All set. Start it with:"
Write-Host ""
Write-Host "    .\start.bat                                          # web UI at http://localhost:8737"
Write-Host "    python app\transcribe.py recording.m4a -l he         # or the CLI"
Write-Host ""
Write-Host "See INSTALL.md for full usage."

if ($Start) {
    & (Join-Path $RepoDir "start.ps1")
}
