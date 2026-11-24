"""Darkroom PC renderer aligned to the restored Priority 5 Android engine.

The pixel stages, integer fixed-point arithmetic, spectral ordering, panchromatic
conversion, bilateral chroma reduction, hue response, halation and deterministic
density grain follow FilmLook.java on the current Android main branch (Priority 5).

The front end still decodes camera RAW through LibRaw/rawpy; the rendering engine
operates on the resulting 8-bit sRGB RGB image, like the Android JPEG pipeline.
"""
from __future__ import annotations

from pathlib import Path
from typing import Any
import math

import numpy as np
from PIL import Image, ImageOps

try:
    import rawpy
except ImportError:  # pragma: no cover - reported only for RAW input
    rawpy = None

SUPPORTED_RASTER = {".jpg", ".jpeg", ".png", ".tif", ".tiff", ".bmp", ".webp"}
SUPPORTED_RAW = {
    ".arw", ".dng", ".nef", ".nrw", ".cr2", ".cr3", ".srf", ".sr2",
    ".raf", ".orf", ".rw2", ".pef", ".3fr", ".erf", ".kdc", ".mef",
    ".mos", ".mrw", ".rwl", ".x3f",
}
SUPPORTED_EXTENSIONS = SUPPORTED_RASTER | SUPPORTED_RAW


def is_supported_image(path: str | Path) -> bool:
    return Path(path).suffix.lower() in SUPPORTED_EXTENSIONS


def load_rgb(path: str | Path, max_edge: int | None = None) -> tuple[np.ndarray, dict[str, Any]]:
    """Load a raster or RAW file into 8-bit sRGB; never modifies the source."""
    file_path = Path(path)
    suffix = file_path.suffix.lower()
    metadata: dict[str, Any] = {"format": suffix.lstrip("."), "exif": None, "icc_profile": None}
    if suffix in SUPPORTED_RAW:
        if rawpy is None:
            raise RuntimeError(
                "RAW decoding needs rawpy/LibRaw. Install project requirements with "
                "'py -m pip install -r requirements.txt', then restart Darkroom PC."
            )
        try:
            with rawpy.imread(str(file_path)) as raw:
                decoded = raw.postprocess(
                    use_camera_wb=True,
                    no_auto_bright=True,
                    output_bps=8,
                    gamma=(2.222, 4.5),
                    output_color=rawpy.ColorSpace.sRGB,
                    demosaic_algorithm=rawpy.DemosaicAlgorithm.AHD,
                    half_size=bool(max_edge),
                )
            image = Image.fromarray(decoded, mode="RGB")
        except Exception as exc:
            raise RuntimeError(f"LibRaw could not decode '{file_path.name}': {exc}") from exc
    else:
        try:
            with Image.open(file_path) as opened:
                metadata["icc_profile"] = opened.info.get("icc_profile")
                # Apply the source orientation before normalising the EXIF tag copied to
                # the output; mutating the tag first would suppress the pixel rotation.
                image = ImageOps.exif_transpose(opened).convert("RGB")
                exif = opened.getexif()
                if exif:
                    exif[274] = 1
                    metadata["exif"] = exif.tobytes()
                else:
                    metadata["exif"] = opened.info.get("exif")
        except Exception as exc:
            raise RuntimeError(f"Could not open '{file_path.name}': {exc}") from exc
    if max_edge and max(image.size) > max_edge:
        image.thumbnail((max_edge, max_edge), Image.Resampling.LANCZOS)
    return np.asarray(image, dtype=np.uint8).copy(), metadata


def _round_java(value: float | np.ndarray) -> Any:
    """Java Math.round for the non-negative/possibly signed doubles used by profiles."""
    return np.floor(np.asarray(value) + 0.5).astype(np.int64)


def _trunc_div(numerator: np.ndarray, denominator: int | np.ndarray) -> np.ndarray:
    """Java integer division (truncate toward zero), rather than NumPy's floor division."""
    n = np.asarray(numerator, dtype=np.int64)
    d = np.asarray(denominator, dtype=np.int64)
    return np.where(n >= 0, n // d, -((-n) // d)).astype(np.int32)


def _smooth_weight(value: np.ndarray | int) -> np.ndarray:
    t = np.clip(np.asarray(value, dtype=np.int32), 0, 256)
    return ((t * t * (768 - 2 * t)) >> 16).astype(np.int32)


_SRGB_TO_LINEAR = np.asarray([
    int(math.floor(((i / 255.0 / 12.92) if i / 255.0 <= 0.04045
                   else ((i / 255.0 + 0.055) / 1.055) ** 2.4) * 65535.0 + 0.5))
    for i in range(256)
], dtype=np.int32)
def _linear_table_value(index: int) -> int:
    linear = index / 4096.0
    srgb = 12.92 * linear if linear <= 0.0031308 else 1.055 * math.pow(linear, 1.0 / 2.4) - 0.055
    return max(0, min(255, int(math.floor(srgb * 255.0 + 0.5))))


_LINEAR_TO_SRGB = np.asarray([_linear_table_value(i) for i in range(4097)], dtype=np.uint8)


def _linear_to_srgb(linear: np.ndarray) -> np.ndarray:
    values = np.clip(np.asarray(linear, dtype=np.int64), 0, 65535)
    indexes = (values * 4096 + 32767) // 65535
    return _LINEAR_TO_SRGB[indexes].astype(np.uint8)


def _profile_fixed(profile: dict[str, Any], name: str, default: float = 0.0) -> int:
    return int(_round_java(256.0 * float(profile.get(name, default))))


def _spectral_render(rgb: np.ndarray, profile: dict[str, Any]) -> np.ndarray:
    """Priority 5 FilmLook.spectralPixel(), including its visible-colour classifier."""
    if rgb.shape[0] > 128:
        output = np.empty_like(rgb)
        for start in range(0, rgb.shape[0], 128):
            end = min(rgb.shape[0], start + 128)
            output[start:end] = _spectral_render(rgb[start:end], profile)
        return output
    source = rgb.astype(np.int32, copy=False)
    r, g, b = source[..., 0], source[..., 1], source[..., 2]
    lum = (77 * r + 151 * g + 28 * b) >> 8
    scale = (255 << 16) // (lum + 64)

    green_sep = np.minimum(g - r, g - b)
    green_gate = _smooth_weight(_trunc_div((green_sep - 3) * 256, 34))
    green_signal = np.maximum(0, green_sep - 3)
    green = ((green_signal * scale) >> 16) * green_gate >> 8

    yellow_sep = np.minimum(r - b, g - b)
    yellow_gate = _smooth_weight(_trunc_div((g - r + 28) * 256, 40))
    yellow_signal = np.maximum(0, yellow_sep - 16)
    yellow = (((yellow_signal * scale) >> 16) * yellow_gate >> 8) * 112 >> 8
    foliage = np.maximum(green, yellow)

    warm_sep = np.minimum(r - g, g - b + 8)
    warm_gate = _smooth_weight(_trunc_div((warm_sep - 4) * 256, 34))
    warm_signal = np.maximum(0, warm_sep - 4)
    warm = (((warm_signal * scale) >> 16) * warm_gate) >> 8

    sky_sep = np.minimum(b - g, g - r)
    sky_gate = _smooth_weight(_trunc_div((sky_sep - 5) * 256, 42))
    sky_signal = np.maximum(0, sky_sep - 5)
    sky = (((sky_signal * scale) >> 16) * sky_gate) >> 8
    sky_brightness = _smooth_weight(_trunc_div((lum - 55) * 256, 130))
    sky = sky * sky_brightness >> 8

    cool_sep = np.minimum(g - r, b - r)
    cool_gate = _smooth_weight(_trunc_div((cool_sep - 6) * 256, 40))
    cool_signal = np.maximum(0, cool_sep - 6)
    cool = (((cool_signal * scale) >> 16) * cool_gate) >> 8
    cool = cool * (256 - sky_gate) >> 8
    cool_penalty = np.minimum(80, cool) * 38 >> 8

    ir_g = _profile_fixed(profile, "irGreen", 1.8)
    ir_b = _profile_fixed(profile, "irBlue", 1.8)
    ir_r = _profile_fixed(profile, "irRed", 0.5)
    nir = np.clip(lum + ((ir_g * foliage + ir_r * warm - ir_b * (sky + cool_penalty)) >> 8), 0, 255)

    matrix = np.asarray(profile.get("irOut", [[1, 0, 0, 0], [0, 1, 0, 0], [0, 0, 1, 0]]), dtype=np.float64)
    fixed = _round_java(matrix * 256.0).astype(np.int32)
    for row in range(3):
        fixed[row, 3] += int(_round_java(256.0 * float(matrix[row].sum()))) - int(fixed[row].sum())
    nr = (fixed[0, 0] * r + fixed[0, 1] * g + fixed[0, 2] * b + fixed[0, 3] * nir) >> 8
    ng = (fixed[1, 0] * r + fixed[1, 1] * g + fixed[1, 2] * b + fixed[1, 3] * nir) >> 8
    nb = (fixed[2, 0] * r + fixed[2, 1] * g + fixed[2, 2] * b + fixed[2, 3] * nir) >> 8
    return np.stack((np.clip(nr, 0, 255), np.clip(ng, 0, 255), np.clip(nb, 0, 255)), axis=-1).astype(np.uint8)


def _tone_luts(profile: dict[str, Any], settings: dict[str, int]) -> np.ndarray:
    gamma = np.asarray(profile.get("gamma", [1.0, 1.0, 1.0]), dtype=np.float64)
    shadow = np.asarray(profile.get("shadow", [0.0, 0.0, 0.0]), dtype=np.float64)
    high = np.asarray(profile.get("high", [0.0, 0.0, 0.0]), dtype=np.float64)
    contrast = settings["contrast"] / 50.0
    rolloff = settings["highlightRolloff"]
    black, white = float(profile.get("black", 0.0)), float(profile.get("white", 1.0))
    toe, shoulder = float(profile.get("toneToe", 0.0)), float(profile.get("toneShoulder", 0.0))
    lut = np.zeros((3, 256), dtype=np.uint8)
    for channel in range(3):
        for i in range(256):
            t = i / 255.0
            t = 0.5 + (t - 0.5) * contrast
            if t > 0.65 and rolloff > 0:
                bright = t - 0.65
                t = 0.65 + bright / (1.0 + bright * rolloff / 50.0)
            t = max(0.0, min(1.0, t))
            t = black + t * (white - black)
            if toe != 0:
                toe_position = max(0.0, min(1.0, 1.0 - t / 0.42))
                toe_weight = toe_position * toe_position * (3.0 - 2.0 * toe_position)
                t += toe * toe_weight
            if shoulder > 0 and t > 0.62:
                bright = t - 0.62
                t -= shoulder * bright * bright * 1.15
            t = max(0.0, min(1.0, t))
            v = math.pow(t, float(gamma[channel])) + float(shadow[channel]) * (1.0 - t) + float(high[channel]) * t
            lut[channel, i] = max(0, min(255, int(v * 255.0 + 0.5)))
    return lut


def _hue_tables(profile: dict[str, Any]) -> tuple[np.ndarray, np.ndarray, bool]:
    shifts = np.asarray(profile.get("hueShift", [0.0] * 8), dtype=np.float64)
    saturation = np.asarray(profile.get("hueSat", [0.0] * 8), dtype=np.float64)
    active = bool(np.any(shifts) or np.any(saturation)) and not profile.get("bw", False)
    shift_table = np.zeros(1536, dtype=np.int32)
    sat_table = np.full(1536, 256, dtype=np.int32)
    if active:
        for h in range(1536):
            position = h * 8 * 256 // 1536
            index, fraction = position >> 8, position & 255
            nxt = (index + 1) & 7
            shift = shifts[index] + (shifts[nxt] - shifts[index]) * (fraction / 256.0)
            sat = saturation[index] + (saturation[nxt] - saturation[index]) * (fraction / 256.0)
            shift_table[h] = int(_round_java(shift * (1536.0 / 360.0)))
            sat_table[h] = int(_round_java(256.0 * (1.0 + sat)))
    return shift_table, sat_table, active


def _apply_hue_response(rgb: np.ndarray, shift_table: np.ndarray, sat_table: np.ndarray) -> np.ndarray:
    """Vectorised equivalent of FilmLook.applyHueResponse (not OpenCV HSV)."""
    if rgb.shape[0] > 128:
        output = np.empty_like(rgb)
        for start in range(0, rgb.shape[0], 128):
            end = min(rgb.shape[0], start + 128)
            output[start:end] = _apply_hue_response(rgb[start:end], shift_table, sat_table)
        return output
    a = rgb.astype(np.int32, copy=False)
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    maxc = np.maximum(np.maximum(r, g), b)
    minc = np.minimum(np.minimum(r, g), b)
    delta = maxc - minc
    active = delta >= 3
    hue = np.zeros(delta.shape, dtype=np.int32)
    is_r = active & (maxc == r)
    is_g = active & ~is_r & (maxc == g)
    is_b = active & ~is_r & ~is_g
    if np.any(is_r):
        hv = _trunc_div((g[is_r] - b[is_r]) * 256, delta[is_r])
        hv = np.where(hv < 0, hv + 1536, hv)
        hue[is_r] = hv
    if np.any(is_g):
        hue[is_g] = 512 + _trunc_div((b[is_g] - r[is_g]) * 256, delta[is_g])
    if np.any(is_b):
        hue[is_b] = 1024 + _trunc_div((r[is_b] - g[is_b]) * 256, delta[is_b])
    hue %= 1536
    adjusted_hue = (hue + shift_table[hue]) % 1536
    adjusted_delta = (delta * sat_table[hue] + 128) >> 8
    adjusted_delta = np.minimum(maxc, np.maximum(0, adjusted_delta))
    low = maxc - adjusted_delta
    sector, part = adjusted_hue >> 8, adjusted_hue & 255
    rising = (adjusted_delta * np.where((sector & 1) == 0, part, 256 - part) + 128) >> 8
    rr, gg, bb = r.copy(), g.copy(), b.copy()
    # Hue-inactive pixels remain completely unchanged.
    for sec in range(6):
        mask = active & (sector == sec)
        if not np.any(mask):
            continue
        if sec == 0: rr[mask], gg[mask], bb[mask] = maxc[mask], low[mask] + rising[mask], low[mask]
        elif sec == 1: rr[mask], gg[mask], bb[mask] = low[mask] + rising[mask], maxc[mask], low[mask]
        elif sec == 2: rr[mask], gg[mask], bb[mask] = low[mask], maxc[mask], low[mask] + rising[mask]
        elif sec == 3: rr[mask], gg[mask], bb[mask] = low[mask], low[mask] + rising[mask], maxc[mask]
        elif sec == 4: rr[mask], gg[mask], bb[mask] = low[mask] + rising[mask], low[mask], maxc[mask]
        else: rr[mask], gg[mask], bb[mask] = maxc[mask], low[mask], low[mask] + rising[mask]
    return np.stack((rr, gg, bb), axis=-1).clip(0, 255).astype(np.uint8)


def _bw_weights(profile: dict[str, Any]) -> tuple[int, int, int]:
    # Priority 5 default is the Neutral colour filter (transmission 1,1,1).
    sensitivity = np.asarray(profile.get("bwWeights", [0.299, 0.587, 0.114]), dtype=np.float64)
    sensitivity = np.maximum(0.0, sensitivity)
    total = float(sensitivity.sum())
    if total <= 0:
        sensitivity = np.asarray([0.299, 0.587, 0.114], dtype=np.float64)
        total = 1.0
    wr = max(0, min(65536, int(_round_java(sensitivity[0] * 65536.0 / total))))
    wg = max(0, min(65536 - wr, int(_round_java(sensitivity[1] * 65536.0 / total))))
    return wr, wg, 65536 - wr - wg


def _monochrome_luma(rgb: np.ndarray, weights: tuple[int, int, int]) -> np.ndarray:
    wr, wg, wb = weights
    c = rgb.astype(np.int32, copy=False)
    linear = ((_SRGB_TO_LINEAR[c[..., 0]].astype(np.int64) * wr
               + _SRGB_TO_LINEAR[c[..., 1]].astype(np.int64) * wg
               + _SRGB_TO_LINEAR[c[..., 2]].astype(np.int64) * wb + 32768) >> 16)
    linear = np.clip(linear, 0, 65535)
    indexes = (linear * 4096 + 32767) // 65535
    return _LINEAR_TO_SRGB[indexes].astype(np.uint8)


def _mix_channels(rgb: np.ndarray, profile: dict[str, Any]) -> np.ndarray:
    mix = np.asarray(profile.get("mix", [0, 0, 0, 0, 0, 0]), dtype=np.float64)
    # Current Android pipeline deliberately disables matrix mixing for B&W stocks.
    if profile.get("bw", False) or not np.any(mix):
        return rgb
    mrg, mrb, mgr, mgb, mbr, mbg = [int(_round_java(256.0 * x)) for x in mix.tolist()]
    mrr, mgg, mbb = 256 - mrg - mrb, 256 - mgr - mgb, 256 - mbr - mbg
    output = np.empty_like(rgb)
    for y0 in range(0, rgb.shape[0], 128):
        y1 = min(rgb.shape[0], y0 + 128)
        a = rgb[y0:y1].astype(np.int32, copy=False)
        r, g, b = a[..., 0], a[..., 1], a[..., 2]
        rr = (r * mrr + g * mrg + b * mrb) >> 8
        gg = (r * mgr + g * mgg + b * mgb) >> 8
        bb = (r * mbr + g * mbg + b * mbb) >> 8
        output[y0:y1] = np.stack((rr, gg, bb), axis=-1).clip(0, 255).astype(np.uint8)
    return output


def _chroma_filter(rgb: np.ndarray, detail: int) -> tuple[np.ndarray, int]:
    """Priority 5 half-resolution two-pass joint-bilateral chroma denoiser."""
    denoise = max(0, 50 - int(detail)) * 2
    if denoise <= 0:
        return rgb, 0
    radius = 1 + denoise * 3 // 100
    h, w = rgb.shape[:2]
    hw, hr = (w + 1) >> 1, (h + 1) >> 1
    a = rgb.astype(np.int32, copy=False)
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    # 2x2 reduction. Repeated final row/column matches the Android edge handling.
    xa0 = np.arange(hw, dtype=np.int32) * 2
    xb0 = np.minimum(xa0 + 1, w - 1)
    ya0 = np.arange(hr, dtype=np.int32) * 2
    yb0 = np.minimum(ya0 + 1, h - 1)
    lum_h = np.zeros((hr, hw), dtype=np.int16)
    cb_h = np.zeros((hr, hw), dtype=np.int16)
    cr_h = np.zeros((hr, hw), dtype=np.int16)
    sums_l = np.zeros((hr, hw), dtype=np.int32)
    sums_b = np.zeros_like(sums_l)
    sums_r = np.zeros_like(sums_l)
    for yy in (ya0, yb0):
        for xx in (xa0, xb0):
            rr = r[np.ix_(yy, xx)]; gg = g[np.ix_(yy, xx)]; bb = b[np.ix_(yy, xx)]
            sums_l += (77 * rr + 151 * gg + 28 * bb) >> 8
            sums_b += ((-43 * rr - 85 * gg + 128 * bb) >> 8) + 128
            sums_r += ((128 * rr - 107 * gg - 21 * bb) >> 8) + 128
    lum_h[:] = (sums_l >> 2).astype(np.int16)
    cb_h[:] = (sums_b >> 2).astype(np.int16)
    cr_h[:] = (sums_r >> 2).astype(np.int16)

    sig_s = 0.5 + 0.6 * radius
    sig_l = 14 + denoise * 0.2
    sig_c = 8 + denoise * 0.3
    spat = np.asarray([int(256 * math.exp(-k * k / (2 * sig_s * sig_s))) for k in range(radius + 1)], dtype=np.int32)
    wl = np.asarray([int(256 * math.exp(-d * d / (2 * sig_l * sig_l))) for d in range(256)], dtype=np.int32)
    wc = np.asarray([int(256 * math.exp(-d * d / (2 * sig_c * sig_c))) for d in range(511)], dtype=np.int32)

    def bilateral_pass(base_b: np.ndarray, base_r: np.ndarray, horizontal: bool) -> tuple[np.ndarray, np.ndarray]:
        out_b = np.zeros_like(base_b, dtype=np.int32)
        out_r = np.zeros_like(base_r, dtype=np.int32)
        sum_w = np.zeros_like(base_b, dtype=np.int32)
        sum_b = np.zeros_like(base_b, dtype=np.int32)
        sum_r = np.zeros_like(base_r, dtype=np.int32)
        for k in range(-radius, radius + 1):
            if horizontal:
                if k < 0:
                    dst = slice(-k, None); src = slice(None, k)
                elif k > 0:
                    dst = slice(None, -k); src = slice(k, None)
                else:
                    dst = slice(None); src = slice(None)
                L0, L1 = lum_h[:, dst].astype(np.int32), lum_h[:, src].astype(np.int32)
                B0, B1 = base_b[:, dst].astype(np.int32), base_b[:, src].astype(np.int32)
                R0, R1 = base_r[:, dst].astype(np.int32), base_r[:, src].astype(np.int32)
                wt = (((spat[abs(k)] * wl[np.abs(L0 - L1)]) >> 8)
                      * wc[np.abs(B0 - B1) + np.abs(R0 - R1)]) >> 8
                sum_w[:, dst] += wt
                sum_b[:, dst] += wt * B1
                sum_r[:, dst] += wt * R1
            else:
                if k < 0:
                    dst = slice(-k, None); src = slice(None, k)
                elif k > 0:
                    dst = slice(None, -k); src = slice(k, None)
                else:
                    dst = slice(None); src = slice(None)
                L0, L1 = lum_h[dst, :].astype(np.int32), lum_h[src, :].astype(np.int32)
                B0, B1 = base_b[dst, :].astype(np.int32), base_b[src, :].astype(np.int32)
                R0, R1 = base_r[dst, :].astype(np.int32), base_r[src, :].astype(np.int32)
                wt = (((spat[abs(k)] * wl[np.abs(L0 - L1)]) >> 8)
                      * wc[np.abs(B0 - B1) + np.abs(R0 - R1)]) >> 8
                sum_w[dst, :] += wt
                sum_b[dst, :] += wt * B1
                sum_r[dst, :] += wt * R1
        # Every centre pixel contributes a positive weight, so sum_w is never zero.
        result_b = ((sum_b + sum_w // 2) // sum_w).astype(np.int16)
        result_r = ((sum_r + sum_w // 2) // sum_w).astype(np.int16)
        return result_b, result_r

    cb_t, cr_t = bilateral_pass(cb_h, cr_h, True)
    cb_f, cr_f = bilateral_pass(cb_t, cr_t, False)

    # Reconstruct the denoised chroma at source resolution using the Android Q8 maps.
    x = np.arange(w, dtype=np.int32)
    xa = np.clip((x - 1) >> 1, 0, hw - 1)
    xb = np.clip(((x - 1) >> 1) + 1, 0, hw - 1)
    xw = np.where((x & 1) == 0, 192, 64).astype(np.int32)
    output = rgb.copy()
    for y in range(h):
        ri = y
        ca = max(0, min(hr - 1, (ri - 1) >> 1))
        cb2 = max(0, min(hr - 1, ((ri - 1) >> 1) + 1))
        cwy = 192 if (ri & 1) == 0 else 64
        top_cb = (cb_f[ca, xa].astype(np.int32) * (256 - xw) + cb_f[ca, xb].astype(np.int32) * xw) >> 8
        bot_cb = (cb_f[cb2, xa].astype(np.int32) * (256 - xw) + cb_f[cb2, xb].astype(np.int32) * xw) >> 8
        top_cr = (cr_f[ca, xa].astype(np.int32) * (256 - xw) + cr_f[ca, xb].astype(np.int32) * xw) >> 8
        bot_cr = (cr_f[cb2, xa].astype(np.int32) * (256 - xw) + cr_f[cb2, xb].astype(np.int32) * xw) >> 8
        t_cb = (top_cb * (256 - cwy) + bot_cb * cwy) >> 8
        t_cr = (top_cr * (256 - cwy) + bot_cr * cwy) >> 8
        row = rgb[y].astype(np.int32)
        rr, gg, bb = row[:, 0], row[:, 1], row[:, 2]
        cb0 = ((-43 * rr - 85 * gg + 128 * bb) >> 8) + 128
        cr0 = ((128 * rr - 107 * gg - 21 * bb) >> 8) + 128
        # t_cb/t_cr already represent Java's (t >> 8) after the vertical Q8 blend.
        dcb, dcr = t_cb - cb0, t_cr - cr0
        output[y, :, 0] = np.clip(rr + ((359 * dcr) >> 8), 0, 255)
        output[y, :, 1] = np.clip(gg - ((88 * dcb + 183 * dcr) >> 8), 0, 255)
        output[y, :, 2] = np.clip(bb + ((454 * dcb) >> 8), 0, 255)
    return output, radius


def _luminance_for_sharpen(rgb: np.ndarray, profile: dict[str, Any], bw_weights: tuple[int, int, int]) -> np.ndarray:
    h = rgb.shape[0]
    output = np.empty((h, rgb.shape[1]), dtype=np.int16)
    for y0 in range(0, h, 128):
        y1 = min(h, y0 + 128)
        source = _spectral_render(rgb[y0:y1], profile) if profile.get("spectral", False) else rgb[y0:y1]
        if profile.get("bw", False):
            output[y0:y1] = _monochrome_luma(source, bw_weights).astype(np.int16)
        else:
            a = source.astype(np.int32, copy=False)
            output[y0:y1] = ((77 * a[..., 0] + 151 * a[..., 1] + 28 * a[..., 2]) >> 8).astype(np.int16)
    return output


def _lerp_q8(a: np.ndarray, b: np.ndarray, c: np.ndarray, d: np.ndarray,
             wx: np.ndarray, wy: np.ndarray) -> np.ndarray:
    return (((a * (256 - wx) + b * wx) * (256 - wy)
             + (c * (256 - wx) + d * wx) * wy) >> 16).astype(np.int32)


def _box_blur(a: np.ndarray, radius: int) -> np.ndarray:
    """Exact two-axis in-bounds sliding-window mean used by FilmLook.blur()."""
    if radius <= 0:
        return a.copy()
    h, w = a.shape
    # Horizontal pass. Prefix sums preserve the exact integer mean (floor division).
    prefix = np.pad(np.cumsum(a.astype(np.int64), axis=1), ((0, 0), (1, 0)))
    xs = np.arange(w, dtype=np.int32)
    x0 = np.maximum(0, xs - radius)
    x1 = np.minimum(w, xs + radius + 1)
    counts = x1 - x0
    temp = ((prefix[:, x1] - prefix[:, x0]) // counts[None, :]).astype(np.int32)
    # Vertical pass.
    prefix_v = np.pad(np.cumsum(temp.astype(np.int64), axis=0), ((1, 0), (0, 0)))
    ys = np.arange(h, dtype=np.int32)
    y0 = np.maximum(0, ys - radius)
    y1 = np.minimum(h, ys + radius + 1)
    countsv = y1 - y0
    return ((prefix_v[y1, :] - prefix_v[y0, :]) // countsv[:, None]).astype(np.int32)


def _prepare_halation(rgb: np.ndarray, profile: dict[str, Any], settings: dict[str, int]) -> tuple[np.ndarray | None, tuple[int, int, int, int] | None]:
    s_halation = settings["halation"]
    glow_amt = s_halation * 3000 // 100
    if glow_amt <= 0:
        return None, None
    h, w = rgb.shape[:2]
    long_side = max(w, h)
    sample_size = 1
    while long_side > 800 * sample_size:
        sample_size <<= 1
    # Android decodes an inSampleSize power-of-two preview. Pillow BOX is an area-like
    # decoder substitute; the keying, mask, blur, and composite arithmetic below are exact.
    preview_w, preview_h = max(1, int(math.ceil(w / sample_size))), max(1, int(math.ceil(h / sample_size)))
    if sample_size > 1:
        preview_img = Image.fromarray(rgb, mode="RGB").resize((preview_w, preview_h), Image.Resampling.BOX)
        preview = np.asarray(preview_img, dtype=np.uint8)
    else:
        preview = rgb

    if profile.get("spectral", False):
        preview = _spectral_render(preview, profile)
    sr, sg, sb = (_SRGB_TO_LINEAR[preview[..., i]] for i in range(3))
    luminance = ((13933 * sr.astype(np.int64) + 46871 * sg.astype(np.int64)
                  + 4732 * sb.astype(np.int64) + 32768) >> 16).astype(np.int32)
    peak = np.maximum(np.maximum(sr, sg), sb).astype(np.int32)
    signal = (luminance * 112 + peak * 144 + 128) >> 8
    threshold = int(_round_java(float(profile.get("halationThreshold", 0.68)) * 65535.0))
    softness = int(_round_java(float(profile.get("halationSoftness", 0.20)) * 65535.0))
    low = max(0, threshold - softness // 2)
    high = min(65535, threshold + softness // 2)
    span = max(1, high - low)
    t = np.clip(((signal - low).astype(np.int64) * 65535) // span, 0, 65535).astype(np.int64)
    smooth = (t * t * (3 * 65535 - 2 * t) + 2147418112) // 4294836225
    energy = (smooth * signal.astype(np.int64) + 32767) // 65535
    mask = ((energy * 255 * 256 + 32767) // 65535).astype(np.int32)

    radius_at_800 = max(1, int(_round_java(float(profile.get("halationRadius", 0.033)) * 800.0)))
    base_radius = max(1, int(math.floor(radius_at_800 * max(preview_w, preview_h) / 800.0 + 0.5)))
    core_radius = max(1, int(math.floor(base_radius * 0.22 + 0.5)))
    bloom = float(profile.get("halationBloom", 0.35))
    bloom_q8 = int(_round_java(256.0 * bloom))
    diffusion_radius = max(core_radius + 1, int(math.floor(base_radius * (0.55 + 0.35 * bloom_q8 / 256.0) + 0.5)))

    core = mask.copy()
    for _ in range(2):
        core = _box_blur(core, core_radius)
    diffusion = mask.copy()
    diffusion_weight = bloom_q8 * 72 // 256
    if diffusion_weight > 0:
        for _ in range(3):
            diffusion = _box_blur(diffusion, diffusion_radius)
    combined_q8 = (core * 184 + diffusion * diffusion_weight + 128) >> 8
    linear_energy = np.minimum(65535, (combined_q8.astype(np.int64) * 257 * glow_amt + 32768) >> 16).astype(np.int32)
    halation_color = profile.get("halationColor")
    if halation_color is not None:
        gain_r, gain_g, gain_b = [int(_round_java(256.0 * float(x))) for x in halation_color]
    else:
        gain_r = _profile_fixed(profile, "halationR", 1.0)
        gain_g = _profile_fixed(profile, "halationG", 0.35)
        gain_b = _profile_fixed(profile, "halationB", 0.10)
    red = _linear_to_srgb((linear_energy.astype(np.int64) * gain_r + 128) >> 8)
    if profile.get("bw", False):
        green = red; blue = red
    else:
        green = _linear_to_srgb((linear_energy.astype(np.int64) * gain_g + 128) >> 8)
        blue = _linear_to_srgb((linear_energy.astype(np.int64) * gain_b + 128) >> 8)
    glow = np.stack((red, green, blue), axis=-1).astype(np.uint8)
    # Sampling tables are returned to make per-pixel interpolation match FilmLook's endpoints.
    return glow, (w, h, preview_w, preview_h)


def _composite_halation(source: np.ndarray, glow: np.ndarray) -> np.ndarray:
    h, w = source.shape[:2]
    gh, gw = glow.shape[:2]
    if w > 1:
        xf = (np.arange(w, dtype=np.int64) * (gw - 1) * 256) // (w - 1)
    else:
        xf = np.zeros(1, dtype=np.int64)
    xa, xb, wx = xf >> 8, np.minimum((xf >> 8) + 1, gw - 1), xf & 255
    if h > 1:
        yf = (np.arange(h, dtype=np.int64) * (gh - 1) * 256) // (h - 1)
    else:
        yf = np.zeros(1, dtype=np.int64)
    ya, yb, wy = yf >> 8, np.minimum((yf >> 8) + 1, gh - 1), yf & 255
    out = source.copy()
    for y0 in range(0, h, 128):
        y1 = min(h, y0 + 128)
        for channel in range(3):
            p00 = glow[ya[y0:y1, None], xa[None, :], channel].astype(np.int32)
            p01 = glow[ya[y0:y1, None], xb[None, :], channel].astype(np.int32)
            p10 = glow[yb[y0:y1, None], xa[None, :], channel].astype(np.int32)
            p11 = glow[yb[y0:y1, None], xb[None, :], channel].astype(np.int32)
            light = _lerp_q8(p00, p01, p10, p11, wx[None, :].astype(np.int32), wy[y0:y1, None].astype(np.int32))
            src = _SRGB_TO_LINEAR[out[y0:y1, :, channel]].astype(np.int64)
            glow_lin = _SRGB_TO_LINEAR[np.clip(light, 0, 255)].astype(np.int64)
            result = src + (((65535 - src) * glow_lin + 32767) // 65535)
            indexes = (result * 4096 + 32767) // 65535
            out[y0:y1, :, channel] = _LINEAR_TO_SRGB[np.clip(indexes, 0, 4096)]
    return out


def _hash32(x: np.ndarray, y: np.ndarray, seed: int) -> np.ndarray:
    mask = np.uint64(0xFFFFFFFF)
    xx = np.asarray(x, dtype=np.uint64)
    yy = np.asarray(y, dtype=np.uint64)
    h = ((xx * np.uint64(0x27d4eb2d)) ^ (yy * np.uint64(0x165667b1)) ^ np.uint64(seed & 0xFFFFFFFF)) & mask
    h = ((h ^ (h >> np.uint64(15))) * np.uint64(0x85ebca6b)) & mask
    h ^= h >> np.uint64(13)
    h = (h * np.uint64(0xc2b2ae35)) & mask
    h ^= h >> np.uint64(16)
    return (h & mask).astype(np.uint32)


def _noise(x: np.ndarray, y: np.ndarray, seed: int) -> np.ndarray:
    return ((_hash32(x, y, seed) & 255).astype(np.int32)
            + (_hash32(x + 977, y + 313, seed) & 255).astype(np.int32) - 255)


class _GrainField:
    def __init__(self, width: int, height: int, cell: int, seed: int):
        self.cell, self.seed = cell, seed
        self.weights = _smooth_weight((np.arange(cell, dtype=np.int32) * 256) // cell)
        gx = (width + cell - 1) // cell + 1
        gy = (height + cell - 1) // cell + 1
        self.grid = _noise(np.arange(gx, dtype=np.uint64)[None, :],
                           np.arange(gy, dtype=np.uint64)[:, None], seed)
        self.xc = np.arange(width, dtype=np.int32) // cell
        self.wx = self.weights[np.arange(width, dtype=np.int32) % cell]

    def sample_rows(self, y0: int, y1: int) -> np.ndarray:
        ys = np.arange(y0, y1, dtype=np.int32)
        cy = ys // self.cell
        wy = self.weights[ys % self.cell].astype(np.int32)[:, None]
        a = self.grid[cy[:, None], self.xc[None, :]].astype(np.int32)
        b = self.grid[cy[:, None], (self.xc + 1)[None, :]].astype(np.int32)
        c = self.grid[(cy + 1)[:, None], self.xc[None, :]].astype(np.int32)
        d = self.grid[(cy + 1)[:, None], (self.xc + 1)[None, :]].astype(np.int32)
        wx = self.wx.astype(np.int32)[None, :]
        return _lerp_q8(a, b, c, d, wx, wy)


def _grain_tone(profile: dict[str, Any]) -> np.ndarray:
    i = np.arange(256, dtype=np.int32)
    shadows = _smooth_weight((i * 256) // 48)
    highlights = _smooth_weight(((255 - i) * 256) // 48)
    envelope = (shadows * highlights) >> 8
    floor = int(_round_java(256.0 * float(profile.get("grainFloor", 0.125))))
    return floor + ((256 - floor) * envelope >> 8)


def _grain_gain_table() -> np.ndarray:
    return np.asarray([int(_round_java(256.0 * math.pow(2.0, delta / 48.0)))
                       for delta in range(-80, 81)], dtype=np.int32)


_GRAIN_GAIN = _grain_gain_table()


def _apply_density_grain(values: np.ndarray, gain: np.ndarray) -> np.ndarray:
    linear = (_SRGB_TO_LINEAR[values].astype(np.int64) * gain.astype(np.int64) + 128) >> 8
    linear = np.clip(linear, 0, 65535)
    indexes = (linear * 4096 + 32767) // 65535
    return _LINEAR_TO_SRGB[indexes].astype(np.uint8)


def _apply_grain(rgb: np.ndarray, profile: dict[str, Any], settings: dict[str, int], seed: int) -> np.ndarray:
    s_grain = settings["grain"]
    grain_amt = s_grain * 56 // 100
    if grain_amt <= 0:
        return rgb
    h, w = rgb.shape[:2]
    medium_cell = max(2, min(96, (4 * max(1, int(profile.get("grainSize", 1))) * max(w, h) + 866) // 1732))
    coarse_cell = min(192, max(medium_cell + 1, (medium_cell * 5 + 1) // 2))
    medium_field = _GrainField(w, h, medium_cell, seed ^ 0x6d2b79f5)
    coarse_field = _GrainField(w, h, coarse_cell, seed ^ 0x1b873593)
    grain_tone = _grain_tone(profile)
    grain_colour = int(_round_java(256.0 * float(profile.get("grainColor", 0.0))))
    bw = bool(profile.get("bw", False))
    output = rgb.copy()
    xx = np.arange(w, dtype=np.uint64)[None, :]
    for y0 in range(0, h, 96):
        y1 = min(h, y0 + 96)
        yy = np.arange(y0, y1, dtype=np.uint64)[:, None]
        medium = medium_field.sample_rows(y0, y1)
        coarse = coarse_field.sample_rows(y0, y1)
        fine = _noise(xx, yy, seed)
        base_noise = ((fine * 144 + medium * 76 + coarse * 36) * 300) >> 16
        source = output[y0:y1].astype(np.int32)
        lum = (77 * source[..., 0] + 151 * source[..., 1] + 28 * source[..., 2]) >> 8
        scale = grain_amt * grain_tone[lum]
        delta = (base_noise * scale) >> 16
        gain = _GRAIN_GAIN[np.clip(delta + 80, 0, 160)]
        if grain_colour > 0 and not bw:
            red_noise = (((_noise(xx, yy, seed ^ 0x5bd1e995) * 144 + medium * 76 + coarse * 36) * 300) >> 16)
            blue_noise = (((_noise(xx, yy, seed ^ 0x1b873593) * 144 + medium * 76 + coarse * 36) * 300) >> 16)
            red_delta = (red_noise * scale) >> 16
            blue_delta = (blue_noise * scale) >> 16
            red_delta = (delta * (256 - grain_colour) + red_delta * grain_colour) >> 8
            blue_delta = (delta * (256 - grain_colour) + blue_delta * grain_colour) >> 8
            red_gain = _GRAIN_GAIN[np.clip(red_delta + 80, 0, 160)]
            blue_gain = _GRAIN_GAIN[np.clip(blue_delta + 80, 0, 160)]
            output[y0:y1, :, 0] = _apply_density_grain(source[..., 0].astype(np.uint8), red_gain)
            output[y0:y1, :, 1] = _apply_density_grain(source[..., 1].astype(np.uint8), gain)
            output[y0:y1, :, 2] = _apply_density_grain(source[..., 2].astype(np.uint8), blue_gain)
        else:
            for channel in range(3):
                output[y0:y1, :, channel] = _apply_density_grain(source[..., channel].astype(np.uint8), gain)
    return output


def _settings_for_profile(profile: dict[str, Any]) -> dict[str, int]:
    """Mirror DevelopSettings.forStock() for the Android default slider state."""
    def clamp(v: int) -> int:
        return max(0, min(100, v))
    return {
        "highlightTone": 50,
        "shadowTone": 50,
        "grain": clamp(int(_round_java(float(profile.get("grain", 0.4)) * 50.0))),
        "detail": clamp(int(profile.get("detail", 50))),
        "halation": clamp(int(_round_java(float(profile.get("halation", 0.3)) * 10.0))),
        "contrast": clamp(int(_round_java(float(profile.get("contrast", 1.0)) * 50.0))),
        "saturation": clamp(int(_round_java(float(profile.get("sat", 1.0)) * 50.0))),
        "highlightRolloff": clamp(int(profile.get("highlightRolloff", 0))),
    }


def _apply_tone_and_saturation(rgb: np.ndarray, profile: dict[str, Any], settings: dict[str, int],
                                lut: np.ndarray, sat_tab: np.ndarray) -> np.ndarray:
    output = np.empty_like(rgb)
    if profile.get("bw", False):
        weights = _bw_weights(profile)
        mono_lut = ((lut[0].astype(np.int32) + lut[1].astype(np.int32) + lut[2].astype(np.int32) + 1) // 3).astype(np.uint8)
        for y0 in range(0, rgb.shape[0], 128):
            y1 = min(rgb.shape[0], y0 + 128)
            luma = _monochrome_luma(rgb[y0:y1], weights)
            gray = mono_lut[luma]
            output[y0:y1] = np.repeat(gray[..., None], 3, axis=-1)
        return output
    for y0 in range(0, rgb.shape[0], 128):
        y1 = min(rgb.shape[0], y0 + 128)
        source = rgb[y0:y1].astype(np.int32, copy=False)
        graded = np.stack((lut[0, source[..., 0]], lut[1, source[..., 1]], lut[2, source[..., 2]]), axis=-1).astype(np.int32)
        lum = (77 * graded[..., 0] + 151 * graded[..., 1] + 28 * graded[..., 2]) >> 8
        sv = sat_tab[lum]
        rr = np.clip(lum + (((graded[..., 0] - lum) * sv) >> 8), 0, 255)
        gg = np.clip(lum + (((graded[..., 1] - lum) * sv) >> 8), 0, 255)
        bb = np.clip(lum + (((graded[..., 2] - lum) * sv) >> 8), 0, 255)
        output[y0:y1] = np.stack((rr, gg, bb), axis=-1).astype(np.uint8)
    return output


def _apply_sharpen(rgb: np.ndarray, lum_in: np.ndarray | None, sharp_amt: int) -> np.ndarray:
    if lum_in is None or sharp_amt <= 0:
        return rgb
    h, w = rgb.shape[:2]
    output = np.empty_like(rgb)
    x0 = np.maximum(0, np.arange(w, dtype=np.int32) - 1)
    x1 = np.minimum(w - 1, np.arange(w, dtype=np.int32) + 1)
    for y0 in range(0, h, 128):
        y1 = min(h, y0 + 128)
        rows = np.arange(y0, y1, dtype=np.int32)
        a = rgb[y0:y1].astype(np.int32, copy=False)
        lum = (77 * a[..., 0] + 151 * a[..., 1] + 28 * a[..., 2]) >> 8
        top = lum_in[np.maximum(0, rows - 1), :].astype(np.int32)
        bottom = lum_in[np.minimum(h - 1, rows + 1), :].astype(np.int32)
        left = lum_in[y0:y1, :][:, x0].astype(np.int32)
        right = lum_in[y0:y1, :][:, x1].astype(np.int32)
        blur = (top + bottom + left + right) >> 2
        delta = _trunc_div((lum - blur) * sharp_amt, 100)
        output[y0:y1] = np.clip(a + delta[..., None], 0, 255).astype(np.uint8)
    return output


def _apply_shadow_highlight_tone(rgb: np.ndarray, settings: dict[str, int]) -> np.ndarray:
    st, ht = settings["shadowTone"], settings["highlightTone"]
    if st == 50 and ht == 50:
        return rgb
    a = rgb.astype(np.int32)
    lum = (77 * a[..., 0] + 151 * a[..., 1] + 28 * a[..., 2]) >> 8
    if st == 50:
        shadow = 0
    else:
        t = np.clip(_trunc_div((160 - lum) * 256, 128), 0, 256)
        shadow = (t * t * (768 - 2 * t)) >> 16
    if ht == 50:
        highlight = 0
    else:
        t = np.clip(_trunc_div((lum - 64) * 256, 128), 0, 256)
        highlight = (t * t * (768 - 2 * t)) >> 16
    tone_delta = ((st - 50) * 160 * shadow + (ht - 50) * 160 * highlight) >> 16
    return np.clip(a + tone_delta[..., None], 0, 255).astype(np.uint8)


def develop_array(rgb: np.ndarray, profile: dict[str, Any], seed: int = 1,
                  halation_source: np.ndarray | None = None) -> np.ndarray:
    """Run the restored Priority 5 Android film stages on an RGB uint8 image."""
    if rgb.ndim != 3 or rgb.shape[2] != 3 or rgb.dtype != np.uint8:
        raise ValueError("Expected an H×W×3 uint8 RGB image")
    settings = _settings_for_profile(profile)
    source = rgb.copy()
    h, w = source.shape[:2]

    # Priority 5 pipeline ordering: chroma denoise -> spectral stage -> channel mix ->
    # stock panchromatic/colour response -> detail -> tone controls -> halation -> grain.
    detail = settings["detail"]
    source, _radius = _chroma_filter(source, detail)
    bw_weights = _bw_weights(profile)
    sharp_amt = max(0, detail - 50) * 2
    lum_in = _luminance_for_sharpen(source, profile, bw_weights) if sharp_amt > 0 else None

    if profile.get("spectral", False):
        source = _spectral_render(source, profile)
    source = _mix_channels(source, profile)

    lut = _tone_luts(profile, settings)
    sat_tab = np.zeros(256, dtype=np.int32)
    sat_base = settings["saturation"] / 50.0
    for i in range(256):
        shadows = int(_smooth_weight((128 - i) * 2)) / 256.0
        highlights = int(_smooth_weight((i - 128) * 2)) / 256.0
        factor = max(0.0, 1.0 + float(profile.get("satShadow", 0.0)) * shadows
                     + float(profile.get("satHigh", 0.0)) * highlights)
        sat_tab[i] = int(_round_java(256.0 * sat_base * factor))

    rendered = _apply_tone_and_saturation(source, profile, settings, lut, sat_tab)
    shift_table, hue_sat_table, active = _hue_tables(profile)
    if active:
        rendered = _apply_hue_response(rendered, shift_table, hue_sat_table)
    rendered = _apply_sharpen(rendered, lum_in, sharp_amt)
    rendered = _apply_shadow_highlight_tone(rendered, settings)

    glow_source = rgb if halation_source is None else halation_source
    glow, _shape = _prepare_halation(glow_source, profile, settings)
    if glow is not None:
        rendered = _composite_halation(rendered, glow)
    rendered = _apply_grain(rendered, profile, settings, int(seed) & 0x7FFFFFFF)
    return rendered


def half_pixel_dimensions(width: int, height: int) -> tuple[int, int]:
    """Android's default 50%-of-pixels output size (sqrt(1/2) per dimension)."""
    scale = 1.0 / math.sqrt(2.0)
    return max(1, int(math.floor(width * scale + 0.5))), max(1, int(math.floor(height * scale + 0.5)))


def area_resample_rgb(rgb: np.ndarray, output_width: int, output_height: int) -> np.ndarray:
    """Area downsample for the optional Android-compatible half-pixel-count export mode."""
    if output_width <= 0 or output_height <= 0:
        raise ValueError("Output dimensions must be positive")
    if output_width > rgb.shape[1] or output_height > rgb.shape[0]:
        raise ValueError("Area resampling does not upscale images")
    image = Image.fromarray(rgb, mode="RGB")
    return np.asarray(image.resize((output_width, output_height), Image.Resampling.BOX), dtype=np.uint8).copy()


def android_output_seed(source: str | Path) -> int:
    """Reproduce Pipeline.outputFor(source).getName().hashCode() for Android grain parity.

    The Android camera writes a fresh DRKxxxxx.JPG output and seeds its deterministic grain
    field from that output name. For the normal, non-collision filename this produces the same
    seed on PC and camera for the same source filename.
    """
    import re

    name = Path(source).name
    dot = name.rfind(".")
    stem = name[:dot] if dot > 0 else name
    stem = re.sub(r"[^A-Za-z0-9_]", "", stem)
    stem = stem[-5:]
    stem = stem.rjust(5, "0").upper()
    output_name = "DRK" + stem + ".JPG"
    value = 0
    for char in output_name:
        value = ((31 * value) + ord(char)) & 0xFFFFFFFF
    return value if value < 0x80000000 else value - 0x100000000


def develop_file(source: str | Path, destination: str | Path, profile: dict[str, Any],
                 quality: int = 92, full_resolution: bool = True) -> Path:
    """Develop one image to a new JPEG; source file is never modified or overwritten."""
    original, metadata = load_rgb(source)
    working = original
    if not full_resolution:
        target = half_pixel_dimensions(original.shape[1], original.shape[0])
        working = area_resample_rgb(original, *target)
    seed = android_output_seed(source)
    output = develop_array(working, profile, seed=seed, halation_source=original)
    destination = Path(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    image = Image.fromarray(output, mode="RGB")
    save_options: dict[str, Any] = {
        "format": "JPEG", "quality": int(quality), "optimize": True, "subsampling": 0,
    }
    if metadata.get("exif"):
        save_options["exif"] = metadata["exif"]
    if metadata.get("icc_profile"):
        save_options["icc_profile"] = metadata["icc_profile"]
    image.save(destination, **save_options)
    return destination
