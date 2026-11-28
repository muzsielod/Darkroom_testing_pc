param(
    [Parameter(Mandatory = $true)][string]$Output
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot 'check-shared-film.ps1')

$jdk = $env:JAVA_HOME
if ([string]::IsNullOrWhiteSpace($jdk)) { throw 'Set JAVA_HOME to a Windows x64 JDK 17 installation.' }
$javac = Join-Path $jdk 'bin\javac.exe'
$java = Join-Path $jdk 'bin\java.exe'
$jar = Join-Path $jdk 'bin\jar.exe'
$jpackage = Join-Path $jdk 'bin\jpackage.exe'
foreach ($file in @($javac, $java, $jar, $jpackage)) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing JDK tool: $file" }
}

$vendor = Join-Path $PSScriptRoot 'vendor'
$dcraw = Join-Path $vendor 'dcraw.exe'
$jpegDll = Join-Path $vendor 'libjpeg-62.dll'
$dcrawSource = Join-Path $vendor 'dcraw-source.zip'
$jpegSource = Join-Path $vendor 'libjpeg-turbo-source.zip'
$expected = @{
    'dcraw.exe' = '865164a74162652bd29a729fae7918d8a7df60cf1b23a5dee182448ae0301c25'
    'libjpeg-62.dll' = '9f23096753a03754ad7b378032e65aaed746bfb3d91b3543f2129199f28433a0'
    'dcraw-source.zip' = '1a64609c163ea1812c00b8228f9437eb7dd92fc1d1d001793f23b9845fac3137'
    'libjpeg-turbo-source.zip' = '8ccb5c9241e33dd0dbb6d6db6e883ecd849070dfabf57ae1cc451df938c266cd'
}
foreach ($entry in $expected.GetEnumerator()) {
    $path = Join-Path $vendor $entry.Key
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing bundled dependency: $path" }
    $actual = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $entry.Value) { throw "SHA-256 mismatch for $($entry.Key)" }
}

$Output = [IO.Path]::GetFullPath($Output)
if (Test-Path -LiteralPath $Output) { Remove-Item -LiteralPath $Output -Recurse -Force }
$flatlafVersion = '3.8'
$flatlafFileName = "flatlaf-$flatlafVersion.jar"
$flatlafJar = Join-Path $Output $flatlafFileName
New-Item -ItemType Directory -Force $Output | Out-Null
$flatlafUrls = @(
    "https://repo.maven.apache.org/maven2/com/formdev/flatlaf/$flatlafVersion/$flatlafFileName",
    "https://repo1.maven.org/maven2/com/formdev/flatlaf/$flatlafVersion/$flatlafFileName"
)
$flatlafDownloaded = $false
foreach ($uri in $flatlafUrls) {
    try {
        Invoke-WebRequest -UseBasicParsing -Uri $uri -OutFile $flatlafJar -ErrorAction Stop
        $flatlafDownloaded = $true
        break
    } catch {
        if (Test-Path -LiteralPath $flatlafJar) { Remove-Item -LiteralPath $flatlafJar -Force }
    }
}
if (-not $flatlafDownloaded) { throw "Could not download FlatLaf $flatlafVersion from Maven Central." }
$flatlafEntries = & $jar --list --file $flatlafJar
if ($LASTEXITCODE -ne 0 -or
    ($flatlafEntries -notcontains 'com/formdev/flatlaf/util/SystemFileChooser.class') -or
    ($flatlafEntries -notcontains 'com/formdev/flatlaf/ui/FlatNativeWindowsLibrary.class')) {
    throw "FlatLaf $flatlafVersion JAR is invalid or does not contain the native Windows file chooser."
}

$classes = Join-Path $Output 'classes'
$input = Join-Path $Output 'input'
$testClasses = Join-Path $Output 'test-classes'
New-Item -ItemType Directory -Force $classes, $input, $testClasses | Out-Null

$shared = @('FilmStock.java', 'FilmLook.java', 'DevelopSettings.java', 'JpegExif.java') | ForEach-Object {
    Join-Path $root "app\src\main\java\org\darkroom\$_"
}
$desktopSources = @(Get-ChildItem (Join-Path $PSScriptRoot 'src') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& $javac -encoding UTF-8 -cp $flatlafJar -d $classes ($desktopSources + $shared)
if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed' }

$iconSource = Join-Path $PSScriptRoot 'resources\camera-icon.png'
$expectedIcon = 'f5d50ed3cc93d1aff16a9403e8ff144a227ce51d5ec709efa2bd9e5fc99b5e1c'
if ((Get-FileHash -LiteralPath $iconSource -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expectedIcon) {
    throw 'The application icon differs from the approved camera artwork.'
}
Copy-Item -LiteralPath $iconSource -Destination (Join-Path $classes 'camera-icon.png')
$icon = Join-Path $Output 'darkroom.ico'
& $java '-Djava.awt.headless=true' -cp $classes org.darkroom.desktop.CameraIcon $iconSource $icon
if ($LASTEXITCODE -ne 0) { throw 'Icon generation failed' }

$films = Join-Path $classes 'films'
New-Item -ItemType Directory -Force $films | Out-Null
$profiles = @(Get-ChildItem (Join-Path $root 'app\src\main\assets\films') -Filter '*.film' -File | Sort-Object Name)
if ($profiles.Count -ne 30) { throw "Expected 30 built-in film profiles, found $($profiles.Count)." }
$profiles | Copy-Item -Destination $films
$profiles.Name | Set-Content -Encoding ascii (Join-Path $films 'index.txt')

& $jar --create --file (Join-Path $input 'darkroom-desktop.jar') --main-class org.darkroom.desktop.DarkroomDesktop -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'JAR creation failed' }
Copy-Item -LiteralPath $dcraw, $jpegDll, $dcrawSource, $jpegSource, $flatlafJar -Destination $input
Copy-Item -LiteralPath (Join-Path $vendor 'flatlaf-3.8-LICENSE.txt') -Destination (Join-Path $input 'LICENSE-FlatLaf.txt')
Copy-Item -LiteralPath (Join-Path $vendor 'flatlaf-3.8-NOTICE.txt') -Destination (Join-Path $input 'NOTICE-FlatLaf.txt')
Copy-Item -LiteralPath (Join-Path $root 'LICENSE') -Destination (Join-Path $input 'LICENSE-Darkroom.txt')
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'README.md') -Destination (Join-Path $input 'README.txt')

# Put complete source and notices alongside the portable app for GPL compliance and diagnostics.
$source = Join-Path $Output 'darkroom-source'
New-Item -ItemType Directory -Force $source | Out-Null
foreach ($name in @('app', 'desktop', 'LICENSE', 'README.md', 'CHANGELOG.md', '.github')) {
    $from = Join-Path $root $name
    if (Test-Path -LiteralPath $from) { Copy-Item -LiteralPath $from -Destination $source -Recurse -Force }
}
Compress-Archive -Path (Join-Path $source '*') -DestinationPath (Join-Path $input 'darkroom-source.zip') -CompressionLevel Optimal

$tests = @(Get-ChildItem (Join-Path $PSScriptRoot 'test') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& $javac -encoding UTF-8 -cp "$classes;$flatlafJar" -d $testClasses $tests
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
& $java '-Djava.awt.headless=true' '-Xmx2g' -cp "$classes;$flatlafJar;$testClasses" org.darkroom.desktop.DesktopTest
if ($LASTEXITCODE -ne 0) { throw 'Desktop tests failed' }
& $java '-Xmx2g' -cp "$classes;$flatlafJar;$testClasses" org.darkroom.desktop.GuiTest
if ($LASTEXITCODE -ne 0) { throw 'Desktop GUI tests failed' }

& $jpackage --type app-image --name Darkroom --input $input --dest $Output --main-jar darkroom-desktop.jar `
    --main-class org.darkroom.desktop.DarkroomDesktop --icon $icon --class-path $flatlafFileName `
    --java-options '-Ddarkroom.appdir=$APPDIR' --java-options '-Xmx2g'
if ($LASTEXITCODE -ne 0) { throw 'jpackage failed' }

$shortcutCmd = Join-Path $PSScriptRoot 'Create desktop shortcut.cmd'
$shortcutPs1 = Join-Path $PSScriptRoot 'Create desktop shortcut.ps1'
Copy-Item -LiteralPath $shortcutCmd, $shortcutPs1 -Destination (Join-Path $Output 'Darkroom')
Copy-Item -LiteralPath $icon -Destination (Join-Path $Output 'Darkroom\Darkroom-camera-f5d50ed3.ico')
& (Join-Path $PSScriptRoot 'test-package-icon.ps1') -AppDirectory (Join-Path $Output 'Darkroom')

$archive = Join-Path $Output 'Darkroom-Windows.zip'
Compress-Archive -Path (Join-Path $Output 'Darkroom') -DestinationPath $archive -CompressionLevel Optimal
Write-Output "Portable app created: $archive"
