# Build the renderer for the desktop and serve the interactive preview at http://localhost:8765
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$HOME\Android\Sdk" }
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = (Get-ChildItem "$HOME\.jdks" -Directory | Select-Object -First 1).FullName }
$android = "$sdk\platforms\android-28\android.jar"
$out = "$root\build\sound-preview"
New-Item -ItemType Directory -Force $out | Out-Null
& "$env:JAVA_HOME\bin\javac" -nowarn -encoding UTF-8 -sourcepath "$root\app\src\main\java" -cp $android -d $out "$PSScriptRoot\SoundPreview.java"
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
& "$env:JAVA_HOME\bin\java" -cp "$out;$android;$root\app\src\main\resources" com.mg4.zorst.telemetry.SoundPreview "$PSScriptRoot\sound-preview.html"
