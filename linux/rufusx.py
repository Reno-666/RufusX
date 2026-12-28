#!/usr/bin/env python3
"""RufusX Linux — Ứng dụng tạo USB khởi động & cứu hộ máy tính bằng GTK4 + Libadwaita."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import threading
import webbrowser
from datetime import datetime

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gdk, Gio, GLib, Gtk  # noqa: E402

ROOT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(ROOT_DIR)
HELPER_PATH = os.path.join(ROOT_DIR, "engine", "flash_helper.py")
CSS_PATH = os.path.join(ROOT_DIR, "ui", "style.css")
UEFI_NTFS_PATH = next(
    (
        p
        for p in (
            os.path.join(ROOT_DIR, "assets", "uefi-ntfs.img"),
            os.path.join(REPO_ROOT, "assets", "uefi-ntfs.img"),
            "/usr/share/rufusx/assets/uefi-ntfs.img",
        )
        if os.path.isfile(p)
    ),
    "",
)
ICON_PATH = next(
    (
        p
        for p in (
            os.path.join(ROOT_DIR, "assets", "icons", "rufusx-64.png"),
            os.path.join(REPO_ROOT, "assets", "icons", "rufusx-64.png"),
            "/usr/share/icons/hicolor/scalable/apps/rufusx.svg",
        )
        if os.path.isfile(p)
    ),
    "",
)

from engine.device_manager import UsbDevice, list_usb_devices  # noqa: E402
from engine.iso_inspector import ImageInfo, compute_checksums, format_bytes, inspect_image  # noqa: E402
from engine.rescue_catalog import RESCUE_CATALOG  # noqa: E402


def format_eta(seconds: int) -> str:
    if seconds < 0:
        return "--:--"
    mins, secs = divmod(seconds, 60)
    hrs, mins = divmod(mins, 60)
    if hrs > 0:
        return f"{hrs:02d}:{mins:02d}:{secs:02d}"
    return f"{mins:02d}:{secs:02d}"


class RufusXWindow(Adw.ApplicationWindow):
    def __init__(self, app: Adw.Application) -> None:
        super().__init__(application=app, title="RufusX — Tạo USB Cứu Hộ")
        self.set_default_size(860, 740)
        self.set_size_request(560, 580)

        self.devices: list[UsbDevice] = []
        self._last_device_sigs: list[tuple] = []
        self.selected_image: ImageInfo | None = None
        self.active_proc: subprocess.Popen[str] | None = None
        self.is_busy = False
        self.dark_mode = True
        self.logs: list[str] = []

        self._apply_theme_class()
        self._build_ui()
        self._setup_usb_hotplug_monitor()
        self.refresh_devices(force=True)
        self.append_log("Khởi động RufusX Linux (tự động theo dõi cắm/rút USB).")

    def _setup_usb_hotplug_monitor(self) -> None:
        """Tự động phát hiện ngay khi người dùng cắm/rút USB (kể cả USB chứa Windows/Linux)."""
        self._vol_monitor = Gio.VolumeMonitor.get()
        for sig in ("drive-connected", "drive-disconnected", "drive-changed", "volume-added", "volume-removed"):
            self._vol_monitor.connect(sig, lambda *_a: self._schedule_hotplug_refresh())
        # Poll nhẹ mỗi 2 giây khi không bận để bắt cả USB không phát sự kiện volume (ví dụ USB đã xóa phân vùng)
        GLib.timeout_add_seconds(2, self._on_usb_poll_tick)

        # Phím tắt F5 làm mới nhanh
        key_ctrl = Gtk.EventControllerKey()
        key_ctrl.connect("key-pressed", self._on_key_pressed)
        self.add_controller(key_ctrl)

    def _on_key_pressed(self, _ctrl: Gtk.EventControllerKey, keyval: int, _keycode: int, _state: Gdk.ModifierType) -> bool:
        if keyval == Gdk.KEY_F5 and not self.is_busy:
            self.refresh_devices(force=True)
            return True
        return False

    def _schedule_hotplug_refresh(self) -> None:
        if self.is_busy:
            return
        # Đợi ngắn 600ms để kernel hoàn tất đọc bảng phân vùng USB mới cắm (đặc biệt USB Windows 2 phân vùng)
        GLib.timeout_add(600, lambda: (self.refresh_devices(force=False), False)[1])

    def _on_usb_poll_tick(self) -> bool:
        if not self.is_busy:
            self.refresh_devices(force=False)
        return True

    def _apply_theme_class(self) -> None:
        mgr = Adw.StyleManager.get_default()
        if self.dark_mode:
            mgr.set_color_scheme(Adw.ColorScheme.FORCE_DARK)
            self.remove_css_class("rufusx-light")
            self.add_css_class("rufusx-dark")
        else:
            mgr.set_color_scheme(Adw.ColorScheme.FORCE_LIGHT)
            self.remove_css_class("rufusx-dark")
            self.add_css_class("rufusx-light")

    def _build_ui(self) -> None:
        self.toast_overlay = Adw.ToastOverlay()
        toolbar_view = Adw.ToolbarView()

        # HeaderBar sạch với icon vector RufusX + ViewSwitcher
        header = Adw.HeaderBar()
        brand_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        if os.path.isfile(ICON_PATH):
            logo = Gtk.Image.new_from_file(ICON_PATH)
            logo.set_pixel_size(26)
            brand_box.append(logo)
        title_lbl = Gtk.Label(label="RufusX")
        title_lbl.add_css_class("title-3")
        brand_box.append(title_lbl)
        header.pack_start(brand_box)

        self.stack = Adw.ViewStack()
        switcher = Adw.ViewSwitcher(stack=self.stack, policy=Adw.ViewSwitcherPolicy.WIDE)
        header.set_title_widget(switcher)

        # Các nút công cụ góc phải (dùng vector symbolic icons chuẩn, không emoji)
        self.btn_refresh = Gtk.Button(icon_name="view-refresh-symbolic", tooltip_text="Làm mới danh sách USB (F5)")
        self.btn_refresh.connect("clicked", lambda *_: self.refresh_devices(force=True))
        header.pack_end(self.btn_refresh)

        self.btn_theme = Gtk.Button(icon_name="weather-clear-night-symbolic", tooltip_text="Chuyển giao diện Sáng / Tối")
        self.btn_theme.connect("clicked", self._on_toggle_theme)
        header.pack_end(self.btn_theme)

        self.btn_log = Gtk.Button(icon_name="utilities-terminal-symbolic", tooltip_text="Xem nhật ký kỹ thuật (Log)")
        self.btn_log.connect("clicked", self._on_open_log_dialog)
        header.pack_end(self.btn_log)

        toolbar_view.add_top_bar(header)

        # 3 trang chính
        self.stack.add_titled_with_icon(self._build_flash_page(), "flash", "Ghi ISO", "media-removable-symbolic")
        self.stack.add_titled_with_icon(self._build_tools_page(), "tools", "Công cụ USB", "applications-system-symbolic")
        self.stack.add_titled_with_icon(self._build_rescue_page(), "rescue", "Kho ISO Cứu Hộ", "security-high-symbolic")

        toolbar_view.set_content(self.stack)
        self.toast_overlay.set_child(toolbar_view)
        self.set_content(self.toast_overlay)

    # ── Trang 1: Ghi ISO ────────────────────────────────────────────────────────
    def _build_flash_page(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow(vexpand=True)
        clamp = Adw.Clamp(maximum_size=760, margin_top=16, margin_bottom=24, margin_start=16, margin_end=16)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=16)

        # Dải trạng thái an toàn trên cùng
        status_strip = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        status_strip.add_css_class("rufusx-status-strip")
        shield_icon = Gtk.Image.new_from_icon_name("security-high-symbolic")
        shield_icon.set_pixel_size(20)
        status_strip.append(shield_icon)
        self.lbl_safety = Gtk.Label(
            label="Khóa an toàn đang bật: ổ đĩa chứa hệ điều hành Linux tự động bị ẩn và chặn ghi.",
            xalign=0,
            wrap=True,
            hexpand=True,
        )
        status_strip.append(self.lbl_safety)
        box.append(status_strip)

        # Nhóm 1: Thiết bị USB đích
        grp_usb = Adw.PreferencesGroup(title="1. Thiết bị USB đích")
        btn_inline_refresh = Gtk.Button(label="Quét lại USB")
        btn_inline_refresh.set_icon_name("view-refresh-symbolic")
        btn_inline_refresh.connect("clicked", lambda *_: self.refresh_devices(force=True))
        grp_usb.set_header_suffix(btn_inline_refresh)

        self.usb_model = Gtk.StringList.new(["Đang quét thiết bị USB..."])
        self.row_usb = Adw.ComboRow(title="Ổ đĩa USB", subtitle="Tự động phát hiện ngay khi bạn cắm USB vào máy", model=self.usb_model)
        self.row_usb.connect("notify::selected", lambda *_: self._update_action_state())
        grp_usb.add(self.row_usb)

        self.row_fixed_usb = Adw.SwitchRow(
            title="Hiện ổ cứng gắn ngoài USB cố định (> 256 GB)",
            subtitle="Tương đương tùy chọn nâng cao trong Rufus (vẫn chặn tuyệt đối ổ hệ thống)",
        )
        self.row_fixed_usb.connect("notify::active", lambda *_: self.refresh_devices(force=True))
        grp_usb.add(self.row_fixed_usb)
        box.append(grp_usb)

        # Nhóm 2: Tệp ảnh ISO / IMG
        grp_iso = Adw.PreferencesGroup(title="2. Nguồn tệp ISO / IMG")
        self.row_iso = Adw.ActionRow(
            title="Chưa chọn tệp ảnh",
            subtitle="Hỗ trợ .iso, .img, .raw, .bin và tệp nén trực tiếp .gz, .xz, .zst, .bz2",
        )
        btn_pick = Gtk.Button(label="Chọn tệp ISO", valign=Gtk.Align.CENTER)
        btn_pick.add_css_class("suggested-action")
        btn_pick.connect("clicked", self._on_pick_iso)
        self.row_iso.add_suffix(btn_pick)
        grp_iso.add(self.row_iso)

        # Thanh huy hiệu phân tích ISO + nút kiểm tra SHA-256
        self.iso_meta_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8, margin_top=4)
        self.iso_meta_box.set_visible(False)
        box.append(grp_iso)
        box.append(self.iso_meta_box)

        self.iso_warning_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        self.iso_warning_box.add_css_class("rufusx-warning-box")
        self.iso_warning_box.set_visible(False)
        warn_icon = Gtk.Image.new_from_icon_name("dialog-warning-symbolic")
        self.lbl_iso_warning = Gtk.Label(xalign=0, wrap=True, hexpand=True)
        self.iso_warning_box.append(warn_icon)
        self.iso_warning_box.append(self.lbl_iso_warning)
        box.append(self.iso_warning_box)

        # Nhóm 3: Tùy chọn ghi & định dạng
        grp_opts = Adw.PreferencesGroup(title="3. Chế độ ghi & Cấu hình khởi động")
        self.mode_model = Gtk.StringList.new(
            [
                "Chế độ DD / Raw (Linux ISO, Android-x86/BlissOS, Rescue, Ventoy, .img)",
                "Chế độ Windows / ISO UEFI:NTFS chuẩn Rufus (Boot được Windows 7/10/11)",
            ]
        )
        self.row_mode = Adw.ComboRow(title="Chế độ ghi", model=self.mode_model)
        self.row_mode.connect("notify::selected", self._on_mode_changed)
        grp_opts.add(self.row_mode)

        self.scheme_model = Gtk.StringList.new(["GPT (UEFI hiện đại)", "MBR (BIOS cũ / UEFI-CSM)"])
        self.row_scheme = Adw.ComboRow(title="Sơ đồ phân vùng", model=self.scheme_model)
        grp_opts.add(self.row_scheme)

        self.fs_model = Gtk.StringList.new(
            [
                "exFAT + UEFI:NTFS (Khuyên dùng Windows ISO > 4 GB, không cần ntfs-3g)",
                "NTFS + UEFI:NTFS (Chuẩn Rufus Windows, cần cài ntfs-3g)",
                "FAT32 (UEFI gốc / Secure Boot, giới hạn 4 GB/tệp trừ khi có wimsplit)",
            ]
        )
        self.row_fs = Adw.ComboRow(title="Hệ thống tệp", model=self.fs_model)
        grp_opts.add(self.row_fs)

        self.row_label = Adw.EntryRow(title="Nhãn ổ đĩa (Volume Label)", text="RUFUSX_BOOT")
        grp_opts.add(self.row_label)

        self.row_verify = Adw.SwitchRow(
            title="Xác minh SHA-256 sau khi ghi",
            subtitle="Đọc lại toàn bộ dữ liệu trên USB để đảm bảo không lỗi bit (chế độ DD)",
            active=True,
        )
        grp_opts.add(self.row_verify)

        # Tùy chỉnh Windows User Experience chuẩn Rufus 4.16
        self.exp_wue = Adw.ExpanderRow(
            title="Tùy chỉnh Windows User Experience (Rufus 4.16)",
            subtitle="Tự tạo autounattend.xml khi ghi Windows ISO ở chế độ ISO File-Copy",
        )
        self.row_wue_enable = Adw.SwitchRow(title="Bật tạo autounattend.xml", active=True)
        self.row_wue_req = Adw.SwitchRow(title="Bỏ qua yêu cầu TPM 2.0, Secure Boot & 4 GB RAM", active=True)
        self.row_wue_msa = Adw.SwitchRow(title="Bỏ qua bắt buộc tài khoản Microsoft Online", active=True)
        self.row_wue_privacy = Adw.SwitchRow(title="Tắt câu hỏi thu thập dữ liệu quyền riêng tư", active=True)
        self.row_wue_classic = Adw.SwitchRow(title="Khôi phục menu chuột phải cổ điển Windows 11", active=True)
        self.row_wue_user = Adw.EntryRow(title="Tên tài khoản cục bộ tùy chọn (để trống nếu tự nhập)")
        for r in (
            self.row_wue_enable,
            self.row_wue_req,
            self.row_wue_msa,
            self.row_wue_privacy,
            self.row_wue_classic,
            self.row_wue_user,
        ):
            self.exp_wue.add_row(r)
        grp_opts.add(self.exp_wue)
        box.append(grp_opts)

        # Khu vực tiến độ & nút CTA chính
        progress_card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        progress_card.add_css_class("rufusx-card")

        top_stat = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.lbl_stage = Gtk.Label(label="Sẵn sàng ghi USB cứu hộ.", xalign=0, hexpand=True)
        self.lbl_speed = Gtk.Label(label="0.0 MB/s · ETA --:--", xalign=1)
        self.lbl_speed.add_css_class("rufusx-tabular")
        self.lbl_speed.add_css_class("dim-label")
        top_stat.append(self.lbl_stage)
        top_stat.append(self.lbl_speed)
        progress_card.append(top_stat)

        self.progress_bar = Gtk.ProgressBar(show_text=True, text="0%")
        self.progress_bar.add_css_class("rufusx-progress")
        self.progress_bar.add_css_class("rufusx-tabular")
        progress_card.append(self.progress_bar)

        action_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12, margin_top=4)
        self.btn_checksum = Gtk.Button(label="Kiểm tra SHA-256")
        self.btn_checksum.connect("clicked", self._on_compute_checksum)
        self.btn_checksum.set_sensitive(False)
        action_row.append(self.btn_checksum)

        spacer = Gtk.Box(hexpand=True)
        action_row.append(spacer)

        self.btn_stop = Gtk.Button(label="Dừng khẩn cấp")
        self.btn_stop.add_css_class("rufusx-danger")
        self.btn_stop.set_visible(False)
        self.btn_stop.connect("clicked", self._on_cancel_task)
        action_row.append(self.btn_stop)

        self.btn_start = Gtk.Button(label="Bắt đầu ghi USB")
        self.btn_start.add_css_class("rufusx-cta")
        self.btn_start.connect("clicked", self._on_confirm_flash)
        action_row.append(self.btn_start)
        progress_card.append(action_row)
        box.append(progress_card)

        self._on_mode_changed()
        clamp.set_child(box)
        scroll.set_child(clamp)
        return scroll

    # ── Trang 2: Công cụ USB ────────────────────────────────────────────────────
    def _build_tools_page(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow(vexpand=True)
        clamp = Adw.Clamp(maximum_size=760, margin_top=16, margin_bottom=24, margin_start=16, margin_end=16)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=16)

        grp_fmt = Adw.PreferencesGroup(
            title="Cứu & Định dạng nhanh USB",
            description="Xóa sạch phân vùng Hybrid ISO/GPT lỗi và khôi phục USB về 1 phân vùng đầy dung lượng.",
        )
        self.fmt_scheme = Adw.ComboRow(
            title="Bảng phân vùng",
            model=Gtk.StringList.new(["GPT (Khuyên dùng)", "MBR (Tương thích rộng TV/BIOS cũ)"]),
        )
        self.fmt_fs = Adw.ComboRow(
            title="Định dạng mới",
            model=Gtk.StringList.new(["FAT32", "exFAT", "ext4 (Linux)"]),
        )
        self.fmt_label = Adw.EntryRow(title="Nhãn ổ đĩa mới", text="RUFUSX_USB")
        grp_fmt.add(self.fmt_scheme)
        grp_fmt.add(self.fmt_fs)
        grp_fmt.add(self.fmt_label)

        row_fmt_act = Adw.ActionRow(
            title="Thực hiện xóa sạch và định dạng USB đang chọn",
            subtitle="Áp dụng lên thiết bị USB được chọn ở tab Ghi ISO",
        )
        self.btn_format = Gtk.Button(label="Định dạng USB", valign=Gtk.Align.CENTER)
        self.btn_format.add_css_class("destructive-action")
        self.btn_format.connect("clicked", self._on_confirm_format)
        row_fmt_act.add_suffix(self.btn_format)
        grp_fmt.add(row_fmt_act)
        box.append(grp_fmt)

        grp_diag = Adw.PreferencesGroup(title="Chẩn đoán & An toàn phần cứng")
        row_bb = Adw.ActionRow(
            title="Quét lỗi khối (Bad Blocks — Chỉ đọc)",
            subtitle="Kiểm tra khả năng đọc tuần tự của USB mà không xóa dữ liệu đang có",
        )
        self.btn_badblocks = Gtk.Button(label="Bắt đầu quét", valign=Gtk.Align.CENTER)
        self.btn_badblocks.connect("clicked", self._on_run_badblocks)
        row_bb.add_suffix(self.btn_badblocks)
        grp_diag.add(row_bb)

        row_eject = Adw.ActionRow(
            title="Ngắt kết nối & tắt nguồn USB an toàn",
            subtitle="Gỡ phân vùng và ngắt điện cổng USB trước khi rút cắm sang máy tính hỏng",
        )
        self.btn_eject = Gtk.Button(label="Đẩy USB an toàn", valign=Gtk.Align.CENTER)
        self.btn_eject.connect("clicked", self._on_eject_usb)
        row_eject.add_suffix(self.btn_eject)
        grp_diag.add(row_eject)
        box.append(grp_diag)

        clamp.set_child(box)
        scroll.set_child(clamp)
        return scroll

    # ── Trang 3: Kho ISO Cứu Hộ ─────────────────────────────────────────────────
    def _build_rescue_page(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow(vexpand=True)
        clamp = Adw.Clamp(maximum_size=760, margin_top=16, margin_bottom=24, margin_start=16, margin_end=16)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=16)

        grp = Adw.PreferencesGroup(
            title="Bộ sưu tập ISO Cứu Hộ Máy Tính Chính Chủ",
            description="Tải trực tiếp từ trang chủ chính thức khi cần cứu máy tính bị hỏng, sau đó chọn tệp vừa tải ở tab Ghi ISO.",
        )
        for item in RESCUE_CATALOG:
            row = Adw.ActionRow(
                title=f"{item.name}  ({item.size_hint})",
                subtitle=f"{item.category} · Khuyên dùng: {item.recommended_mode}\n{item.summary}",
            )
            btn = Gtk.Button(label="Mở trang tải", valign=Gtk.Align.CENTER)
            btn.connect("clicked", lambda _b, url=item.download_url: self._open_url(url))
            row.add_suffix(btn)
            grp.add(row)
        box.append(grp)

        clamp.set_child(box)
        scroll.set_child(clamp)
        return scroll

    # ── Xử lý thiết bị & tệp ISO ────────────────────────────────────────────────
    def refresh_devices(self, force: bool = True) -> None:
        include_fixed = self.row_fixed_usb.get_active()
        try:
            new_devices = list_usb_devices(include_fixed_usb=include_fixed)
        except Exception as exc:  # noqa: BLE001
            new_devices = []
            if force:
                self.append_log(f"Lỗi quét USB: {exc}")

        new_sigs = [d.signature for d in new_devices]
        if not force and new_sigs == self._last_device_sigs:
            return

        prev_path = self._current_device().path if self._current_device() else None
        self.devices = new_devices
        self._last_device_sigs = new_sigs

        labels = [d.display_name for d in self.devices] if self.devices else ["Chưa phát hiện thiết bị USB"]
        self.usb_model.splice(0, self.usb_model.get_n_items(), labels)

        # Giữ nguyên thiết bị người dùng đang chọn nếu vẫn đang cắm
        sel_idx = 0
        if prev_path:
            for i, d in enumerate(self.devices):
                if d.path == prev_path:
                    sel_idx = i
                    break
        self.row_usb.set_selected(sel_idx)
        self.row_usb.set_subtitle(
            f"Tìm thấy {len(self.devices)} thiết bị USB (tự động cập nhật khi cắm/rút)"
            if self.devices
            else "Hãy cắm USB vào máy — RufusX sẽ tự nhận diện ngay"
        )
        self._update_action_state()

    def _current_device(self) -> UsbDevice | None:
        if not self.devices:
            return None
        idx = self.row_usb.get_selected()
        if 0 <= idx < len(self.devices):
            return self.devices[idx]
        return None

    def _on_mode_changed(self, *_args: object) -> None:
        is_iso_mode = self.row_mode.get_selected() == 1
        self.row_scheme.set_visible(is_iso_mode)
        self.row_fs.set_visible(is_iso_mode)
        self.row_label.set_visible(is_iso_mode)
        self.exp_wue.set_visible(is_iso_mode)
        self.row_verify.set_visible(not is_iso_mode)

    def _on_pick_iso(self, *_args: object) -> None:
        dlg = Gtk.FileDialog(title="Chọn tệp ảnh ISO / IMG cứu hộ")
        flt = Gtk.FileFilter()
        flt.set_name("Tệp ảnh đĩa (*.iso, *.img, *.raw, *.gz, *.xz, *.zst)")
        for pat in ("*.iso", "*.ISO", "*.img", "*.IMG", "*.raw", "*.bin", "*.gz", "*.xz", "*.zst", "*.bz2"):
            flt.add_pattern(pat)
        all_flt = Gtk.FileFilter()
        all_flt.set_name("Tất cả tệp")
        all_flt.add_pattern("*")
        filters = Gio.ListStore.new(Gtk.FileFilter)
        filters.append(flt)
        filters.append(all_flt)
        dlg.set_filters(filters)
        dlg.open(self, None, self._on_iso_picked)

    def _on_iso_picked(self, dlg: Gtk.FileDialog, result: Gio.AsyncResult) -> None:
        try:
            gfile = dlg.open_finish(result)
        except GLib.Error:
            return
        if not gfile:
            return
        path = gfile.get_path()
        if not path:
            return
        self._load_iso_async(path)

    def _load_iso_async(self, path: str) -> None:
        self.lbl_stage.set_label("Đang phân tích cấu trúc tệp ISO...")

        def worker() -> None:
            try:
                info = inspect_image(path)
                GLib.idle_add(self._apply_image_info, info)
            except Exception as exc:  # noqa: BLE001
                GLib.idle_add(self._show_toast, f"Không đọc được tệp ảnh: {exc}")

        threading.Thread(target=worker, daemon=True).start()

    def _apply_image_info(self, info: ImageInfo) -> None:
        self.selected_image = info
        self.row_iso.set_title(info.filename)
        self.row_iso.set_subtitle(f"{info.size_human} · {info.path}")
        if info.volume_label:
            self.row_label.set_text(info.volume_label[:11])

        # Xóa badge cũ và tạo badge mới
        child = self.iso_meta_box.get_first_child()
        while child:
            nxt = child.get_next_sibling()
            self.iso_meta_box.remove(child)
            child = nxt

        badges: list[tuple[str, str]] = [(info.size_human, "rufusx-badge-blue")]
        if info.compression != "none":
            badges.append((f"Nén {info.compression.upper()} (Streaming)", "rufusx-badge-amber"))
        if info.is_windows_iso:
            badges.append(("Windows Installer ISO", "rufusx-badge-green"))
        if info.is_android_iso:
            badges.append(("Android-x86 / PC ISO", "rufusx-badge-green"))
        if info.is_hybrid_mbr or info.is_gpt:
            badges.append(("Hybrid Bootable", "rufusx-badge-green"))
        elif info.has_uefi_boot:
            badges.append(("UEFI Bootable", "rufusx-badge-green"))
        elif info.is_udf:
            badges.append(("UDF ISO", "rufusx-badge-blue"))
        elif info.is_iso9660:
            badges.append(("ISO-9660", "rufusx-badge-blue"))

        for text, cls in badges:
            lbl = Gtk.Label(label=text)
            lbl.add_css_class("rufusx-badge")
            lbl.add_css_class(cls)
            self.iso_meta_box.append(lbl)
        self.iso_meta_box.set_visible(True)

        if info.warnings:
            self.lbl_iso_warning.set_label("\n".join(info.warnings))
            self.iso_warning_box.set_visible(True)
        else:
            self.iso_warning_box.set_visible(False)

        # Tự chọn chế độ khuyến nghị & hệ thống tệp khả dụng tốt nhất
        if info.recommended_mode == "iso_uefi":
            self.row_mode.set_selected(1)
            if info.has_large_wim or info.is_windows_iso:
                has_ntfs = bool(shutil.which("mkfs.ntfs") or shutil.which("mkntfs"))
                has_exfat = bool(shutil.which("mkfs.exfat"))
                if has_exfat:
                    self.row_fs.set_selected(0)  # exFAT + UEFI:NTFS
                elif has_ntfs:
                    self.row_fs.set_selected(1)  # NTFS + UEFI:NTFS
                else:
                    self.row_fs.set_selected(2)  # FAT32
            else:
                self.row_fs.set_selected(2)
        else:
            self.row_mode.set_selected(0)

        self.lbl_stage.set_label("Đã phân tích xong tệp ảnh. Sẵn sàng ghi USB.")
        self.append_log(
            f"Đã nạp ảnh: {info.filename} ({info.size_human}) | Đề xuất: {info.recommended_mode}"
        )
        self._update_action_state()

    def _update_action_state(self) -> None:
        has_usb = self._current_device() is not None
        has_img = self.selected_image is not None
        self.btn_start.set_sensitive((not self.is_busy) and has_usb and has_img)
        self.btn_checksum.set_sensitive((not self.is_busy) and has_img)
        self.btn_format.set_sensitive((not self.is_busy) and has_usb)
        self.btn_badblocks.set_sensitive((not self.is_busy) and has_usb)
        self.btn_eject.set_sensitive((not self.is_busy) and has_usb)
        self.btn_stop.set_visible(self.is_busy)

    # ── Xác nhận & Thực thi ghi ─────────────────────────────────────────────────
    def _on_confirm_flash(self, *_args: object) -> None:
        dev = self._current_device()
        img = self.selected_image
        if not dev or not img:
            return
        if img.compression == "none" and img.size_bytes > dev.size_bytes:
            self._show_toast("Tệp ảnh lớn hơn dung lượng USB đích!")
            return

        mode_name = "DD / Raw" if self.row_mode.get_selected() == 0 else "ISO File-Copy (UEFI)"
        dlg = Adw.AlertDialog(
            heading="Cảnh báo: Toàn bộ dữ liệu trên USB sẽ bị xóa!",
            body=(
                f"Thiết bị đích: {dev.display_name}\n"
                f"Tệp nguồn: {img.filename} ({img.size_human})\n"
                f"Chế độ ghi: {mode_name}\n\n"
                "Hành động này không thể hoàn tác. Hãy kiểm tra đúng tên USB trước khi tiếp tục."
            ),
        )
        dlg.add_response("cancel", "Hủy bỏ")
        dlg.add_response("confirm", f"Xóa và ghi vào {dev.path}")
        dlg.set_response_appearance("confirm", Adw.ResponseAppearance.DESTRUCTIVE)
        dlg.set_default_response("cancel")
        dlg.set_close_response("cancel")
        dlg.connect("response", lambda _d, resp: self._start_flash(dev, img) if resp == "confirm" else None)
        dlg.present(self)

    def _start_flash(self, dev: UsbDevice, img: ImageInfo) -> None:
        if self.row_mode.get_selected() == 0:
            cmd = ["flash-dd", "--image", img.path, "--device", dev.path]
            if self.row_verify.get_active():
                cmd.append("--verify")
        else:
            scheme = "gpt" if self.row_scheme.get_selected() == 0 else "mbr"
            fs = ("exfat", "ntfs", "fat32")[self.row_fs.get_selected()]
            label = self.row_label.get_text().strip() or "RUFUSX_BOOT"
            cmd = [
                "flash-iso",
                "--image",
                img.path,
                "--device",
                dev.path,
                "--scheme",
                scheme,
                "--fs",
                fs,
                "--label",
                label,
            ]
            if UEFI_NTFS_PATH:
                cmd.extend(["--uefi-ntfs-img", UEFI_NTFS_PATH])
            if self.row_wue_enable.get_active():
                cmd.append("--enable-wue")
                if self.row_wue_req.get_active():
                    cmd.append("--wue-bypass-req")
                if self.row_wue_msa.get_active():
                    cmd.append("--wue-bypass-msa")
                if self.row_wue_privacy.get_active():
                    cmd.append("--wue-privacy")
                if self.row_wue_classic.get_active():
                    cmd.append("--wue-classic-menu")
                user = self.row_wue_user.get_text().strip()
                if user:
                    cmd.extend(["--wue-username", user])

        self._run_privileged_helper(cmd)

    def _on_confirm_format(self, *_args: object) -> None:
        dev = self._current_device()
        if not dev:
            return
        scheme = "gpt" if self.fmt_scheme.get_selected() == 0 else "mbr"
        fs = ("fat32", "exfat", "ext4")[self.fmt_fs.get_selected()]
        label = self.fmt_label.get_text().strip() or "RUFUSX_USB"

        dlg = Adw.AlertDialog(
            heading="Xác nhận xóa sạch & định dạng USB?",
            body=(
                f"Thiết bị: {dev.display_name}\n"
                f"Phân vùng mới: {scheme.upper()} / {fs.upper()} (Nhãn: {label})\n\n"
                "Toàn bộ dữ liệu hiện tại trên USB sẽ bị xóa vĩnh viễn."
            ),
        )
        dlg.add_response("cancel", "Hủy bỏ")
        dlg.add_response("confirm", f"Định dạng {dev.path}")
        dlg.set_response_appearance("confirm", Adw.ResponseAppearance.DESTRUCTIVE)
        dlg.set_default_response("cancel")
        dlg.connect(
            "response",
            lambda _d, resp: self._run_privileged_helper(
                ["format", "--device", dev.path, "--scheme", scheme, "--fs", fs, "--label", label]
            )
            if resp == "confirm"
            else None,
        )
        dlg.present(self)

    def _on_run_badblocks(self, *_args: object) -> None:
        dev = self._current_device()
        if not dev:
            return
        self.stack.set_visible_child_name("flash")
        self._run_privileged_helper(["badblocks", "--device", dev.path])

    def _prepare_root_accessible_helper(self, helper_args: list[str]) -> tuple[str, list[str]]:
        """Khi chạy từ AppImage (FUSE mount), root không đọc được /tmp/.mount_*: sao chép tạm helper + uefi-ntfs.img."""
        if not ROOT_DIR.startswith("/tmp/.mount_") and not os.environ.get("APPDIR"):
            return HELPER_PATH, helper_args
        stage_dir = f"/tmp/rufusx-helper-{os.getuid()}"
        os.makedirs(stage_dir, mode=0o755, exist_ok=True)
        shutil.copytree(os.path.join(ROOT_DIR, "engine"), os.path.join(stage_dir, "engine"), dirs_exist_ok=True)
        staged_uefi = ""
        if UEFI_NTFS_PATH and os.path.isfile(UEFI_NTFS_PATH):
            os.makedirs(os.path.join(stage_dir, "assets"), mode=0o755, exist_ok=True)
            staged_uefi = os.path.join(stage_dir, "assets", "uefi-ntfs.img")
            shutil.copy2(UEFI_NTFS_PATH, staged_uefi)
            os.chmod(staged_uefi, 0o644)
        for root, dirs, files in os.walk(stage_dir):
            os.chmod(root, 0o755)
            for d in dirs:
                os.chmod(os.path.join(root, d), 0o755)
            for f in files:
                os.chmod(os.path.join(root, f), 0o755 if f.endswith(".py") else 0o644)
        patched_args = list(helper_args)
        if staged_uefi and "--uefi-ntfs-img" in patched_args:
            idx = patched_args.index("--uefi-ntfs-img")
            if idx + 1 < len(patched_args):
                patched_args[idx + 1] = staged_uefi
        return os.path.join(stage_dir, "engine", "flash_helper.py"), patched_args

    def _run_privileged_helper(self, helper_args: list[str]) -> None:
        self.is_busy = True
        self._update_action_state()
        self.progress_bar.set_fraction(0.0)
        self.progress_bar.set_text("Đang yêu cầu quyền quản trị...")
        self.lbl_stage.set_label("Vui lòng xác thực mật khẩu hệ thống (pkexec)...")

        helper_script, resolved_args = self._prepare_root_accessible_helper(helper_args)
        if os.geteuid() == 0:
            full_cmd = [sys.executable, helper_script, *resolved_args]
        elif shutil.which("pkexec"):
            full_cmd = ["pkexec", sys.executable, helper_script, *resolved_args]
        else:
            self._finish_task(False, "Không tìm thấy 'pkexec'. Hãy chạy RufusX bằng quyền root hoặc cài polkit.")
            return

        self.append_log(f"Khởi chạy: {' '.join(full_cmd)}")

        def worker() -> None:
            try:
                proc = subprocess.Popen(
                    full_cmd,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.PIPE,
                    text=True,
                )
                self.active_proc = proc
                assert proc.stdout is not None
                done_seen = False
                for raw_line in proc.stdout:
                    line = raw_line.strip()
                    if not line:
                        continue
                    try:
                        evt = json.loads(line)
                    except json.JSONDecodeError:
                        GLib.idle_add(self.append_log, line)
                        continue
                    if evt.get("type") in ("done", "error"):
                        done_seen = True
                    GLib.idle_add(self._handle_helper_event, evt)

                stderr_txt = proc.stderr.read().strip() if proc.stderr else ""
                rc = proc.wait()
                self.active_proc = None
                if not done_seen:
                    if rc == 0:
                        GLib.idle_add(self._finish_task, True, "Hoàn tất tác vụ.")
                    elif rc == 126 or rc == 127:
                        GLib.idle_add(self._finish_task, False, "Đã hủy xác thực quyền quản trị (pkexec).")
                    else:
                        GLib.idle_add(self._finish_task, False, stderr_txt or f"Tác vụ dừng với mã lỗi {rc}.")
            except Exception as exc:  # noqa: BLE001
                self.active_proc = None
                GLib.idle_add(self._finish_task, False, str(exc))

        threading.Thread(target=worker, daemon=True).start()

    def _handle_helper_event(self, evt: dict) -> None:
        etype = evt.get("type")
        if etype == "stage":
            msg = str(evt.get("message") or "")
            self.lbl_stage.set_label(msg)
            self.append_log(msg)
        elif etype == "log":
            self.append_log(str(evt.get("message") or ""))
        elif etype == "progress":
            pct = float(evt.get("percent", -1))
            speed = int(evt.get("speed_bps", 0))
            eta = int(evt.get("eta_sec", -1))
            written = int(evt.get("written", 0))
            if pct >= 0:
                self.progress_bar.set_fraction(max(0.0, min(1.0, pct / 100.0)))
                self.progress_bar.set_text(f"{pct:.1f}% ({format_bytes(written)})")
            else:
                self.progress_bar.pulse()
                self.progress_bar.set_text(f"Đang xử lý ({format_bytes(written)})")
            self.lbl_speed.set_label(f"{speed / (1024 * 1024):.1f} MB/s · ETA {format_eta(eta)}")
        elif etype == "done":
            self.progress_bar.set_fraction(1.0)
            self.progress_bar.set_text("100% — Hoàn tất")
            self._finish_task(True, str(evt.get("message") or "Hoàn tất."))
        elif etype == "error":
            self._finish_task(False, str(evt.get("message") or "Lỗi không xác định."))

    def _finish_task(self, ok: bool, message: str) -> None:
        self.is_busy = False
        self.lbl_stage.set_label(message)
        self.append_log(("[OK] " if ok else "[LỖI] ") + message)
        self._show_toast(message)
        self._update_action_state()
        self.refresh_devices()

    def _on_cancel_task(self, *_args: object) -> None:
        if self.active_proc and self.active_proc.poll() is None:
            self.active_proc.terminate()
            self.append_log("Người dùng yêu cầu dừng tác vụ.")
            self._show_toast("Đã gửi lệnh dừng tác vụ.")

    def _on_compute_checksum(self, *_args: object) -> None:
        img = self.selected_image
        if not img or self.is_busy:
            return
        self.is_busy = True
        self._update_action_state()
        self.lbl_stage.set_label(f"Đang tính SHA-256 & MD5 cho {img.filename}...")

        def worker() -> None:
            try:
                sha, md5 = compute_checksums(
                    img.path,
                    on_progress=lambda done, total: GLib.idle_add(
                        self._update_checksum_progress, done, total
                    ),
                )
                GLib.idle_add(self._show_checksum_dialog, img.filename, sha, md5)
            except Exception as exc:  # noqa: BLE001
                GLib.idle_add(self._finish_task, False, str(exc))

        threading.Thread(target=worker, daemon=True).start()

    def _update_checksum_progress(self, done: int, total: int) -> None:
        frac = done / max(total, 1)
        self.progress_bar.set_fraction(frac)
        self.progress_bar.set_text(f"Đang tính mã băm: {frac * 100:.1f}%")

    def _show_checksum_dialog(self, filename: str, sha256: str, md5: str) -> None:
        self.is_busy = False
        self._update_action_state()
        self.progress_bar.set_fraction(1.0)
        self.progress_bar.set_text("Đã tính xong SHA-256 & MD5")
        self.lbl_stage.set_label("Sẵn sàng ghi USB cứu hộ.")
        self.append_log(f"SHA-256 ({filename}): {sha256}")
        self.append_log(f"MD5     ({filename}): {md5}")

        dlg = Adw.AlertDialog(
            heading=f"Mã kiểm tra: {filename}",
            body=f"SHA-256:\n{sha256}\n\nMD5:\n{md5}",
        )
        dlg.add_response("copy", "Sao chép SHA-256")
        dlg.add_response("close", "Đóng")
        dlg.set_default_response("close")
        dlg.connect(
            "response",
            lambda _d, resp: self._copy_clipboard(sha256) if resp == "copy" else None,
        )
        dlg.present(self)

    def _on_eject_usb(self, *_args: object) -> None:
        dev = self._current_device()
        if not dev:
            return
        if not shutil.which("udisksctl"):
            self._show_toast("Không tìm thấy udisksctl để đẩy USB an toàn.")
            return
        subprocess.run(["udisksctl", "power-off", "-b", dev.path], capture_output=True, check=False)
        self.append_log(f"Đã gửi lệnh tắt nguồn an toàn cho {dev.path}.")
        self._show_toast(f"Đã đẩy an toàn {dev.path}. Bạn có thể rút USB.")
        self.refresh_devices()

    def _on_toggle_theme(self, *_args: object) -> None:
        self.dark_mode = not self.dark_mode
        self._apply_theme_class()

    def _on_open_log_dialog(self, *_args: object) -> None:
        text = "\n".join(self.logs[-120:]) or "Chưa có nhật ký nào."
        dlg = Adw.AlertDialog(heading="Nhật ký kỹ thuật RufusX", body=text)
        dlg.add_response("copy", "Sao chép nhật ký")
        dlg.add_response("close", "Đóng")
        dlg.set_default_response("close")
        dlg.connect("response", lambda _d, resp: self._copy_clipboard(text) if resp == "copy" else None)
        dlg.present(self)

    def _copy_clipboard(self, text: str) -> None:
        display = Gdk.Display.get_default()
        if display:
            display.get_clipboard().set(text)
            self._show_toast("Đã sao chép vào bộ nhớ tạm.")

    def _open_url(self, url: str) -> None:
        webbrowser.open(url)
        self._show_toast("Đã mở trang tải chính thức trên trình duyệt.")

    def _show_toast(self, message: str) -> None:
        self.toast_overlay.add_toast(Adw.Toast(title=message, timeout=4))

    def append_log(self, msg: str) -> None:
        stamp = datetime.now().strftime("%H:%M:%S")
        self.logs.append(f"[{stamp}] {msg}")


class RufusXApp(Adw.Application):
    def __init__(self) -> None:
        super().__init__(application_id="io.github.rufusx.RufusX", flags=Gio.ApplicationFlags.DEFAULT_FLAGS)

    def do_activate(self) -> None:
        if os.path.isfile(CSS_PATH):
            provider = Gtk.CssProvider()
            provider.load_from_path(CSS_PATH)
            display = Gdk.Display.get_default()
            if display:
                Gtk.StyleContext.add_provider_for_display(
                    display, provider, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION
                )
        win = self.props.active_window
        if not win:
            win = RufusXWindow(self)
        win.present()


def main() -> int:
    app = RufusXApp()
    return app.run(sys.argv)


if __name__ == "__main__":
    raise SystemExit(main())
