# Darkroom for Windows — Standalone desktop build

This is a portable Windows x64 application for Sony A7 (ILCE-7) JPEG and supported RAW files. It uses a bundled Java 17 runtime and the bundled `dcraw.exe` decoder. **The user does not need Python or Java installed.** Extract the release folder and run `Darkroom\Darkroom.exe`.

The built-in catalogue contains the 30 restored Priority 5 profiles from `muzsielod/Darkroom_testing` at baseline commit `91766016fb1d5f7dbbd158f02e2d70aa18179ee3`: 18 colour, 8 conventional black-and-white and 4 spectral/IR looks. The IR looks are RGB-derived simulations from the rendered input; they cannot reconstruct physical NIR information absent from a normal JPEG.

## Grain

The desktop renderer uses **fine emulsion noise plus one restrained medium field**. The broad coarse-grain layer has been removed because it created visible patches at full-resolution export, especially on skin. Grain remains density-aware and is applied as an exposure variation in linear light rather than by adding the same sRGB value to every channel. Film-specific colour and tone rendering are unchanged. CineStill 800T now uses a finer, lower-strength grain setting by default.

## Use

1. Extract the complete `Darkroom-Windows` folder.
2. Open `Darkroom\Darkroom.exe`.
3. Add JPEG or supported RAW photos by drag-and-drop or **Add photos**.
4. Choose photos from the Windows-native Open dialog (Windows 10+) or drag them into the app. The dialog supports multi-select and the usual Windows thumbnail/Preview pane views; Windows RAW thumbnail support depends on installed codecs.
5. Choose a film for each row, or select a film and click **Apply to all**.
6. Choose an existing output folder and click **Develop**.

Existing files are never overwritten. A numbered suffix is added when an output name already exists. Select one or more photos using the same film and click **Film settings** to adjust highlight tone, shadow tone, grain, detail, halation, contrast, saturation and highlight rolloff. Settings are held for the current queue only.

**Auto white balance for all** applies to the current queue and photos added later. A per-photo checkbox can override it. Auto white balance starts off at each launch. For RAW files, the decoder uses the sensor data; for JPEG files, the app estimates a cast from the rendered image. This estimate can be wrong in strongly coloured scenes.

## Photo selection

On Windows 10 and newer, **Add photos** opens the native Windows file picker through FlatLaf's SystemFileChooser. It supports multiple selection and the standard Explorer thumbnail and Preview pane views. Use the dialog's view controls to switch to large thumbnails or enable the Preview pane. JPEG thumbnails are normally available through Windows; RAW thumbnails depend on a compatible Windows RAW image extension/codec. Darkroom's own RAW decoder is independent of those Windows thumbnail codecs.

The native picker is bundled with FlatLaf 3.8 (Apache License 2.0). Unsupported environments fall back to the standard Swing chooser.

## Preview

The optional preview workspace shows the original photograph above the selected film rendering. **Link views** is enabled by default: zoom presets (Fit, 1:1, 1:2 and 1:4) and drag-to-pan are synchronized in both directions, keeping the same image centre visible in each pane. Turn off **Link views** to inspect the two previews independently.

## RAW support

The bundled dcraw decoder supports Sony A7 ARW and many older RAW encodings. The supported extensions in this build are ARW, DNG, NEF, CR2 and RAF. Newer RAW encodings (including some CR3 files) are not guaranteed. RAW is demosaiced to 8-bit sRGB before the film rendering stage; the result can differ from the camera JPEG. RAW failures are reported per file and do not stop the rest of the batch.

## Output and limitations

The desktop app exports full-resolution JPEGs. It preserves selected capture/GPS EXIF fields for JPEG inputs, normalizes orientation and writes film settings to metadata. It does not copy all camera-specific EXIF, thumbnails or RAW metadata. JPEG decoding, RAW demosaicing, white balance and JPEG encoding differ from the camera pipeline, so output is not promised to be pixel-identical to the camera.

The desktop engine is a standalone Java implementation adapted from the camera film-processing stages and profile format. It includes spectral classification, channel mixing, film-specific hue response, monochrome sensitivity, detail, tone curves, halation and density-aware multi-scale grain. It is not a byte-for-byte port of Android bitmap decoding or JPEG encoding.

## Build and tests

The release folder already contains `Darkroom.exe`, the Java 17 runtime, the compiled application and `dcraw.exe`. No local runtime setup is needed to run it.

For source rebuilds, use Windows x64 JDK 17 and the pinned decoder/source archives described in `build.ps1`. Run `desktop\build.ps1` with the required paths; it verifies the local source/profile snapshot, compiles the app, runs the Java test suite and produces a portable app image and ZIP. The source archive bundled with the release includes the full application source, tests, profiles and license texts.

The test suite checks all 30 profiles, spectral parsing and monochrome output, per-file JPEG export, EXIF orientation, metadata writing, RAW decoder errors, GUI interactions, fine/medium grain bounds, deterministic output and seamless strip continuity. A real Sony ARW sample is optional for the additional RAW test.

## Licences

Darkroom is GPL-2.0-or-later; source and licence are included. The bundled dcraw build and source are also included with notices. The bundled Java runtime contains its own legal notices.
