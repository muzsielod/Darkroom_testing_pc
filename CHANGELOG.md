# Changelog

## v0.2.0 — Priority 5 renderer alignment

- Rebased the PC film catalogue on the restored Android Priority 5 baseline (`91766016fb1d5f7dbbd158f02e2d70aa18179ee3`).
- Restored all four spectral profile defaults, including contrast, rolloff, grain and halation.
- Replaced the previous partial PC renderer with the full Priority 5 stage sequence: chroma denoise, spectral transform, profile channel mixing, stock colour/B&W response, detail, tone, halation and density grain.
- Ported the Android integer HSV hue response rather than using OpenCV HSV conversion.
- Reconstructed chroma using Android's Q8 interpolation maps; corrected the prior extra-shift error in that reconstruction.
- Matched the Android output-name-derived deterministic grain seed for the normal non-collision output name.
- Defaulted export to 50% of source pixel count, with a full-resolution option.
- Matched the camera's JPEG quality setting (92), added EXIF orientation normalisation, and retained source-file protection.
- Removed the unnecessary OpenCV dependency.
- Expanded the synthetic test suite to 15 tests.

## v0.1.0

Initial PC prototype: JPEG/RAW import, 30 film names, per-image/global selection, basic preview and JPEG export. Its renderer was incomplete relative to the Android processing pipeline; use v0.2.0 instead.
