<#
.SYNOPSIS
  Builds and signs a Flingport release on the maintainer's machine. Asks for the release key
  password once, then:
    1. windows\build.ps1 -Official   (guard built as official, fling.manifest signed)
    2. collects the release files in dist\release: the setup, the Linux .run, the Android APK, the
       browser extension zips and the macOS files of the previous release
    3. writes SHA256SUMS.txt for all of them and signs it (SHA256SUMS.txt.minisig)
    4. checks both signatures with fling-guard
  Nothing is uploaded: publishing stays a separate, deliberate step (gh release create).

  -SavePassword keeps the password after a release that signed fine, encrypted with Windows
  DPAPI for this user on this computer only (%LOCALAPPDATA%\Fling-release). Later releases
  then run without asking. Trade-off: any program running as this user can sign a release.
  -ForgetPassword deletes it.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File windows\release.ps1
.EXAMPLE
  powershell -ExecutionPolicy Bypass -File windows\release.ps1 -SavePassword
#>
# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
param([string]$MacFrom = '', [switch]$SavePassword, [switch]$ForgetPassword)
# Windows PowerShell 5.1 started from PowerShell 7 inherits its PSModulePath and then loads PS 7's
# modules (Get-FileHash, Expand-Archive missing or broken): keep 5.1's own (build.ps1 does the same).
if ($PSVersionTable.PSVersion.Major -lt 6) {
  $env:PSModulePath = ($env:PSModulePath -split ';' | Where-Object {
      $_ -and $_ -notmatch 'microsoft\.powershell_|\\Documents\\PowerShell\\|\\Program Files\\PowerShell\\' }) -join ';'
}
$ErrorActionPreference = 'Stop'
$Store = Join-Path $env:LOCALAPPDATA 'Fling-release\sign-password.xml'   # DPAPI: this user, this PC
if ($ForgetPassword) {
  Remove-Item $Store -Force -ErrorAction SilentlyContinue
  Write-Host 'The saved release key password is deleted.' -ForegroundColor Green
  exit 0
}
$Repo = Split-Path -Parent $PSScriptRoot
$Ver  = (Select-String -Path (Join-Path $Repo 'desktop\fling_app.py') -Pattern '^VERSION = "(.+)"').Matches[0].Groups[1].Value
$Bin  = Join-Path $Repo 'guard\target\release'

# A release is built from a committed tree only: the tag must match the signed files.
$dirty = git -C $Repo status --porcelain --untracked-files=no
if ($dirty) { throw "uncommitted changes - commit them first:`n$($dirty -join "`n")" }
$apk = Join-Path $Repo 'android\Fling.apk'
$newest = Get-ChildItem (Join-Path $Repo 'android') -Recurse -File -Include *.java, *.xml |
  Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not (Test-Path $apk) -or $newest.LastWriteTime -gt (Get-Item $apk).LastWriteTime) {
  throw "android\Fling.apk is older than $($newest.Name): rebuild it with android/build.sh first"
}

$saved = Test-Path $Store
if ($saved) {
  $secure = Import-Clixml $Store                  # a SecureString only this Windows user can decrypt
  Write-Host "==> release key password: saved one (-ForgetPassword deletes it)" -ForegroundColor Cyan
} else {
  $secure = Read-Host "Flingport $Ver - release key password" -AsSecureString
}
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
$env:FLING_SIGN_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
[Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
try {
  Write-Host "==> build $Ver (official, signed list)" -ForegroundColor Cyan
  & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'build.ps1') -Official
  if ($LASTEXITCODE -ne 0) { throw "build.ps1 failed ($LASTEXITCODE)" }

  Write-Host '==> release files' -ForegroundColor Cyan
  $Rel = Join-Path $Repo 'dist\release'
  Remove-Item $Rel -Recurse -Force -ErrorAction SilentlyContinue
  New-Item -ItemType Directory -Force -Path $Rel | Out-Null
  Copy-Item (Join-Path $Repo "dist\Fling-Setup-$Ver.exe") $Rel
  Copy-Item (Join-Path $Repo 'android\Fling.apk') $Rel
  # the browser extensions people install: Chrome-family and Firefox (Safari needs an Xcode build on a Mac)
  foreach ($b in 'chrome', 'firefox') { Copy-Item (Join-Path $Repo "dist\fling-$b-$Ver.zip") $Rel }
  # macOS: built by CI (macos-fling.yml, artifact Fling-macOS-private), shipped as Fling.app.zip
  # only (macos/install.sh, taken from main, unpacks it). Take the newest successful CI build
  # of a commit in this release whose macos/ is unchanged up to HEAD — so new Mac features ship;
  # else (or with -MacFrom <tag>) the previous release's zip, as before.
  $macDone = $false
  if (-not $MacFrom) {
    $runs = gh run list --repo orfixe/flingport --workflow macos-fling.yml --status success --limit 20 `
      --json databaseId,headSha | ConvertFrom-Json
    foreach ($r in $runs) {
      git -C $Repo merge-base --is-ancestor $r.headSha HEAD 2>$null
      if ($LASTEXITCODE -ne 0) { continue }                         # not in this release
      git -C $Repo diff --quiet $r.headSha HEAD -- macos
      if ($LASTEXITCODE -ne 0) { break }                            # macos/ changed since: too old
      $tmp = Join-Path $env:TEMP "fling-mac-$($r.databaseId)"
      Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue
      gh run download $r.databaseId --repo orfixe/flingport -n Fling-macOS-private -D $tmp
      $zip = Join-Path $tmp 'Fling.app.zip'
      if ($LASTEXITCODE -eq 0 -and (Test-Path $zip)) {
        Copy-Item $zip $Rel -Force
        Write-Host "    macOS: CI build of $($r.headSha.Substring(0,7)) (run $($r.databaseId))" -ForegroundColor Cyan
        $macDone = $true
      }
      Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue
      break
    }
  }
  if (-not $macDone) {
    if (-not $MacFrom) {
      $MacFrom = (gh release view --repo orfixe/flingport --json tagName -q .tagName)
      Write-Host "    macOS: no CI build matches this release's macos/ - the Mac app of $MacFrom" -ForegroundColor Yellow
    }
    # GitHub's file storage drops connections in bursts on some networks: try a few times
    for ($try = 1; ; $try++) {
      gh release download $MacFrom --repo orfixe/flingport --dir $Rel `
        --pattern Fling.app.zip --clobber
      if ($LASTEXITCODE -eq 0) { break }
      if ($try -ge 5) { throw "could not fetch the macOS files of $MacFrom" }
      Write-Host "    download failed, retry $try of 4..." -ForegroundColor Yellow
      Start-Sleep -Seconds (4 * $try)
    }
  }
  # Linux: Fling-Setup-<v>-linux.run, built by linux/make-run.sh with Git for Windows' bash
  # (igncr: the script itself may have CRLF in a Windows checkout; the payload is made LF)
  $GitDir = Split-Path (Split-Path (Get-Command git).Source)          # ...\Git\cmd\git.exe → ...\Git
  $GitBash = @((Join-Path $GitDir 'bin\bash.exe'), (Join-Path (Split-Path $GitDir) 'bin\bash.exe'),
               (Join-Path $env:ProgramFiles 'Git\bin\bash.exe')) | Where-Object { Test-Path $_ } | Select-Object -First 1
  if (-not $GitBash) { throw "Git Bash not found (Git for Windows; needed for the Linux installer)" }
  Push-Location $Repo
  try { & $GitBash -o igncr linux/make-run.sh dist/release | Out-Host } finally { Pop-Location }
  if ($LASTEXITCODE -ne 0) { throw "linux/make-run.sh failed ($LASTEXITCODE)" }
  # The new names (Flingport-...). Until 0.9.x the setup, the APK and the Mac zip are also there
  # under the old names: the updaters of versions up to 0.8.9 look for exactly those.
  Copy-Item (Join-Path $Rel "Fling-Setup-$Ver.exe") (Join-Path $Rel "Flingport-Setup-$Ver.exe")
  Copy-Item (Join-Path $Rel 'Fling.apk') (Join-Path $Rel 'Flingport.apk')
  Copy-Item (Join-Path $Rel 'Fling.app.zip') (Join-Path $Rel 'Flingport.app.zip')
  foreach ($b in 'chrome', 'firefox') {
    Move-Item (Join-Path $Rel "fling-$b-$Ver.zip") (Join-Path $Rel "flingport-$b-$Ver.zip")
  }

  Write-Host '==> SHA256SUMS.txt' -ForegroundColor Cyan
  $Sums = Join-Path $Rel 'SHA256SUMS.txt'
  $lines = Get-ChildItem $Rel -File | Where-Object { $_.Name -notlike 'SHA256SUMS*' } | Sort-Object Name |
    ForEach-Object { '{0}  {1}' -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower(), $_.Name }
  [IO.File]::WriteAllText($Sums, ($lines -join "`n") + "`n")
  & (Join-Path $Bin 'fling-sign.exe') sign $Sums --comment "fling-release version=$Ver"
  if ($LASTEXITCODE -ne 0) {
    if ($saved) { throw 'signing SHA256SUMS.txt failed - wrong saved password? run with -ForgetPassword, then again' }
    throw 'signing SHA256SUMS.txt failed'
  }
  if ($SavePassword -and -not $saved) {             # only a password that just signed is kept
    New-Item -ItemType Directory -Force -Path (Split-Path $Store) | Out-Null
    $secure | Export-Clixml $Store
    Write-Host "==> password saved for later releases ($Store)" -ForegroundColor Cyan
  }

  Write-Host '==> check' -ForegroundColor Cyan
  & (Join-Path $Bin 'fling-guard.exe') verify $Sums
  if ($LASTEXITCODE -ne 0) { throw 'SHA256SUMS.txt signature does not verify' }
  & (Join-Path $Bin 'fling-guard.exe') check (Join-Path $Repo 'build\windows\out\Fling')
  if ($LASTEXITCODE -ne 0) { throw 'the signed install list does not verify' }
  Write-Host "==> ready: $Rel" -ForegroundColor Green
  Get-ChildItem $Rel | Format-Table Name, Length
} finally {
  Remove-Item Env:FLING_SIGN_PASSWORD -ErrorAction SilentlyContinue
}
