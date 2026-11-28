param(
    [Parameter(Mandatory=$true)][string]$Jdk,
    [Parameter(Mandatory=$true)][string]$DecoderZip,
    [Parameter(Mandatory=$true)][string]$DcrawSourceZip,
    [Parameter(Mandatory=$true)][string]$JpegSourceZip,
    [Parameter(Mandatory=$true)][string]$Output,
    [string]$RawSample
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot 'check-shared-film.ps1')
$javac = Join-Path $Jdk 'bin\javac.exe'
$java = Join-Path $Jdk 'bin\java.exe'
$jar = Join-Path $Jdk 'bin\jar.exe'
$jpackage = Join-Path $Jdk 'bin\jpackage.exe'
foreach ($file in @($javac, $java, $jar, $jpackage, $DecoderZip, $DcrawSourceZip, $JpegSourceZip)) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing required file: $file" }
}
if ((Get-FileHash -LiteralPath $DecoderZip -Algorithm SHA256).Hash -ne '25400A47649B5CD1305B959FBF40CD98BDD2CAE051124BBE3E8E46A891A2994B') {
    throw 'Unexpected dcraw release archive SHA-256'
}
if ((Get-FileHash -LiteralPath $DcrawSourceZip -Algorithm SHA256).Hash -ne '1A64609C163EA1812C00B8228F9437EB7DD92FC1D1D001793F23B9845FAC3137') {
    throw 'Unexpected dcraw source archive SHA-256'
}
if ((Get-FileHash -LiteralPath $JpegSourceZip -Algorithm SHA256).Hash -ne '8CCB5C9241E33DD0DBB6D6DB6E883ECD849070DFABF57AE1CC451DF938C266CD') {
    throw 'Unexpected libjpeg-turbo source archive SHA-256'
}
if (Test-Path -LiteralPath $Output) { throw "Output path already exists: $Output" }
$Output = [System.IO.Path]::GetFullPath($Output)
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
$sources = @(Get-ChildItem (Join-Path $PSScriptRoot 'src') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }) + $shared
& $javac -encoding UTF-8 -cp $flatlafJar -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed' }
$icon = Join-Path $Output 'darkroom.ico'
$iconSource = Join-Path $PSScriptRoot 'resources\camera-icon.png'
if ((Get-FileHash -LiteralPath $iconSource -Algorithm SHA256).Hash -ne 'F5D50ED3CC93D1AFF16A9403E8FF144A227CE51D5EC709EFA2BD9E5FC99B5E1C') {
    throw 'The application icon differs from the approved camera artwork'
}
Copy-Item -LiteralPath $iconSource -Destination (Join-Path $classes 'camera-icon.png')
& $java '-Djava.awt.headless=true' -cp $classes org.darkroom.desktop.CameraIcon $iconSource $icon
if ($LASTEXITCODE -ne 0) { throw 'Icon generation failed' }
$films = Join-Path $classes 'films'
New-Item -ItemType Directory -Force $films | Out-Null
$profiles = Get-ChildItem (Join-Path $root 'app\src\main\assets\films') -Filter '*.film'
if ($profiles.Count -eq 0) { throw 'No built-in films found' }
$profiles | Copy-Item -Destination $films
$profiles.Name | Set-Content -Encoding ascii (Join-Path $films 'index.txt')
& $jar --create --file (Join-Path $input 'darkroom-desktop.jar') --main-class org.darkroom.desktop.DarkroomDesktop -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'JAR creation failed' }
Expand-Archive -LiteralPath $DecoderZip -DestinationPath $input
Copy-Item -LiteralPath $DcrawSourceZip -Destination (Join-Path $input 'dcraw-source.zip')
Copy-Item -LiteralPath $flatlafJar -Destination $input
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'vendor\flatlaf-3.8-LICENSE.txt') -Destination (Join-Path $input 'LICENSE-FlatLaf.txt')
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'vendor\flatlaf-3.8-NOTICE.txt') -Destination (Join-Path $input 'NOTICE-FlatLaf.txt')
Copy-Item -LiteralPath $JpegSourceZip -Destination (Join-Path $input 'libjpeg-turbo-source.zip')
Copy-Item -LiteralPath (Join-Path $root 'LICENSE') -Destination (Join-Path $input 'LICENSE-Darkroom.txt')
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'README.md') -Destination (Join-Path $input 'README.txt')
$src = Join-Path $Output 'darkroom-source'
$srcDesktop = Join-Path $src 'desktop'
$srcJava = Join-Path $src 'app\src\main\java\org\darkroom'
$srcAssets = Join-Path $src 'app\src\main\assets'
New-Item -ItemType Directory -Force $srcDesktop, $srcJava, $srcAssets | Out-Null
Copy-Item -Recurse (Join-Path $PSScriptRoot 'src'), (Join-Path $PSScriptRoot 'test'), (Join-Path $PSScriptRoot 'resources') -Destination $srcDesktop
Copy-Item -LiteralPath $shared -Destination $srcJava
Copy-Item -Recurse (Join-Path $root 'app\src\main\assets\films') -Destination $srcAssets
Copy-Item -LiteralPath (Join-Path $root 'LICENSE') -Destination $src
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'README.md'), (Join-Path $PSScriptRoot 'build.ps1'), (Join-Path $PSScriptRoot 'shared-film.json'), (Join-Path $PSScriptRoot 'check-shared-film.ps1'), (Join-Path $PSScriptRoot 'update-shared-film.ps1'), (Join-Path $PSScriptRoot 'test-package-icon.ps1'), (Join-Path $PSScriptRoot 'Create desktop shortcut.cmd'), (Join-Path $PSScriptRoot 'Create desktop shortcut.ps1'), (Join-Path $PSScriptRoot 'vendor\flatlaf-3.8-LICENSE.txt'), (Join-Path $PSScriptRoot 'vendor\flatlaf-3.8-NOTICE.txt') -Destination $srcDesktop
Compress-Archive -Path (Join-Path $src '*') -DestinationPath (Join-Path $input 'darkroom-source.zip')
$tests = @(Get-ChildItem (Join-Path $PSScriptRoot 'test') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& $javac -encoding UTF-8 -cp "$classes;$flatlafJar" -d $testClasses $tests
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
$testArgs = @('-Djava.awt.headless=true', '-Xmx2g', '-cp', "$classes;$flatlafJar;$testClasses", 'org.darkroom.desktop.DesktopTest')
if ($RawSample) { $testArgs += @($RawSample, (Join-Path $input 'dcraw.exe')) }
& $java $testArgs
if ($LASTEXITCODE -ne 0) { throw 'Desktop tests failed' }
& $java '-Xmx2g' -cp "$classes;$flatlafJar;$testClasses" org.darkroom.desktop.GuiTest
if ($LASTEXITCODE -ne 0) { throw 'Desktop GUI tests failed' }
& $jpackage --type app-image --name Darkroom --input $input --dest $Output --main-jar darkroom-desktop.jar `
    --main-class org.darkroom.desktop.DarkroomDesktop --icon $icon --class-path $flatlafFileName --java-options '-Ddarkroom.appdir=$APPDIR' --java-options '-Xmx2g'
if ($LASTEXITCODE -ne 0) { throw 'Packaging failed' }
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'Create desktop shortcut.cmd'), (Join-Path $PSScriptRoot 'Create desktop shortcut.ps1') -Destination (Join-Path $Output 'Darkroom')
Copy-Item -LiteralPath $icon -Destination (Join-Path $Output 'Darkroom\Darkroom-camera-f5d50ed3.ico')
& (Join-Path $PSScriptRoot 'test-package-icon.ps1') -AppDirectory (Join-Path $Output 'Darkroom')
Compress-Archive -Path (Join-Path $Output 'Darkroom') -DestinationPath (Join-Path $Output 'Darkroom-Windows.zip')
Write-Output "Ready: $Output\Darkroom-Windows.zip"
