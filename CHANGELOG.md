# Changelog

## Unreleased

- Replaced additive sRGB grain with the camera app's density-aware linear-light exposure grain, combining dominant fine emulsion texture with restrained correlated medium/coarse fields.
- Preserved per-film grain amount, size, colour and tone response, and added checks for natural midtone grain range, deterministic output and seamless strip processing.

- Replaced the Java photo browser with the Windows-native Open dialog on Windows 10+, retaining multi-select and supported JPEG/RAW filters. Users can use standard Windows thumbnail and Preview pane views.
- Bundled FlatLaf 3.8 and its Apache 2.0 license/notice; unsupported environments automatically fall back to JFileChooser.
- Added GUI checks for photo-picker multi-select and supported extensions.
- Linked Original and Film Look preview zoom and pan by default, keeping the same normalized image centre visible in both panes even when their viewport sizes differ.
- Added a **Link views** toggle to allow independent zooming and panning when needed.
- Expanded GUI coverage for bidirectional zoom and drag synchronization, unlink/relink behavior and panes with different viewport dimensions.

## 0.5.0 — 2026-11-24

- Added independent zoom controls to both Original and Film Look preview panes: Fit, 1:1, 1:2 and 1:4.
- Added drag-to-pan for enlarged previews, with bounded movement so the image cannot be lost outside the preview area.
- Kept the photo table-first layout and optional preview workspace unchanged.
- Added GUI tests for zoom mode selection on both panes and exact display scale at 1:1, 1:2 and 1:4.

## 0.4.0 — 2026-11-24

- Added an optional, resizable preview workspace to the existing Windows desktop layout. The table-first view remains the default and is available at any time with Show/Hide preview.
- Added stacked Original and Film Look preview panels with image-fit scaling and adaptive rendering on window resize.
- Added asynchronous preview decoding/rendering for JPEG and supported RAW inputs; changing the selected image, film profile, custom film settings or per-photo auto white balance refreshes the preview.
- Preview rendering uses the same `FilmLook` engine and selected per-photo settings as export, with a 1400 px maximum preview edge to limit memory use and keep UI interaction responsive.
- Added automated preview-engine tests and GUI toggle coverage.


## 0.3.0 — 2026-11-24

- Repackaged as a portable Windows application with an included Java 17 runtime; no Python or separately installed Java is required on the target PC.
- Updated the catalogue to the restored Priority 5 profile snapshot: 30 profiles (18 colour, 8 conventional black-and-white, 4 spectral/IR).
- Added spectral material estimation, film-specific hue response, panchromatic monochrome sensitivity and stock tone-toe/shoulder handling to the desktop renderer.
- Removed the coarse grain contribution. Output uses fine pixel noise plus one bounded medium lattice only; the medium lattice is capped at 12 px and weighted below fine grain.
- Preserved JPEG/RAW import, batch assignment, custom film folders, EXIF orientation/metadata handling and source-preserving output.
