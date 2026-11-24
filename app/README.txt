Darkroom for Windows — Standalone desktop build

This portable Windows x64 app includes its own Java 17 runtime and RAW decoder.
You do NOT need Python or Java installed on the PC.

USE
1. Extract the complete Darkroom-Windows folder.
2. Open Darkroom\Darkroom.exe.
3. Add JPEG or supported RAW photos (drag-and-drop or Add photos).
4. Choose a film for each photo, or select a film and click Apply to all.
5. Choose an existing output folder and click Develop.

The built-in catalogue contains 30 film looks: 18 colour, 8 conventional B&W,
and 4 spectral/IR looks. The spectral looks are RGB-derived simulations and
cannot recover physical NIR information absent from a normal JPEG.

GRAIN
Only fine and medium grain are used. There is no coarse grain layer. The medium
lattice is bounded to 12 pixels and has lower weight than the fine texture, to
avoid broad, blocky grain patches.

The app exports full-resolution JPEGs and never overwrites source photos or
existing output files. Auto white balance is optional. Film settings can be
adjusted for selected photos. The app also supports custom .film profile folders.

RAW
Bundled dcraw supports Sony A7 ARW and many older RAW encodings. Extensions in
this build: ARW, DNG, NEF, CR2 and RAF. Newer formats are not guaranteed.
RAW is demosaiced to 8-bit sRGB before film processing and may differ from the
camera JPEG.

See app\darkroom-source.zip for source, tests, profiles and build scripts.
See app\LICENSE-Darkroom.txt and the bundled third-party source archives for
licensing information.
