# Darkroom for Windows

Portable Windows x64 film-development application for Sony A7 (ILCE-7) JPEG and supported RAW files.

**No Python or separately installed Java runtime is required on the target PC.** The release package contains a Java 17 runtime and the `dcraw.exe` RAW decoder. Extract the release ZIP and launch `Darkroom\Darkroom.exe`.

## Current desktop build: 0.5.0

- Uses the restored Android Priority 5 profile snapshot from [`Darkroom_testing`](https://github.com/muzsielod/Darkroom_testing), baseline commit `91766016fb1d5f7dbbd158f02e2d70aa18179ee3`.
- Includes 30 profiles: 18 colour, 8 conventional black-and-white and 4 spectral/IR.
- Imports JPEG plus Sony ARW, DNG, NEF, CR2 and RAF (RAW support depends on the bundled dcraw build).
- Opens photos with the Windows-native Explorer file picker on Windows 10+, including multi-select and Windows thumbnail/Preview pane views. Unsupported environments fall back to the Swing chooser.
- Assigns film individually or globally to the current photo queue.
- Adds an optional, resizable preview workspace: Original on top, Film Look below. The original table-first layout remains available with a Show/Hide preview toggle.
- Refreshes previews asynchronously when the selected photo, film, settings or auto white balance changes. Preview and export use the same `FilmLook` engine; previews are downscaled to a maximum 1400 px long edge for responsiveness.
- Original and Film Look previews have linked **Fit**, **1:1**, **1:2** and **1:4** zoom by default. Zooming or dragging either pane synchronizes the image centre in both panes so the same photo detail stays under inspection, even when the panes have different sizes. Turn off **Link views** to inspect independently. 1:1 means one display pixel per pixel of the rendered preview; the preview itself is capped at 1400 px on its long edge.
- Supports per-film settings, custom profile folders, EXIF orientation handling and source-preserving JPEG export.
- Uses subtle density-aware film grain: fine emulsion texture with one restrained medium field. The broad coarse-grain layer is removed, and grain is applied as a linear-light exposure variation rather than additive sRGB noise.

Windows photo thumbnails use the Windows shell's installed thumbnail handlers. JPEG thumbnails are normally available by default; RAW thumbnail previews depend on a compatible Windows RAW image extension/codec. This does not affect Darkroom's own RAW decoding and development.

The spectral profiles are RGB-derived simulations from the rendered input. They cannot reconstruct physical NIR data absent from a normal JPEG. RAW files are demosaiced to 8-bit sRGB before film processing; output is therefore not promised to be pixel-identical to the camera pipeline.

## Run the portable app

1. Download `Darkroom-Windows.zip` from the repository's Actions build artifact or Releases page.
2. Extract the complete folder.
3. Run `Darkroom\Darkroom.exe`.

Do not move `Darkroom.exe` away from its `runtime` and `app` folders. The bundled Java runtime is required by the launcher.

## Build from source on Windows

Requirements for developers only:

- Windows x64
- JDK 17 (including `javac`, `jar` and `jpackage`)
- PowerShell 7 or Windows PowerShell 5.1

Run from the repository root:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-17'
.\desktop\build-github.ps1 -Output .\artifacts
```

The script verifies the pinned shared profile snapshot and bundled decoder/source archives, compiles the desktop application, runs the Java test suite, creates a self-contained `jpackage` app image and writes `artifacts\Darkroom-Windows.zip`.

## Tests

The automated test suite covers profile loading and overrides, all 30 built-in profiles, spectral parsing and IR monochrome output, per-file JPEG export, metadata/orientation, input preservation, deterministic rendering, fine/medium grain range and seamless strip rendering, and JPEG preview rendering. The Swing GUI test also exercises opening and closing the preview workspace, linked zoom and pan in both directions, independent viewing when unlinked, all three pixel-ratio presets, Fit mode and display-scale math. A real Sony ARW sample can optionally be supplied to the local build script for additional decoder tests; the CI build does not contain a private camera sample.

## Licence

Darkroom is GPL-2.0-or-later. Decoder and JPEG library source archives and notices are included under `desktop/vendor`. The bundled Java runtime carries its own legal notices.

## Disclaimer

**Development and test status.** Darkroom for Windows in this repository is a development/testing build. Its current version, profile snapshot, bundled Java runtime, RAW decoder, and Windows integration may change between commits. Test-suite coverage does not guarantee correct rendering or reliable operation with every Windows PC, camera, RAW variant, or image file.

**File and device safety.** Always retain backups and test with copies before processing important photographs or large batches. Confirm the selected input and output folders, inspect the exported images and metadata, and do not assume that a RAW file supported by another tool will decode identically here. Stop testing if the application behaves unexpectedly or consumes excessive system resources.

**No warranty or liability.** This software is provided “AS IS”, without warranties or guarantees of any kind. To the fullest extent permitted by applicable law, the author and contributors disclaim responsibility and liability for loss or damage arising from installation, use, testing, misuse, failure, or inability to operate, including damage to computers, storage devices, source photographs, exported files, metadata, or other products. Nothing in this notice excludes liability that cannot lawfully be excluded.

**Reuse and licensing.** This repository's existing `LICENSE` remains in force. Reuse, modification, and redistribution must comply with it and all third-party licenses and notices, including bundled Java, RAW-decoder, and JPEG-library material. Preserve required notices and check the bundled legal files before redistributing an application package.
