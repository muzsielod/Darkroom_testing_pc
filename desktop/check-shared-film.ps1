$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$manifest = Get-Content -Raw (Join-Path $PSScriptRoot 'shared-film.json') | ConvertFrom-Json
if ($manifest.sourceCommit -notmatch '^[0-9a-f]{40}$') { throw 'Invalid shared film source commit' }
$java = @('FilmLook.java', 'FilmStock.java', 'DevelopSettings.java', 'JpegExif.java') | ForEach-Object {
    "app/src/main/java/org/darkroom/$_"
}
$films = @(Get-ChildItem (Join-Path $root 'app\src\main\assets\films') -Filter '*.film' -File | ForEach-Object {
    "app/src/main/assets/films/$($_.Name)"
})
$expected = @($java) + $films
$listed = @($manifest.files | ForEach-Object { $_.path })
if ($films.Count -eq 0 -or $listed.Count -ne $expected.Count -or
    @(Compare-Object $expected $listed).Count -ne 0 -or
    @($listed | Select-Object -Unique).Count -ne $listed.Count) {
    throw 'Shared film manifest does not match the source and profile file set'
}
foreach ($entry in $manifest.files) {
    $path = Join-Path $root $entry.path.Replace('/', '\')
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing shared film file: $($entry.path)" }
    $text = [IO.File]::ReadAllText($path).Replace("`r`n", "`n")
    $sha = [Security.Cryptography.SHA256]::Create()
    try { $hash = ([BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($text)))).Replace('-', '').ToLowerInvariant() }
    finally { $sha.Dispose() }
    if ($hash -ne $entry.sha256) { throw "Shared film file differs from pinned manifest: $($entry.path)" }
}
Write-Output "Shared film snapshot verified: $($manifest.sourceCommit)"
