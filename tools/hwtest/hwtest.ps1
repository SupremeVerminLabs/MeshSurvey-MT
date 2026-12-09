# MeshSurvey hardware check for Windows (PowerShell 5.1 or 7).
# Listen-only by default: nothing is transmitted and no radio setting or channel is changed unless you pass
# -AllowTx (one Meshtastic test ping) or -AllowConfig (hop-limit and preset round trip with restore) and type the confirmation.
# Results go to a folder on your Desktop and a zip you can attach in the chat.
param([switch]$AllowTx, [switch]$AllowConfig, [switch]$SkipTests, [switch]$SkipPhone)

$ErrorActionPreference = 'Stop'
$Repo = Join-Path $HOME 'MeshSurvey-MT'
$Stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$Out = Join-Path ([Environment]::GetFolderPath('Desktop')) "MeshSurvey-check-$Stamp"
New-Item -ItemType Directory -Force -Path $Out | Out-Null
$Summary = Join-Path $Out 'summary.txt'
function Note($t) { Write-Host $t; Add-Content -Path $Summary -Value $t }
function Step($t) { Write-Host ''; Write-Host "== $t" -ForegroundColor Cyan; Add-Content -Path $Summary -Value "`r`n== $t" }
function Has($cmd) { [bool](Get-Command $cmd -ErrorAction SilentlyContinue) }
function Ask($q) { (Read-Host "$q [y/N]") -match '^(y|yes)$' }
function RefreshPath { $env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User') }

Note "MeshSurvey hardware check $Stamp on $env:COMPUTERNAME"
Note ("Mode: " + $(if ($AllowTx -or $AllowConfig) { "AllowTx=$AllowTx AllowConfig=$AllowConfig" } else { 'listen-only' }))

# ---------------------------------------------------------------- 1. tools
Step '1. Tools (Git, Java 17, adb)'
$need = @()
if (-not (Has git)) { $need += @{ n = 'Git'; id = 'Git.Git' } }
$javaOk = $false
if (Has java) { $v = (& java -version 2>&1 | Out-String); if ($v -match 'version "(\d+)') { $javaOk = [int]$Matches[1] -ge 17 } }
if (-not $javaOk) { $need += @{ n = 'Java 17 (Temurin)'; id = 'EclipseAdoptium.Temurin.17.JDK' } }
if (-not $SkipPhone -and -not (Has adb)) { $need += @{ n = 'Android platform-tools (adb)'; id = 'Google.PlatformTools' } }
if ($need.Count -gt 0) {
    Note ('Missing: ' + (($need | ForEach-Object { $_.n }) -join ', '))
    if (-not (Has winget)) { Note 'winget is not available: install those by hand, then run this again.'; exit 1 }
    if (Ask 'Install them now with winget?') {
        foreach ($p in $need) { winget install -e --id $p.id --accept-source-agreements --accept-package-agreements }
        RefreshPath
    } else { Note 'Stopped: tools missing.'; exit 1 }
}
if (-not $env:JAVA_HOME) {
    $jdk = Get-ChildItem 'C:\Program Files\Eclipse Adoptium' -Directory -ErrorAction SilentlyContinue | Where-Object Name -like 'jdk-17*' | Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName; $env:Path = "$($jdk.FullName)\bin;$env:Path" }
}
Note ('git: ' + (& git --version)); Note ('java: ' + ((& java -version 2>&1 | Select-Object -First 1) -join ''))
if (Has adb) { Note ('adb: ' + ((& adb version | Select-Object -First 1) -join '')) }

# ---------------------------------------------------------------- 2. code
Step '2. Code (latest main)'
if (Test-Path (Join-Path $Repo '.git')) { git -C $Repo pull --ff-only } else { git clone https://github.com/SupremeVerminLabs/MeshSurvey-MT.git $Repo }
Note ('commit: ' + (git -C $Repo log -1 --format='%h %s'))
Set-Location $Repo

# ---------------------------------------------------------------- 3. core tests on Windows
if (-not $SkipTests) {
    Step '3. Core tests on this PC (first run downloads Gradle, a few minutes)'
    & .\gradlew.bat :core:desktopTest --console=plain *> (Join-Path $Out 'core-tests.log')
    if ($LASTEXITCODE -eq 0) { Note 'Core tests: PASS' } else { Note 'Core tests: FAIL (see core-tests.log)' }
}

# ---------------------------------------------------------------- 4. USB radios: bench
Step '4. USB radios'
Note 'Close the official Meshtastic / MeshCore apps and web clients first: a radio takes one connection at a time.'
$ports = Get-CimInstance Win32_PnPEntity -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '\((COM\d+)\)' } |
    ForEach-Object { [pscustomobject]@{ Port = ([regex]::Match($_.Name, 'COM\d+')).Value; Name = $_.Name } }
if (-not $ports) { Note 'No serial ports found. Plug in the USB radios (data cables) and run again, or continue for the phone part.' }
else {
    $ports | ForEach-Object { Note "  $($_.Port): $($_.Name)" }
    $pick = Read-Host 'Ports to test, comma separated (Enter = all listed)'
    if ([string]::IsNullOrWhiteSpace($pick)) { $pick = ($ports | ForEach-Object Port) -join ',' }
    $flags = ''
    if ($AllowTx) { if ((Read-Host 'Type SEND to allow one Meshtastic test ping between the first two Meshtastic radios') -eq 'SEND') { $flags += ' --allow-tx' } }
    if ($AllowConfig) { if ((Read-Host 'Type CHANGE to allow the hop-limit and preset round trips (restored after)') -eq 'CHANGE') { $flags += ' --allow-config' } }
    $report = Join-Path $Out 'bench.md'
    Note "Bench on $pick$(if ($flags) { $flags } else { ' (listen-only)' }); takes about 10 minutes with two Meshtastic radios."
    # the report is written next to the app (Gradle splits --args on spaces, and a user folder can contain one), then moved
    & .\gradlew.bat :desktopApp:run --console=plain "--args=--bench --ports $pick$flags --out bench-$Stamp.md" *> (Join-Path $Out 'bench-run.log')
    $made = Join-Path $Repo "desktopApp\bench-$Stamp.md"
    if (Test-Path $made) { Move-Item $made $report -Force }
    if (Test-Path $report) { Get-Content $report | Select-String '^\| B' | ForEach-Object { Note $_.Line } } else { Note 'Bench did not write a report (see bench-run.log).' }
}

# ---------------------------------------------------------------- 5. phone
if (-not $SkipPhone -and (Has adb)) {
    Step '5. Android phone'
    $dev = (& adb devices) | Select-String "`tdevice$"
    if (-not $dev) { Note 'No phone found. Turn on USB debugging (Settings > About > tap Build number 7 times > Developer options), plug in, tap Allow, run again.' }
    else {
        Note ('Phone: ' + ((& adb shell getprop ro.product.model) -join '') + ', Android ' + ((& adb shell getprop ro.build.version.release) -join ''))
        $installed = ((& adb shell dumpsys package meshsurvey.lite) | Select-String 'versionCode=(\d+)' | Select-Object -First 1)
        if ($installed) { Note ("Installed build: " + $installed.Matches[0].Groups[1].Value) } else { Note 'MeshSurvey is not installed on the phone.' }
        $m = Invoke-RestMethod 'https://github.com/SupremeVerminLabs/MeshSurvey-MT/releases/download/alpha/update.json'
        Note "Latest alpha: build $($m.build) ($($m.version))"
        if (Ask "Install alpha build $($m.build) on the phone now (keeps its data)?") {
            $f = $m.files | Where-Object platform -eq 'android' | Select-Object -First 1
            $apk = Join-Path $Out $f.name
            Invoke-WebRequest "https://github.com/SupremeVerminLabs/MeshSurvey-MT/releases/download/alpha/$($f.name)" -OutFile $apk
            if ((Get-FileHash $apk -Algorithm SHA256).Hash.ToLower() -ne $f.sha256) { Note 'Download checksum mismatch: not installed.' }
            else {
                $r = (& adb install -r $apk 2>&1 | Out-String); Note ('Install: ' + $r.Trim())
                if ($r -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') { Note 'The installed copy is signed with the old test key: uninstall MeshSurvey on the phone once (export data first), then run again.' }
                Remove-Item $apk
            }
        }
        & adb logcat -c
        Write-Host ''
        Write-Host 'Now on the phone: open MeshSurvey, connect both Bluetooth radios (Radios tab), open Map and Tools > Pings.' -ForegroundColor Yellow
        Write-Host 'Leave it running about 3 minutes (RX-only stays as you set it; nothing is sent unless you press a button).' -ForegroundColor Yellow
        Read-Host 'Press Enter when done'
        $appPid = ((& adb shell pidof meshsurvey.lite) -join '').Trim()
        if ($appPid) { & adb logcat -d -v time --pid=$appPid *> (Join-Path $Out 'phone-app-log.txt'); Note 'Saved the app log (MeshSurvey process only).' }
        else { Note 'MeshSurvey was not running when the log was taken.' }
        & adb shell screencap -p /sdcard/meshsurvey-check.png; & adb pull /sdcard/meshsurvey-check.png (Join-Path $Out 'phone-screen.png') | Out-Null; & adb shell rm /sdcard/meshsurvey-check.png
        & adb logcat -d -v time -b crash *> (Join-Path $Out 'phone-crashes.txt')
    }
}

# ---------------------------------------------------------------- 6. pack
Step '6. Result'
$zip = "$Out.zip"
Compress-Archive -Path "$Out\*" -DestinationPath $zip -Force
Note "Folder: $Out"
Note "Zip:    $zip  <- attach this in the chat"
