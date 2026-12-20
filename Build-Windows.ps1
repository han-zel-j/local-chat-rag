$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$jdk = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin' } else { Split-Path (Get-Command jpackage.exe).Source }
$packager = Join-Path $jdk 'jpackage.exe'
if (!(Test-Path -LiteralPath $packager)) { throw 'Use a full JDK 25 to build the Windows app.' }
& .\gradlew.bat --no-daemon --max-workers=1 '-Pkotlin.incremental=false' '-Pkotlin.compiler.execution.strategy=in-process' :server:stageLocalRuntime :desktop:stageLocalRuntime
if ($LASTEXITCODE) { throw 'Gradle staging failed.' }
$dest = Join-Path $PSScriptRoot ('build\windows\' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
$app = Join-Path $dest 'Local Chat RAG'
$main = @(Get-ChildItem desktop\build\local-runtime -Filter 'desktop-*.jar')
if ($main.Count -ne 1) { throw 'Expected exactly one desktop jar.' }
$options = @(
    '--type', 'app-image', '--name', 'Local Chat RAG', '--dest', $dest,
    '--input', 'desktop\build\local-runtime', '--main-jar', $main[0].Name,
    '--main-class', 'desktop.WindowsLauncher', '--icon', 'desktop\LocalChatRAG.ico',
    '--app-version', '1.0.0', '--java-options', '--enable-native-access=ALL-UNNAMED',
    '--add-modules', 'java.se,jdk.unsupported,jdk.crypto.ec,jdk.charsets,jdk.localedata,jdk.zipfs,jdk.management,jdk.unsupported.desktop',
    '--jlink-options', '--strip-debug --no-header-files --no-man-pages'
)
& $packager @options
if ($LASTEXITCODE) { throw 'jpackage failed.' }
$server = [IO.Directory]::CreateDirectory((Join-Path $app 'server'))
Copy-Item -Path 'server\build\local-runtime\*.jar' -Destination $server.FullName
Copy-Item -LiteralPath 'LICENSE' -Destination (Join-Path $app 'LICENSE.txt')
if (!(Test-Path -LiteralPath "$app\runtime\bin\javaw.exe")) { throw 'Bundled server runtime is missing.' }
& "$PSScriptRoot\Check-WindowsRelease.ps1" -AppFolder $app
Write-Host "Ready: $app\Local Chat RAG.exe"
Write-Host 'Keep the entire Local Chat RAG folder together.'
