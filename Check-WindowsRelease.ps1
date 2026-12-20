param([Parameter(Mandatory=$true)][string]$AppFolder)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$root = (Get-Item -LiteralPath $AppFolder).FullName
foreach ($required in 'Local Chat RAG.exe','runtime\bin\javaw.exe','app\Local Chat RAG.cfg','LICENSE.txt') {
    if (!(Test-Path -LiteralPath (Join-Path $root $required) -PathType Leaf)) {
        throw "Missing $required. Select the folder containing Local Chat RAG.exe."
    }
}
$found = @{}
$files = @(Get-ChildItem -LiteralPath $root -File -Recurse -Force)
foreach ($file in $files) {
    $relative = $file.FullName.Substring($root.Length + 1)
    if ($relative -match '(?i)(^|\\)(\.env(\..*)?|\.rag-owner\.local|chat-model\.txt|\.git|exports?|private-data|messages)(\\|$)|\.(db|sqlite3?)(-.*)?$|\.(jsonl?|zip|log|csv|bak|pem|key|pfx|patch)$') {
        throw "Check the app folder before sharing it. Unexpected file: $relative"
    }
    if ($file.Extension -ne '.jar') { continue }
    $own = $relative -match '^(app\\desktop|server\\core|server\\server)-[0-9].*\.jar$'
    if ($own) { $found[$Matches[1]] = $true }
    $zip = [IO.Compression.ZipFile]::OpenRead($file.FullName)
    try {
        foreach ($entry in $zip.Entries) {
            $name = $entry.FullName
            if ($name -match '(^|/)(message_\d+\.json|export_report\.json|\.rag-owner\.local|\.env(\..*)?|chat-model\.txt)$|\.(db|sqlite3?)(-.*)?$' -or
                ($own -and $name -notmatch '(/$|\.class$|^META-INF/(MANIFEST\.MF|[^/]+\.kotlin_module)$|^app-icon\.png$|^db/schema\.sql$)')) {
                throw "Review the extra file inside $relative before sharing: $name"
            }
        }
    } finally { $zip.Dispose() }
}
foreach ($module in 'app\desktop','server\server','server\core') {
    if (!$found[$module]) { throw "Missing application jar for $module." }
}
Write-Host "Checked $($files.Count) files and the contents list of each jar. No flagged filenames."
