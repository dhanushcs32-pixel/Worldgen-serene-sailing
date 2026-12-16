param(
    [switch]$Offline,
    [switch]$WithData,
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$proj = $PSScriptRoot
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$results = @()

function Invoke-Gradle([string]$TaskName) {
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        if ($Offline) {
            & .\gradlew.bat $TaskName --offline
        } else {
            & .\gradlew.bat $TaskName
        }
        $exitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevPref
    }
    if ($exitCode -ne 0) {
        throw "Gradle $TaskName failed with exit code $exitCode"
    }
}

function Invoke-Step([string]$Name, [scriptblock]$Action) {
    Write-Host "`n================ $Name ================" -ForegroundColor Cyan
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    & $Action
    $sw.Stop()
    $elapsed = [math]::Round($sw.Elapsed.TotalSeconds, 1)
    $script:results += [pscustomobject]@{ Step = $Name; Status = "PASS"; Seconds = $elapsed }
    Write-Host "PASS: $Name (${elapsed}s)" -ForegroundColor Green
}

Push-Location $proj
try {
    if ($WithData) {
        Invoke-Step "Datagen (runData)" {
            Invoke-Gradle "runData"
        }
    }

    Invoke-Step "Unit, Schema & Codec Tests (test)" {
        Invoke-Gradle "test"
    }

    Invoke-Step "Headless Dedicated Server Self-Test (runSelfTest)" {
        $runDir = Join-Path $proj "run-selftest"
        foreach ($sub in @("world", "config", "logs")) {
            $target = Join-Path $runDir $sub
            if (Test-Path $target) {
                Remove-Item $target -Recurse -Force
            }
        }
        New-Item -ItemType Directory -Force -Path $runDir | Out-Null

        [System.IO.File]::WriteAllText((Join-Path $runDir "eula.txt"), "eula=true`n", $utf8NoBom)
        $propsLines = @(
            "eula=true",
            "level-name=world",
            "level-seed=12345",
            "level-type=sereneworldgen\:endless_ocean",
            "online-mode=false",
            "enable-status=false",
            "spawn-protection=0",
            "max-players=1",
            "view-distance=4",
            "simulation-distance=4",
            "server-port=25599",
            "motd=OceanWorldGen Self-Test"
        )
        [System.IO.File]::WriteAllText((Join-Path $runDir "server.properties"), ($propsLines -join "`n") + "`n", $utf8NoBom)

        Invoke-Gradle "runSelfTest"

        $logFile = Join-Path $runDir "logs\latest.log"
        if (-not (Test-Path $logFile)) {
            throw "Expected self-test log not found at $logFile"
        }
        $logText = Get-Content $logFile -Raw
        if ($logText -notmatch "ALL 6 CHECKS PASSED") {
            throw "Self-test log did not report 'ALL 6 CHECKS PASSED' (check $logFile)"
        }
    }

    if (-not $SkipBuild) {
        Invoke-Step "Release JAR Build (build)" {
            Invoke-Gradle "build"
        }
    }

    Write-Host "`n================ VERIFICATION SUMMARY ================" -ForegroundColor Green
    $results | Format-Table -AutoSize
} finally {
    Pop-Location
}
