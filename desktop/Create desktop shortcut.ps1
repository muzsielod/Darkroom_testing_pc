param([string]$ShortcutPath, [switch]$NoPause)
$ErrorActionPreference = 'Stop'
$executable = Join-Path $PSScriptRoot 'Darkroom.exe'
$icon = Join-Path $PSScriptRoot 'Darkroom-camera-f5d50ed3.ico'
if (-not (Test-Path -LiteralPath $executable -PathType Leaf)) {
    throw "Darkroom.exe not found next to this script. Extract the complete ZIP first."
}
if (-not (Test-Path -LiteralPath $icon -PathType Leaf)) {
    throw "Darkroom camera icon not found next to this script. Extract the complete ZIP first."
}
if (-not $ShortcutPath) {
    $desktop = [Environment]::GetFolderPath('DesktopDirectory')
    $ShortcutPath = Join-Path $desktop 'Darkroom.lnk'
}
if (Test-Path -LiteralPath $shortcutPath) {
    $answer = Read-Host "A Darkroom shortcut already exists on your desktop. Replace it? (y/n)"
    if ($answer -notmatch '^(y|yes)$') { Write-Output 'No shortcut changed.'; exit 0 }
}
$shell = New-Object -ComObject WScript.Shell
$shortcut = $shell.CreateShortcut($shortcutPath)
$shortcut.TargetPath = $executable
$shortcut.WorkingDirectory = $PSScriptRoot
$shortcut.IconLocation = "$icon,0"
$shortcut.Description = 'Darkroom film processor'
$shortcut.Save()
Write-Output "Created $shortcutPath. Right-click it to pin Darkroom to Start or the taskbar."
if (-not $NoPause) { Read-Host 'Press Enter to close' }
