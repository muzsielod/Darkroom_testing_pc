"""Load the built-in film-stock catalogue."""
from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any


def resource_path(relative: str) -> Path:
    base = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
    return base / relative


def load_profiles() -> list[dict[str, Any]]:
    path = resource_path("assets/films.json")
    with path.open("r", encoding="utf-8") as stream:
        data = json.load(stream)
    profiles = data.get("profiles", [])
    if not profiles:
        raise RuntimeError(f"The film catalogue is empty: {path}")
    ids = [p["id"] for p in profiles]
    if len(ids) != len(set(ids)):
        raise RuntimeError("The film catalogue contains duplicate profile IDs")
    return sorted(profiles, key=lambda p: (p.get("category", ""), p.get("name", "")))
