# PyInstaller spec for Darkroom PC (Windows folder-based build).
from PyInstaller.utils.hooks import collect_all

rawpy_datas, rawpy_binaries, rawpy_hidden = collect_all("rawpy")
numpy_datas, numpy_binaries, numpy_hidden = collect_all("numpy")

block_cipher = None

a = Analysis(
    ["main.py"],
    pathex=[],
    binaries=rawpy_binaries + numpy_binaries,
    datas=rawpy_datas + numpy_datas + [("darkroom_pc/assets/films.json", "darkroom_pc/assets")],
    hiddenimports=rawpy_hidden + numpy_hidden,
    hookspath=[],
    hooksconfig={},
    runtime_hooks=[],
    excludes=["matplotlib", "scipy", "IPython", "notebook"],
    noarchive=False,
)
pyz = PYZ(a.pure, a.zipped_data, cipher=block_cipher)
exe = EXE(
    pyz,
    a.scripts,
    [],
    exclude_binaries=True,
    name="DarkroomPC",
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=False,
    console=False,
    disable_windowed_traceback=False,
    argv_emulation=False,
    target_arch=None,
    codesign_identity=None,
    entitlements_file=None,
)
coll = COLLECT(
    exe,
    a.binaries,
    a.zipfiles,
    a.datas,
    strip=False,
    upx=False,
    upx_exclude=[],
    name="DarkroomPC",
)
