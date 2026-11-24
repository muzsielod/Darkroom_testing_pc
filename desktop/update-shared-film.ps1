param(
    [Parameter(Mandatory=$true)][string]$Commit
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if ($Commit -cnotmatch '^[0-9a-f]{40}$') { throw 'Specify a full lowercase 40-character commit ID' }
& (Join-Path $PSScriptRoot 'check-shared-film.ps1')
& git -C $root cat-file -e "$Commit^{commit}"
if ($LASTEXITCODE -ne 0) { throw 'Commit not found; fetch the camera repository first' }
$temp = Join-Path ([IO.Path]::GetTempPath()) ("darkroom-shared-" + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $temp | Out-Null
try {
    $archive = Join-Path $temp 'source.tar'
    $paths = @('app/src/main/java/org/darkroom/FilmLook.java', 'app/src/main/java/org/darkroom/FilmStock.java',
        'app/src/main/java/org/darkroom/DevelopSettings.java', 'app/src/main/java/org/darkroom/JpegExif.java',
        'app/src/main/assets/films')
    & git -C $root archive --format=tar "--output=$archive" $Commit -- $paths
    if ($LASTEXITCODE -ne 0) { throw 'Could not archive shared sources from the specified commit' }
    & tar.exe -xf $archive -C $temp
    if ($LASTEXITCODE -ne 0) { throw 'Could not extract shared sources' }
    $parser = Join-Path $temp 'app\src\main\java\org\darkroom\FilmStock.java'
    $parserText = [IO.File]::ReadAllText($parser)
    if ($parserText -match '(?m)^\s*import\s+android\.' -or $parserText -notmatch '\bstatic\s+FilmStock\s+read\s*\(') {
        throw 'This commit does not contain the Android-independent FilmStock.read parser'
    }
    $profiles = @(Get-ChildItem (Join-Path $temp 'app\src\main\assets\films') -Filter '*.film' -File)
    if ($profiles.Count -eq 0) { throw 'The selected commit has no film profiles' }
    $files = @($paths[0..3]) + @($profiles | ForEach-Object { "app/src/main/assets/films/$($_.Name)" })
    $entries = @()
    foreach ($path in $files) {
        $source = Join-Path $temp $path.Replace('/', '\')
        $text = [IO.File]::ReadAllText($source).Replace("`r`n", "`n")
        $sha = [Security.Cryptography.SHA256]::Create()
        try { $hash = ([BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($text)))).Replace('-', '').ToLowerInvariant() }
        finally { $sha.Dispose() }
        $entries += [ordered]@{ path = $path; sha256 = $hash }
    }
    $old = Get-Content -Raw (Join-Path $PSScriptRoot 'shared-film.json') | ConvertFrom-Json
    foreach ($entry in $old.files) {
        if ($entry.path -like 'app/src/main/assets/films/*.film' -and $files -notcontains $entry.path) {
            Remove-Item -LiteralPath (Join-Path $root $entry.path.Replace('/', '\'))
        }
    }
    foreach ($path in $files) {
        Copy-Item -LiteralPath (Join-Path $temp $path.Replace('/', '\')) -Destination (Join-Path $root $path.Replace('/', '\')) -Force
    }
    $manifest = [ordered]@{ sourceCommit = $Commit; files = $entries } | ConvertTo-Json -Depth 4
    [IO.File]::WriteAllText((Join-Path $PSScriptRoot 'shared-film.json'), $manifest + "`n", (New-Object Text.UTF8Encoding($false)))
    & (Join-Path $PSScriptRoot 'check-shared-film.ps1')
    Write-Output 'Review the complete diff and test both applications before committing.'
}
finally {
    Remove-Item -LiteralPath $temp -Recurse -Force
}
