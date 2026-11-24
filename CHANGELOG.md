# Changelog

## 0.3.0 — 2026-11-24

- Repackaged as a portable Windows application with an included Java 17 runtime; no Python or separately installed Java is required on the target PC.
- Updated the catalogue to the restored Priority 5 profile snapshot: 30 profiles (18 colour, 8 conventional black-and-white, 4 spectral/IR).
- Added spectral material estimation, film-specific hue response, panchromatic monochrome sensitivity and stock tone-toe/shoulder handling to the desktop renderer.
- Removed the coarse grain contribution. Output uses fine pixel noise plus one bounded medium lattice only; the medium lattice is capped at 12 px and weighted below fine grain.
- Preserved JPEG/RAW import, batch assignment, custom film folders, EXIF orientation/metadata handling and source-preserving output.
