$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$backend = $null
try {
    $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { (Get-Command java.exe).Source }
    if (!(Test-Path -LiteralPath $java)) { throw 'Check JAVA_HOME or install JDK 25.' }
    $legacyDb = Join-Path $PSScriptRoot 'real-chats.db'
    if ($env:RAG_DB_PATH) {
        if (!(Test-Path -LiteralPath $env:RAG_DB_PATH -PathType Leaf)) {
            throw 'RAG_DB_PATH must point to an existing SQLite file. Check the path and retry.'
        }
        $db = (Get-Item -LiteralPath $env:RAG_DB_PATH).FullName
    } elseif (Test-Path -LiteralPath $legacyDb -PathType Leaf) {
        $db = $legacyDb
    } else {
        $folder = Join-Path $env:LOCALAPPDATA 'LocalChatRAG'
        [void][System.IO.Directory]::CreateDirectory($folder)
        $db = Join-Path $folder 'chats.db'
    }
    $portBusy = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() |
        Where-Object { $_.Port -eq 8080 }
    if ($portBusy) { throw 'Port 8080 is busy. Stop the existing server before launching.' }
    $ownerFile = Join-Path $PSScriptRoot '.rag-owner.local'
    if ($db -eq $legacyDb -and !$env:RAG_OWNER_NAME -and (Test-Path -LiteralPath $ownerFile)) {
        $env:RAG_OWNER_NAME = (Get-Content -LiteralPath $ownerFile -Encoding UTF8 -TotalCount 1)
    }
    $native = '--enable-native-access=ALL-UNNAMED'
    Write-Host 'Starting local server. Keep this window open until you close the desktop app.'
    $backend = Start-Process -FilePath $java -WindowStyle Hidden -PassThru -WorkingDirectory $PSScriptRoot -ArgumentList @(
        $native, '-cp', 'server/build/local-runtime/*', 'server.ServerAppKt', '--db', ('"' + $db + '"')
    )
    $ready = $false
    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($backend.HasExited) { throw "Server stopped with exit code $($backend.ExitCode). Check Java and the database." }
        try {
            $info = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/health' -TimeoutSec 2 -MaximumRedirection 0
            if ($info.status -eq 'ok' -and $info.dbPath -eq $db) { $ready = $true; break }
        } catch [System.Net.WebException] { }
        Start-Sleep -Milliseconds 500
    }
    if (!$ready -or $backend.HasExited) { throw 'Could not verify server health and database within 60 seconds.' }
    Write-Host 'Server ready. Opening Local Chat RAG.'
    & $java $native -cp 'desktop/build/local-runtime/*' desktop.MainKt
    if ($LASTEXITCODE -ne 0) { throw "Desktop exited with code $LASTEXITCODE." }
} finally {
    if ($backend -and !$backend.HasExited) {
        Stop-Process -InputObject $backend -ErrorAction SilentlyContinue
    }
}
