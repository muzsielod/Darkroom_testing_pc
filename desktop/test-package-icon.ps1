param([Parameter(Mandatory=$true)][string]$AppDirectory)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$exe = Join-Path $AppDirectory 'Darkroom.exe'
$iconPath = Join-Path $AppDirectory 'Darkroom-camera-f5d50ed3.ico'
$expected = New-Object System.Drawing.Icon($iconPath, 32, 32)
$actual = [System.Drawing.Icon]::ExtractAssociatedIcon($exe)
if ($null -eq $actual) { throw 'Packaged executable has no associated icon' }
$expectedBitmap = $expected.ToBitmap()
$actualBitmap = $actual.ToBitmap()
try {
    if ($expectedBitmap.Width -ne $actualBitmap.Width -or $expectedBitmap.Height -ne $actualBitmap.Height) {
        throw 'Packaged executable icon has unexpected dimensions'
    }
    $background = $expectedBitmap.GetPixel(0, 0)
    $camera = $expectedBitmap.GetPixel(8, 14)
    if ($background.R -gt 20 -or $background.G -gt 20 -or $background.B -gt 20 -or
        $camera.R -lt 100 -or $camera.R -le ($camera.G * 2) -or $camera.R -le ($camera.B * 2)) {
        throw 'Packaged icon does not show the red camera on a black background'
    }
    for ($y = 0; $y -lt $expectedBitmap.Height; $y++) {
        for ($x = 0; $x -lt $expectedBitmap.Width; $x++) {
            if ($expectedBitmap.GetPixel($x, $y).ToArgb() -ne $actualBitmap.GetPixel($x, $y).ToArgb()) {
                throw 'Packaged executable icon differs from the camera icon'
            }
        }
    }
} finally {
    $expectedBitmap.Dispose()
    $actualBitmap.Dispose()
    $expected.Dispose()
    $actual.Dispose()
}
$shortcutPath = Join-Path $AppDirectory ("icon-test-" + [Guid]::NewGuid().ToString('N') + '.lnk')
try {
    & (Join-Path $AppDirectory 'Create desktop shortcut.ps1') -ShortcutPath $shortcutPath -NoPause
    $shortcut = (New-Object -ComObject WScript.Shell).CreateShortcut($shortcutPath)
    if ($shortcut.TargetPath -ne $exe -or $shortcut.IconLocation -ne "$iconPath,0") {
        throw 'Packaged shortcut does not point to the application and camera icon'
    }
} finally {
    if (Test-Path -LiteralPath $shortcutPath) { Remove-Item -LiteralPath $shortcutPath }
}
Write-Output 'Packaged executable and shortcut icons verified.'
