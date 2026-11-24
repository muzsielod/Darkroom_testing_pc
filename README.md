# Darkroom PC — Film Lab (v0.2.0)

A small Windows desktop companion for Darkroom on the Sony ILCE-7. It imports JPEG and supported camera RAW files, assigns film looks per photo or to the complete roll, previews the result, and exports new JPEGs without modifying the originals.

## This build follows the restored Android Priority 5 baseline

The profile catalogue and processing stage order are based on the restored Android repository state:

- Repository: [`muzsielod/Darkroom_testing`](https://github.com/muzsielod/Darkroom_testing)
- Restored baseline commit: [`91766016fb1d5f7dbbd158f02e2d70aa18179ee3`](https://github.com/muzsielod/Darkroom_testing/commit/91766016fb1d5f7dbbd158f02e2d70aa18179ee3)
- Baseline tree: `0783b7345bcce7cbf6f88a6c56596d00584512a4`

The PC catalogue contains the same 30 built-in film stocks: 18 colour, 8 conventional black-and-white, and 4 spectral profiles. The four spectral profile parameters have been restored to the Priority 5 settings, including their contrast, highlight rolloff, grain and halation values. They are not the later spectral-fast-path neutral/off settings.

The renderer follows the Priority 5 `FilmLook` ordering:

1. Half-resolution joint-bilateral chroma reduction/filtering when the stock's Detail setting calls for it.
2. RGB-derived spectral transform for the four IR/full-spectrum stocks.
3. Profile channel mixing.
4. Film-specific colour or panchromatic response and tone/saturation curves.
5. Detail sharpening, where enabled by the stock default.
6. Shadow/highlight controls.
7. Highlight-keyed halation in linear light.
8. Deterministic, density-aware three-scale grain.

The PC implementation is a Python/NumPy translation of the Android processing math and stage order, not a byte-for-byte port of Android's complete bitmap, resampling, RAW-decoding, metadata or JPEG-encoding stack. In particular:

- JPEG/TIFF raster decoding and JPEG export use Pillow; Android uses Android bitmap decode and its JPEG writer.
- Sony ARW and other RAW files use LibRaw through `rawpy`, then enter the film renderer as an 8-bit sRGB RGB image. RAW demosaicing and white balance therefore differ from the camera's finished JPEG.
- The halation preview is downsampled with Pillow's BOX filter; Android uses its bitmap decoder with a power-of-two sample size.
- PC grain is seeded using the same Java `String.hashCode()` convention and the Android `DRKxxxxx.JPG` output-name rule for the normal non-collision filename case. If Android chooses a different numbered filename because an output already exists, the grain seed will differ.

These differences mean that results should be visually close in the film-processing stages, but are not guaranteed to be pixel-identical to the camera output. The four spectral profiles remain simulations inferred from visible RGB; they cannot recover physical NIR data that is absent from a normal JPEG.

## Features

- JPEG, PNG, TIFF, BMP and WebP import.
- Sony ARW and common RAW formats through LibRaw/`rawpy`.
- Per-photo film assignment and one-action assignment to all imported photos.
- Before/after preview.
- All 30 Android film stocks, including Full Spectrum, IR 550–665 nm, IR 720 nm and IR 830–850 nm.
- Batch export to a folder of your choice.
- JPEG quality defaults to 92, matching the Android writer's configured quality.
- Original files are never overwritten. Existing output names are also preserved; the app chooses a fresh filename.
- Export resolution defaults to **50% of source pixel count** (the Android default); full/native resolution is also available. Half-pixel-count mode scales each dimension by approximately `1/sqrt(2)`, preserving aspect ratio. For example, a 4000×6000 source becomes 2828×4243 (about 12 MP rather than 6 MP).

## Run on Windows 10/11

1. Install 64-bit Python 3.11.
2. Extract this project to a normal writable folder.
3. Double-click `run_windows.bat`.
4. The first launch creates a local virtual environment, installs the required packages, and starts the app.

You can also run it from PowerShell in the project folder:

```powershell
py -3.11 -m venv .venv
.venv\\Scripts\\Activate.ps1
python -m pip install --upgrade pip
python -m pip install -r requirements.txt
python main.py
```

`rawpy` includes LibRaw support for RAW decoding. If a particular RAW format is unsupported by the LibRaw version bundled with your Python wheel, the app shows the decoding error rather than silently substituting a JPEG.

## Build a standalone Windows application

A GitHub Actions workflow is included at `.github/workflows/windows-build.yml`. On Windows it runs the tests, packages the Tkinter application with PyInstaller, and uploads `DarkroomPC-Windows-x64.zip` as a workflow artifact.

To build locally on Windows:

```powershell
py -3.11 -m venv .venv
.venv\\Scripts\\Activate.ps1
python -m pip install -r requirements-dev.txt
python -m pytest -q
python -m PyInstaller --noconfirm --clean DarkroomPC.spec
```

The folder-based executable will be in `dist/DarkroomPC/`. Keep the whole folder together when moving or launching the app; it contains the Python runtime and native RAW decoder dependencies.

## Tests and known verification limits

Run the local synthetic/unit tests with:

```powershell
python -m pytest -q
```

The tests cover all 30 profile entries, spectral defaults, neutral B&W output, IR 830–850 nm monochrome output, flat-colour preservation in the chroma filter, non-blocky gradient processing, the Android half-pixel-count dimensions, deterministic grain, and source-file preservation on export.

This development environment does not have `rawpy` installed and no real Sony ARW test file was supplied. The RAW decoding path is included but still needs a real A7 ARW test on Windows. A Windows `.exe` build also needs to be run by the included Windows workflow or on a Windows machine; this Linux environment can run the Python tests but cannot validate the Windows executable.

## Repository publishing

`PUBLISH_TO_GITHUB.bat` uses GitHub CLI to create the private repository `muzsielod/Darkroom_testing_pc` and push this folder. Run it only after installing Git for Windows and GitHub CLI and authenticating with `gh auth login`.

## Licence

This project retains the GNU GPL-2.0-or-later licence used by the Android Darkroom codebase. See [`LICENSE`](LICENSE).
