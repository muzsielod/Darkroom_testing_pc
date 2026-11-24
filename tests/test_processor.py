import json
from pathlib import Path

import numpy as np

from darkroom_pc.profiles import load_profiles
from darkroom_pc.processor import develop_array


def by_id(profile_id):
    return next(p for p in load_profiles() if p["id"] == profile_id)


def test_catalogue_has_30_unique_profiles_in_expected_groups():
    profiles = load_profiles()
    assert len(profiles) == 30
    assert len({p["id"] for p in profiles}) == 30
    assert sum(p["category"] == "Colour" for p in profiles) == 18
    assert sum(p["category"] == "Black & White" for p in profiles) == 8
    assert sum(p["category"] == "Spectral" for p in profiles) == 4


def test_renderer_returns_rgb_uint8_same_dimensions():
    source = np.zeros((32, 48, 3), dtype=np.uint8)
    source[..., 0] = np.arange(48, dtype=np.uint8)[None, :] * 5
    source[..., 1] = 100
    source[..., 2] = np.arange(32, dtype=np.uint8)[:, None] * 7
    result = develop_array(source, by_id("portra400"), seed=123)
    assert result.shape == source.shape
    assert result.dtype == np.uint8
    assert result.min() >= 0 and result.max() <= 255


def test_black_and_white_profiles_are_neutral():
    source = np.zeros((16, 16, 3), dtype=np.uint8)
    source[..., 0] = 180
    source[..., 1] = 90
    source[..., 2] = 25
    result = develop_array(source, by_id("trix400"), seed=42)
    assert np.array_equal(result[..., 0], result[..., 1])
    assert np.array_equal(result[..., 1], result[..., 2])


def test_ir850_output_is_monochrome():
    source = np.zeros((20, 20, 3), dtype=np.uint8)
    source[:10, :, 1] = 200
    source[10:, :, 2] = 200
    result = develop_array(source, by_id("ir850"), seed=2)
    assert np.array_equal(result[..., 0], result[..., 1])
    assert np.array_equal(result[..., 1], result[..., 2])


def test_spectral_profiles_are_different_from_identity_and_each_other():
    source = np.zeros((24, 24, 3), dtype=np.uint8)
    source[..., 0] = 80
    source[..., 1] = 150
    source[..., 2] = 90
    full = develop_array(source, by_id("fullspectrum"), seed=1)
    ir665 = develop_array(source, by_id("ir665"), seed=1)
    ir720 = develop_array(source, by_id("ir720"), seed=1)
    assert not np.array_equal(full, source)
    assert not np.array_equal(ir665, ir720)


def test_grain_is_deterministic_for_same_seed():
    source = np.full((40, 40, 3), 128, dtype=np.uint8)
    profile = by_id("trix400")
    a = develop_array(source, profile, seed=777)
    b = develop_array(source, profile, seed=777)
    assert np.array_equal(a, b)


def test_export_writes_new_jpeg_and_preserves_source(tmp_path):
    from PIL import Image
    from darkroom_pc.processor import develop_file, load_rgb

    source = tmp_path / "source.jpg"
    destination = tmp_path / "developed.jpg"
    pixels = np.full((12, 16, 3), (40, 120, 210), dtype=np.uint8)
    Image.fromarray(pixels, mode="RGB").save(source, quality=100)
    original_bytes = source.read_bytes()
    result = develop_file(source, destination, by_id("portra400"), quality=92)
    assert result == destination
    assert destination.exists()
    assert source.read_bytes() == original_bytes
    decoded, _ = load_rgb(destination)
    assert decoded.shape == pixels.shape


def test_all_builtin_profiles_render_without_error():
    source = np.zeros((18, 22, 3), dtype=np.uint8)
    source[..., 0] = 170
    source[..., 1] = 95
    source[..., 2] = 35
    for profile in load_profiles():
        result = develop_array(source, profile, seed=19)
        assert result.shape == source.shape, profile["id"]
        assert result.dtype == np.uint8, profile["id"]


def test_raw_file_reports_missing_libraw_clearly(tmp_path, monkeypatch):
    import darkroom_pc.processor as processor

    raw_path = tmp_path / "sample.arw"
    raw_path.write_bytes(b"not a real raw file")
    monkeypatch.setattr(processor, "rawpy", None)
    try:
        processor.load_rgb(raw_path)
    except RuntimeError as exc:
        assert "RAW decoding needs rawpy/LibRaw" in str(exc)
    else:
        raise AssertionError("Expected a clear missing-RAW-decoder error")


def test_spectral_profiles_match_restored_priority5_defaults():
    profiles = {p["id"]: p for p in load_profiles()}
    expected = {
        "fullspectrum": (1.03, 35, 0.20, 0.45, "Full Spectrum"),
        "ir665": (1.08, 42, 0.18, 0.55, "IR 550-665 nm"),
        "ir720": (1.10, 48, 0.18, 0.45, "IR 720 nm"),
        "ir850": (1.10, 50, 0.22, 0.65, "IR 830-850 nm"),
    }
    for profile_id, (contrast, rolloff, grain, halation, name) in expected.items():
        p = profiles[profile_id]
        assert p["name"] == name
        assert p["contrast"] == contrast
        assert p["highlightRolloff"] == rolloff
        assert p["grain"] == grain
        assert p["halation"] == halation
        assert p["detail"] == 35
        assert p["profileRevision"] == 2


def test_chroma_filter_preserves_flat_colour_without_pixel_blocks():
    from darkroom_pc.processor import _chroma_filter

    flat = np.empty((64, 80, 3), dtype=np.uint8)
    flat[:] = (100, 140, 80)
    filtered_flat, radius = _chroma_filter(flat, detail=35)
    assert radius == 1
    assert np.array_equal(filtered_flat, flat)

    height, width = 96, 128
    y, x = np.mgrid[0:height, 0:width]
    gradient = np.stack((
        (x * 255 // (width - 1)).astype(np.uint8),
        (y * 255 // (height - 1)).astype(np.uint8),
        ((x + y) * 255 // (width + height - 2)).astype(np.uint8),
    ), axis=-1)
    filtered, _ = _chroma_filter(gradient, detail=35)
    assert filtered.shape == gradient.shape
    assert len(np.unique(filtered.reshape(-1, 3), axis=0)) > 1000
    # A small chroma denoise must not collapse the continuous input into coarse posterized blocks.
    assert np.abs(filtered.astype(np.int16) - gradient.astype(np.int16)).max() <= 5


def test_android_half_pixel_count_dimensions_and_area_resample():
    from darkroom_pc.processor import area_resample_rgb, half_pixel_dimensions

    assert half_pixel_dimensions(4000, 6000) == (2828, 4243)
    source = np.zeros((60, 80, 3), dtype=np.uint8)
    source[..., 0] = np.arange(80, dtype=np.uint8)[None, :] * 3
    source[..., 1] = np.arange(60, dtype=np.uint8)[:, None] * 4
    width, height = half_pixel_dimensions(80, 60)
    reduced = area_resample_rgb(source, width, height)
    assert reduced.shape == (height, width, 3)
    assert reduced.dtype == np.uint8


def test_half_resolution_export_preserves_source_and_uses_half_pixel_count(tmp_path):
    from PIL import Image
    from darkroom_pc.processor import develop_file, load_rgb, half_pixel_dimensions

    source = tmp_path / "source.jpg"
    destination = tmp_path / "source_half.jpg"
    pixels = np.zeros((60, 80, 3), dtype=np.uint8)
    pixels[..., 0] = np.arange(80, dtype=np.uint8)[None, :] * 3
    pixels[..., 1] = np.arange(60, dtype=np.uint8)[:, None] * 4
    Image.fromarray(pixels, mode="RGB").save(source, quality=100)
    original_bytes = source.read_bytes()
    develop_file(source, destination, by_id("portra400"), full_resolution=False)
    decoded, _ = load_rgb(destination)
    target = half_pixel_dimensions(80, 60)
    assert decoded.shape[:2] == (target[1], target[0])
    assert source.read_bytes() == original_bytes



def test_android_output_seed_matches_java_name_hash():
    from darkroom_pc.processor import android_output_seed

    # DSC01234.ARW maps to DRK01234.JPG via Pipeline.outputFor().
    name = "DRK01234.JPG"
    expected = 0
    for char in name:
        expected = ((31 * expected) + ord(char)) & 0xFFFFFFFF
    if expected >= 0x80000000:
        expected -= 0x100000000
    assert android_output_seed("DSC01234.ARW") == expected



def test_exif_orientation_is_applied_once_and_normalised_on_export(tmp_path):
    from PIL import Image
    from darkroom_pc.processor import load_rgb

    source = tmp_path / "rotated.jpg"
    pixels = np.zeros((20, 30, 3), dtype=np.uint8)
    pixels[:, :15] = (255, 0, 0)
    pixels[:, 15:] = (0, 0, 255)
    exif = Image.Exif()
    exif[274] = 6  # rotate 90 degrees clockwise for display
    Image.fromarray(pixels, mode="RGB").save(source, quality=95, exif=exif)
    decoded, metadata = load_rgb(source)
    assert decoded.shape[:2] == (30, 20)
    probe = Image.fromarray(decoded, mode="RGB")
    probe.info["exif"] = metadata["exif"]
    assert probe.getexif().get(274) == 1
