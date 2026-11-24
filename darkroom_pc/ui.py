"""Small Tkinter desktop front end for Darkroom PC."""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import queue
import tkinter as tk
from tkinter import ttk, filedialog, messagebox
from typing import Any

from PIL import Image, ImageTk

from .profiles import load_profiles
from .processor import (
    SUPPORTED_EXTENSIONS,
    develop_array,
    develop_file,
    is_supported_image,
    load_rgb,
    rawpy,
    area_resample_rgb,
    android_output_seed,
    half_pixel_dimensions,
)


class DarkroomApp:
    BG = "#17191d"
    PANEL = "#22262c"
    PANEL_ALT = "#2a3038"
    TEXT = "#eceff3"
    MUTED = "#a8b0bb"
    ACCENT = "#d1a45c"

    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Darkroom PC — Film Lab")
        self.root.geometry("1280x800")
        self.root.minsize(1050, 680)
        self.profiles = load_profiles()
        self.profile_by_id = {p["id"]: p for p in self.profiles}
        self.profile_display = {
            p["id"]: f"[{p.get('category', 'Film')}]  {p['name']}" for p in self.profiles
        }
        self.display_to_id = {v: k for k, v in self.profile_display.items()}
        self.jobs: list[dict[str, str]] = []
        self.selected_index: int | None = None
        self.output_folder = Path.home() / "Pictures" / "Darkroom Exports"
        self.busy = False
        self.preview_token = 0
        self.executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix="darkroom")
        self.events: queue.Queue[tuple[Any, ...]] = queue.Queue()
        self.original_photo: ImageTk.PhotoImage | None = None
        self.developed_photo: ImageTk.PhotoImage | None = None
        self._build_style()
        self._build_ui()
        self._update_output_label()
        self._set_status(self._startup_status())
        self.root.protocol("WM_DELETE_WINDOW", self._close)
        self.root.after(100, self._poll_events)

    def _build_style(self) -> None:
        self.root.configure(bg=self.BG)
        style = ttk.Style(self.root)
        try:
            style.theme_use("clam")
        except tk.TclError:
            pass
        style.configure("TFrame", background=self.BG)
        style.configure("Panel.TFrame", background=self.PANEL)
        style.configure("Alt.TFrame", background=self.PANEL_ALT)
        style.configure("TLabel", background=self.BG, foreground=self.TEXT, font=("Segoe UI", 10))
        style.configure("Panel.TLabel", background=self.PANEL, foreground=self.TEXT, font=("Segoe UI", 10))
        style.configure("Muted.TLabel", background=self.BG, foreground=self.MUTED, font=("Segoe UI", 9))
        style.configure("PanelMuted.TLabel", background=self.PANEL, foreground=self.MUTED, font=("Segoe UI", 9))
        style.configure("Title.TLabel", background=self.BG, foreground=self.TEXT, font=("Segoe UI", 20, "bold"))
        style.configure("Accent.TButton", font=("Segoe UI", 10, "bold"), padding=(12, 8))
        style.map("Accent.TButton", background=[("active", "#e2b66d"), ("!disabled", self.ACCENT)], foreground=[("!disabled", "#17191d")])
        style.configure("TButton", font=("Segoe UI", 9), padding=(9, 6))
        style.configure("TCombobox", fieldbackground=self.PANEL_ALT, background=self.PANEL_ALT, foreground=self.TEXT, arrowcolor=self.TEXT)
        style.configure("TProgressbar", troughcolor=self.PANEL_ALT, background=self.ACCENT)
        style.configure("Treeview", background=self.PANEL, fieldbackground=self.PANEL, foreground=self.TEXT, rowheight=28)

    def _build_ui(self) -> None:
        outer = ttk.Frame(self.root, padding=(16, 12, 16, 10))
        outer.pack(fill="both", expand=True)

        header = ttk.Frame(outer)
        header.pack(fill="x", pady=(0, 12))
        ttk.Label(header, text="DARKROOM", style="Title.TLabel").pack(side="left")
        ttk.Label(header, text="PC FILM LAB   /   JPEG + RAW", style="Muted.TLabel").pack(side="left", padx=(14, 0), pady=(8, 0))
        header_buttons = ttk.Frame(header)
        header_buttons.pack(side="right")
        ttk.Button(header_buttons, text="＋ Add photos", command=self.add_photos).pack(side="left", padx=4)
        ttk.Button(header_buttons, text="＋ Add folder", command=self.add_folder).pack(side="left", padx=4)
        ttk.Button(header_buttons, text="Output folder", command=self.choose_output).pack(side="left", padx=4)

        work = ttk.Panedwindow(outer, orient="horizontal")
        work.pack(fill="both", expand=True)

        # Left: photo roll
        left = ttk.Frame(work, style="Panel.TFrame", padding=12, width=250)
        work.add(left, weight=1)
        ttk.Label(left, text="YOUR ROLL", style="Panel.TLabel", font=("Segoe UI", 10, "bold")).pack(anchor="w")
        self.photo_count_var = tk.StringVar(value="0 photos")
        ttk.Label(left, textvariable=self.photo_count_var, style="PanelMuted.TLabel").pack(anchor="w", pady=(2, 8))
        list_frame = ttk.Frame(left, style="Panel.TFrame")
        list_frame.pack(fill="both", expand=True)
        self.photo_list = tk.Listbox(
            list_frame, selectmode=tk.SINGLE, activestyle="none", bg=self.PANEL_ALT,
            fg=self.TEXT, selectbackground="#765d39", selectforeground="#ffffff",
            relief="flat", borderwidth=0, highlightthickness=0,
            font=("Segoe UI", 9), exportselection=False,
        )
        self.photo_list.pack(side="left", fill="both", expand=True)
        list_scroll = ttk.Scrollbar(list_frame, orient="vertical", command=self.photo_list.yview)
        list_scroll.pack(side="right", fill="y")
        self.photo_list.configure(yscrollcommand=list_scroll.set)
        self.photo_list.bind("<<ListboxSelect>>", self._on_select_photo)
        list_actions = ttk.Frame(left, style="Panel.TFrame")
        list_actions.pack(fill="x", pady=(9, 0))
        ttk.Button(list_actions, text="Remove", command=self.remove_selected).pack(side="left")
        ttk.Button(list_actions, text="Clear roll", command=self.clear_roll).pack(side="right")

        # Center: before/after preview
        center = ttk.Frame(work, style="Panel.TFrame", padding=12)
        work.add(center, weight=4)
        center_header = ttk.Frame(center, style="Panel.TFrame")
        center_header.pack(fill="x", pady=(0, 8))
        self.selected_name_var = tk.StringVar(value="Add JPEG or RAW files to begin")
        ttk.Label(center_header, textvariable=self.selected_name_var, style="Panel.TLabel", font=("Segoe UI", 10, "bold")).pack(side="left")
        self.preview_profile_var = tk.StringVar(value="No film selected")
        ttk.Label(center_header, textvariable=self.preview_profile_var, style="PanelMuted.TLabel").pack(side="right")
        previews = ttk.Frame(center, style="Panel.TFrame")
        previews.pack(fill="both", expand=True)
        previews.columnconfigure(0, weight=1)
        previews.columnconfigure(1, weight=1)
        previews.rowconfigure(0, weight=1)
        before = ttk.Frame(previews, style="Alt.TFrame", padding=7)
        after = ttk.Frame(previews, style="Alt.TFrame", padding=7)
        before.grid(row=0, column=0, sticky="nsew", padx=(0, 5))
        after.grid(row=0, column=1, sticky="nsew", padx=(5, 0))
        ttk.Label(before, text="ORIGINAL", style="PanelMuted.TLabel").pack(anchor="w", pady=(0, 5))
        ttk.Label(after, text="FILM LOOK", style="PanelMuted.TLabel").pack(anchor="w", pady=(0, 5))
        self.original_label = tk.Label(before, text="No image", bg="#15171a", fg=self.MUTED, font=("Segoe UI", 11))
        self.original_label.pack(fill="both", expand=True)
        self.developed_label = tk.Label(after, text="Preview appears here", bg="#15171a", fg=self.MUTED, font=("Segoe UI", 11))
        self.developed_label.pack(fill="both", expand=True)
        ttk.Label(center, text="Spectral profiles are RGB-derived simulations; a normal JPEG cannot contain recovered near-infrared data.", style="PanelMuted.TLabel", wraplength=700).pack(anchor="w", pady=(9, 0))

        # Right: per-image and global film assignment
        right = ttk.Frame(work, style="Panel.TFrame", padding=12, width=280)
        work.add(right, weight=2)
        ttk.Label(right, text="FILM STOCK", style="Panel.TLabel", font=("Segoe UI", 10, "bold")).pack(anchor="w")
        ttk.Label(right, text="Choose a look for the selected photo.", style="PanelMuted.TLabel", wraplength=250).pack(anchor="w", pady=(3, 10))
        self.profile_var = tk.StringVar(value=self.profile_display.get("portra400", self.profile_display[self.profiles[0]["id"]]))
        self.profile_combo = ttk.Combobox(right, textvariable=self.profile_var, values=[self.profile_display[p["id"]] for p in self.profiles], state="readonly")
        self.profile_combo.pack(fill="x")
        self.profile_description = tk.StringVar(value="Soft pastel colour, gentle skin tones")
        ttk.Label(right, textvariable=self.profile_description, style="PanelMuted.TLabel", wraplength=250).pack(anchor="w", pady=(6, 10))
        self.profile_combo.bind("<<ComboboxSelected>>", self._on_profile_choice)
        ttk.Button(right, text="Assign to selected photo", command=self.assign_selected).pack(fill="x", pady=(0, 7))
        ttk.Button(right, text="Apply this film to ALL photos", command=self.assign_all).pack(fill="x")

        ttk.Separator(right).pack(fill="x", pady=14)
        ttk.Label(right, text="EXPORT", style="Panel.TLabel", font=("Segoe UI", 10, "bold")).pack(anchor="w")
        self.output_label = tk.StringVar()
        ttk.Label(right, textvariable=self.output_label, style="PanelMuted.TLabel", wraplength=250).pack(anchor="w", pady=(5, 10))
        self.quality_var = tk.IntVar(value=92)
        quality_row = ttk.Frame(right, style="Panel.TFrame")
        quality_row.pack(fill="x", pady=(0, 10))
        ttk.Label(quality_row, text="JPEG quality", style="Panel.TLabel").pack(side="left")
        ttk.Label(quality_row, textvariable=self.quality_var, style="Panel.TLabel").pack(side="right")
        quality = ttk.Scale(right, from_=85, to=100, orient="horizontal", command=self._quality_changed)
        quality.set(92)
        quality.pack(fill="x", pady=(0, 12))
        resolution_row = ttk.Frame(right, style="Panel.TFrame")
        resolution_row.pack(fill="x", pady=(0, 12))
        ttk.Label(resolution_row, text="Export resolution", style="Panel.TLabel").pack(anchor="w", pady=(0, 5))
        self.resolution_var = tk.StringVar(value="50% of source pixels (Android default)")
        self.resolution_combo = ttk.Combobox(
            resolution_row, textvariable=self.resolution_var,
            values=["Full resolution", "50% of source pixels (Android default)"],
            state="readonly",
        )
        self.resolution_combo.pack(fill="x")
        self.resolution_combo.bind("<<ComboboxSelected>>", self._on_resolution_choice)
        self.export_selected_btn = ttk.Button(right, text="Develop selected", style="Accent.TButton", command=self.develop_selected)
        self.export_selected_btn.pack(fill="x", pady=(0, 7))
        self.export_all_btn = ttk.Button(right, text="Develop ALL photos", command=self.develop_all)
        self.export_all_btn.pack(fill="x")
        ttk.Label(right, text="Exports are new JPEG files. Original JPEG and RAW files are never overwritten.", style="PanelMuted.TLabel", wraplength=250).pack(anchor="w", pady=(12, 0))

        footer = ttk.Frame(outer)
        footer.pack(fill="x", pady=(10, 0))
        self.status_var = tk.StringVar(value="Ready")
        ttk.Label(footer, textvariable=self.status_var, style="Muted.TLabel").pack(side="left", fill="x", expand=True)
        self.progress = ttk.Progressbar(footer, orient="horizontal", mode="determinate", length=220)
        self.progress.pack(side="right")

    def _startup_status(self) -> str:
        raw_state = "RAW decoder ready" if rawpy is not None else "RAW decoder not installed — JPEG works; install requirements for RAW support"
        return f"Ready · {len(self.profiles)} film stocks · {raw_state}"

    def _set_status(self, message: str) -> None:
        self.status_var.set(message)

    def _update_output_label(self) -> None:
        self.output_label.set(str(self.output_folder))

    def _quality_changed(self, value: str) -> None:
        self.quality_var.set(int(round(float(value))))

    def _on_resolution_choice(self, _event: Any = None) -> None:
        if self.selected_index is None or self.selected_index >= len(self.jobs):
            return
        job = self.jobs[self.selected_index]
        profile = self.profile_by_id[job["profile_id"]]
        self._load_preview(self.selected_index, Path(job["path"]), profile)

    def _chosen_profile_id(self) -> str:
        return self.display_to_id.get(self.profile_var.get(), "portra400")

    def _on_profile_choice(self, _event: Any = None) -> None:
        profile = self.profile_by_id.get(self._chosen_profile_id())
        if profile:
            self.profile_description.set(profile.get("description", ""))
            self.preview_profile_var.set(profile["name"])

    def add_photos(self) -> None:
        filetypes = [
            ("Supported photos", " ".join(f"*{e}" for e in sorted(SUPPORTED_EXTENSIONS))),
            ("All files", "*.*"),
        ]
        paths = filedialog.askopenfilenames(title="Add photos", filetypes=filetypes)
        self._add_paths(paths)

    def add_folder(self) -> None:
        folder = filedialog.askdirectory(title="Choose a folder containing photos")
        if not folder:
            return
        paths = sorted(str(p) for p in Path(folder).rglob("*") if p.is_file() and is_supported_image(p))
        self._add_paths(paths)

    def _add_paths(self, paths: Any) -> None:
        existing = {j["path"] for j in self.jobs}
        added = 0
        for value in paths:
            path = str(Path(value).resolve())
            if path in existing or not is_supported_image(path):
                continue
            self.jobs.append({"path": path, "profile_id": "portra400" if "portra400" in self.profile_by_id else self.profiles[0]["id"]})
            existing.add(path)
            added += 1
        self._refresh_photo_list()
        self._set_status(f"Added {added} photo(s). Select an image and choose its film stock.")
        if added and self.selected_index is None:
            self.photo_list.selection_clear(0, tk.END)
            self.photo_list.selection_set(0)
            self.photo_list.event_generate("<<ListboxSelect>>")

    def _refresh_photo_list(self) -> None:
        self.photo_list.delete(0, tk.END)
        for job in self.jobs:
            p = Path(job["path"])
            profile = self.profile_by_id[job["profile_id"]]
            self.photo_list.insert(tk.END, f"{p.name}  ·  {profile['name']}")
        self.photo_count_var.set(f"{len(self.jobs)} photo(s)")
        if self.jobs and self.selected_index is not None and self.selected_index < len(self.jobs):
            self.photo_list.selection_set(self.selected_index)

    def _on_select_photo(self, _event: Any = None) -> None:
        selection = self.photo_list.curselection()
        if not selection:
            return
        index = int(selection[0])
        self.selected_index = index
        job = self.jobs[index]
        path = Path(job["path"])
        profile = self.profile_by_id[job["profile_id"]]
        self.selected_name_var.set(path.name)
        self.preview_profile_var.set(profile["name"])
        self.profile_var.set(self.profile_display[profile["id"]])
        self.profile_description.set(profile.get("description", ""))
        self._load_preview(index, path, profile)

    def _load_preview(self, index: int, path: Path, profile: dict[str, Any]) -> None:
        self.preview_token += 1
        token = self.preview_token
        full_resolution = self.resolution_var.get() == "Full resolution"
        self._set_status(f"Rendering preview: {path.name} …")

        def task() -> None:
            try:
                original, _meta = load_rgb(path, max_edge=1400)
                working = original
                if not full_resolution:
                    working = area_resample_rgb(original, *half_pixel_dimensions(original.shape[1], original.shape[0]))
                developed = develop_array(working, profile, seed=android_output_seed(path), halation_source=original)
                self.events.put(("preview", token, index, original, developed, None))
            except Exception as exc:
                self.events.put(("preview", token, index, None, None, str(exc)))
        self.executor.submit(task)

    def _show_preview_image(self, label: tk.Label, array: np.ndarray, keep: str) -> None:
        image = Image.fromarray(array, mode="RGB")
        image.thumbnail((510, 585), Image.Resampling.LANCZOS)
        photo = ImageTk.PhotoImage(image)
        label.configure(image=photo, text="")
        if keep == "original":
            self.original_photo = photo
        else:
            self.developed_photo = photo

    def assign_selected(self) -> None:
        if self.selected_index is None or not self.jobs:
            messagebox.showinfo("Select a photo", "Add and select a photo first.")
            return
        profile_id = self._chosen_profile_id()
        self.jobs[self.selected_index]["profile_id"] = profile_id
        self._refresh_photo_list()
        profile = self.profile_by_id[profile_id]
        self.preview_profile_var.set(profile["name"])
        self.profile_description.set(profile.get("description", ""))
        self._load_preview(self.selected_index, Path(self.jobs[self.selected_index]["path"]), profile)

    def assign_all(self) -> None:
        if not self.jobs:
            messagebox.showinfo("No photos", "Add photos before applying a global film stock.")
            return
        profile_id = self._chosen_profile_id()
        for job in self.jobs:
            job["profile_id"] = profile_id
        self._refresh_photo_list()
        profile = self.profile_by_id[profile_id]
        self._set_status(f"Applied {profile['name']} to all {len(self.jobs)} photo(s).")
        if self.selected_index is not None:
            self._load_preview(self.selected_index, Path(self.jobs[self.selected_index]["path"]), profile)

    def remove_selected(self) -> None:
        if self.selected_index is None:
            return
        del self.jobs[self.selected_index]
        self.selected_index = None
        self._refresh_photo_list()
        self._clear_previews()
        self.selected_name_var.set("Select another photo")
        self.preview_profile_var.set("No film selected")
        self._set_status("Removed selected photo from the roll. The source file was not deleted.")

    def clear_roll(self) -> None:
        if not self.jobs:
            return
        if not messagebox.askyesno("Clear roll", "Remove all imported photos from this session? Source files will not be deleted."):
            return
        self.jobs.clear()
        self.selected_index = None
        self._refresh_photo_list()
        self._clear_previews()
        self.selected_name_var.set("Add JPEG or RAW files to begin")
        self.preview_profile_var.set("No film selected")
        self._set_status("Roll cleared. Your original files are untouched.")

    def _clear_previews(self) -> None:
        self.original_label.configure(image="", text="No image")
        self.developed_label.configure(image="", text="Preview appears here")
        self.original_photo = None
        self.developed_photo = None

    def choose_output(self) -> None:
        folder = filedialog.askdirectory(title="Choose export folder", initialdir=str(self.output_folder if self.output_folder.exists() else Path.home()))
        if folder:
            self.output_folder = Path(folder)
            self._update_output_label()

    def develop_selected(self) -> None:
        if self.selected_index is None or not self.jobs:
            messagebox.showinfo("Select a photo", "Add and select a photo first.")
            return
        self._start_export([self.selected_index])

    def develop_all(self) -> None:
        if not self.jobs:
            messagebox.showinfo("No photos", "Add JPEG or RAW files before exporting.")
            return
        self._start_export(list(range(len(self.jobs))))

    def _start_export(self, indices: list[int]) -> None:
        if self.busy:
            return
        self.busy = True
        self.export_selected_btn.configure(state="disabled")
        self.export_all_btn.configure(state="disabled")
        self.progress.configure(maximum=len(indices), value=0)
        self._set_status(f"Developing {len(indices)} photo(s)…")
        snapshot = [(self.jobs[i]["path"], self.profile_by_id[self.jobs[i]["profile_id"]]) for i in indices]
        output_folder = self.output_folder
        quality = self.quality_var.get()
        full_resolution = self.resolution_var.get() == "Full resolution"

        def task() -> None:
            successes: list[str] = []
            failures: list[str] = []
            output_folder.mkdir(parents=True, exist_ok=True)
            for done, (source_str, profile) in enumerate(snapshot, 1):
                source = Path(source_str)
                base = f"{source.stem}_Darkroom_{profile['id']}"
                destination = output_folder / f"{base}.jpg"
                suffix = 1
                while destination.exists():
                    destination = output_folder / f"{base}_{suffix:02d}.jpg"
                    suffix += 1
                try:
                    develop_file(source, destination, profile, quality=quality, full_resolution=full_resolution)
                    successes.append(str(destination))
                    self.events.put(("export_progress", done, len(snapshot), source.name, profile["name"]))
                except Exception as exc:
                    failures.append(f"{source.name}: {exc}")
                    self.events.put(("export_progress", done, len(snapshot), source.name, "FAILED"))
            self.events.put(("export_done", successes, failures))
        self.executor.submit(task)

    def _poll_events(self) -> None:
        try:
            while True:
                message = self.events.get_nowait()
                kind = message[0]
                if kind == "preview":
                    _, token, index, original, developed, error = message
                    if token != self.preview_token or index != self.selected_index:
                        continue
                    if error:
                        self._clear_previews()
                        self._set_status(f"Preview error: {error}")
                        continue
                    self._show_preview_image(self.original_label, original, "original")
                    self._show_preview_image(self.developed_label, developed, "developed")
                    self._set_status(f"Preview ready · {self.profile_by_id[self.jobs[index]['profile_id']]['name']}")
                elif kind == "export_progress":
                    _, done, total, filename, profile_name = message
                    self.progress.configure(maximum=total, value=done)
                    self._set_status(f"{done}/{total} · {filename} → {profile_name}")
                elif kind == "export_done":
                    _, successes, failures = message
                    self.busy = False
                    self.export_selected_btn.configure(state="normal")
                    self.export_all_btn.configure(state="normal")
                    self.progress.configure(value=len(successes) + len(failures))
                    self._set_status(f"Finished · {len(successes)} exported · {len(failures)} failed · {self.output_folder}")
                    if failures:
                        details = "\n".join(failures[:8])
                        if len(failures) > 8:
                            details += f"\n…and {len(failures) - 8} more"
                        messagebox.showwarning("Export finished with errors", f"Exported {len(successes)} photo(s).\n\nProblems:\n{details}")
                    else:
                        messagebox.showinfo("Export complete", f"Successfully developed {len(successes)} photo(s).\n\nSaved to:\n{self.output_folder}")
        except queue.Empty:
            pass
        self.root.after(100, self._poll_events)

    def _close(self) -> None:
        self.executor.shutdown(wait=False, cancel_futures=True)
        self.root.destroy()


def launch() -> None:
    root = tk.Tk()
    DarkroomApp(root)
    root.mainloop()
