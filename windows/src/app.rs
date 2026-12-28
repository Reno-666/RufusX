//! Giao diện egui Cinematic Obsidian + Emerald-Cyan đồng bộ hoàn toàn với Linux và Android.

use crate::iso_inspector::{compute_checksums, format_bytes, inspect_image, Compression, ImageInfo, WriteMode};
use crate::rescue_catalog::{RescueGroup, RESCUE_CATALOG};
use crate::usb_windows::{
    flash_dd_windows, flash_windows_iso, format_usb_windows, list_usb_devices, scan_bad_blocks_windows,
    PartitionScheme, TargetFs, WindowsUsbDevice, WorkerEvent,
};
use crate::win_unattend::WindowsExperienceOptions;
use eframe::egui::{self, Color32, CornerRadius, Margin, RichText, Stroke, Vec2};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver};
use std::sync::Arc;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Tab {
    Flash,
    Tools,
    Rescue,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ConfirmAction {
    None,
    Flash,
    Format,
}

pub struct RufusXApp {
    dark_mode: bool,
    tab: Tab,
    devices: Vec<WindowsUsbDevice>,
    selected_usb_idx: usize,
    include_fixed_usb: bool,
    last_usb_poll: Instant,

    selected_image: Option<ImageInfo>,
    write_mode: WriteMode,
    scheme: PartitionScheme,
    target_fs: TargetFs,
    volume_label: String,
    verify_after_write: bool,
    wue: WindowsExperienceOptions,
    show_wue_details: bool,

    // Công cụ USB
    fmt_scheme: PartitionScheme,
    fmt_fs: TargetFs,
    fmt_label: String,

    // Kho 22 ISO
    rescue_group: RescueGroup,
    rescue_search: String,

    // Trạng thái tác vụ nền
    is_busy: bool,
    stage_text: String,
    progress: f32,
    indeterminate: bool,
    speed_mbps: f64,
    eta_sec: i64,
    written_bytes: u64,
    last_sha256: Option<String>,
    last_md5: Option<String>,
    worker_rx: Option<Receiver<WorkerEvent>>,
    cancel_flag: Arc<AtomicBool>,

    // Hộp thoại & Nhật ký
    confirm: ConfirmAction,
    show_log_modal: bool,
    logs: Vec<String>,
    toast_text: Option<(String, Instant)>,
}

impl RufusXApp {
    pub fn new(cc: &eframe::CreationContext<'_>) -> Self {
        install_vietnamese_font(&cc.egui_ctx);
        apply_theme(&cc.egui_ctx, true);

        let mut app = Self {
            dark_mode: true,
            tab: Tab::Flash,
            devices: Vec::new(),
            selected_usb_idx: 0,
            include_fixed_usb: false,
            last_usb_poll: Instant::now() - Duration::from_secs(5),
            selected_image: None,
            write_mode: WriteMode::DdRaw,
            scheme: PartitionScheme::Gpt,
            target_fs: TargetFs::Ntfs,
            volume_label: "RUFUSX_BOOT".to_string(),
            verify_after_write: true,
            wue: WindowsExperienceOptions::default(),
            show_wue_details: false,
            fmt_scheme: PartitionScheme::Gpt,
            fmt_fs: TargetFs::Fat32,
            fmt_label: "RUFUSX_USB".to_string(),
            rescue_group: RescueGroup::All,
            rescue_search: String::new(),
            is_busy: false,
            stage_text: "Sẵn sàng ghi USB cứu hộ (tự động nhận cắm/rút USB).".to_string(),
            progress: 0.0,
            indeterminate: false,
            speed_mbps: 0.0,
            eta_sec: -1,
            written_bytes: 0,
            last_sha256: None,
            last_md5: None,
            worker_rx: None,
            cancel_flag: Arc::new(AtomicBool::new(false)),
            confirm: ConfirmAction::None,
            show_log_modal: false,
            logs: vec!["Khởi động RufusX v1.3 Windows Native (nhúng sẵn UEFI:NTFS 1 MiB).".to_string()],
            toast_text: None,
        };
        app.refresh_devices(true);
        app
    }

    fn push_log(&mut self, msg: impl Into<String>) {
        let s = msg.into();
        self.logs.push(s);
        if self.logs.len() > 250 {
            self.logs.drain(0..50);
        }
    }

    fn show_toast(&mut self, msg: impl Into<String>) {
        self.toast_text = Some((msg.into(), Instant::now()));
    }

    fn current_usb(&self) -> Option<&WindowsUsbDevice> {
        self.devices.get(self.selected_usb_idx)
    }

    fn refresh_devices(&mut self, force: bool) {
        self.last_usb_poll = Instant::now();
        let prev_disk = self.current_usb().map(|d| d.disk_number);
        match list_usb_devices(self.include_fixed_usb) {
            Ok(new_list) => {
                let same = !force
                    && new_list.len() == self.devices.len()
                    && new_list
                        .iter()
                        .zip(self.devices.iter())
                        .all(|(a, b)| a.signature() == b.signature());
                if same {
                    return;
                }
                self.devices = new_list;
                self.selected_usb_idx = prev_disk
                    .and_then(|num| self.devices.iter().position(|d| d.disk_number == num))
                    .unwrap_or(0);
            }
            Err(err) => {
                if force {
                    self.push_log(format!("[LỖI] Quét USB: {err}"));
                }
            }
        }
    }

    fn load_image(&mut self, path: PathBuf) {
        match inspect_image(&path) {
            Ok(info) => {
                if !info.volume_label.is_empty() {
                    self.volume_label = info.volume_label.chars().take(11).collect();
                }
                self.write_mode = info.recommended_mode;
                self.last_sha256 = None;
                self.last_md5 = None;
                self.stage_text = format!(
                    "Đã nạp {} ({}). Sẵn sàng ghi USB.",
                    info.filename,
                    format_bytes(info.size_bytes)
                );
                self.push_log(format!(
                    "Đã nạp ISO: {} ({}, mode={:?})",
                    info.filename,
                    format_bytes(info.size_bytes),
                    info.recommended_mode
                ));
                self.selected_image = Some(info);
            }
            Err(e) => {
                let msg = format!("Không đọc được tệp ảnh: {e}");
                self.push_log(format!("[LỖI] {msg}"));
                self.show_toast(msg);
            }
        }
    }

    fn start_flash(&mut self) {
        let Some(dev) = self.current_usb().cloned() else { return };
        let Some(img) = self.selected_image.clone() else { return };
        if img.compression == Compression::None && img.size_bytes > dev.size_bytes {
            self.show_toast("Tệp ảnh lớn hơn dung lượng USB đích!");
            return;
        }

        let mode = self.write_mode;
        let scheme = self.scheme;
        let fs = self.target_fs;
        let label = self.volume_label.clone();
        let verify = self.verify_after_write;
        let wue = self.wue.clone();

        let (tx, rx) = mpsc::channel();
        self.cancel_flag.store(false, Ordering::Relaxed);
        let cancel = self.cancel_flag.clone();
        self.worker_rx = Some(rx);
        self.is_busy = true;
        self.progress = 0.0;
        self.indeterminate = false;
        self.speed_mbps = 0.0;
        self.eta_sec = -1;

        std::thread::spawn(move || {
            let res = match mode {
                WriteMode::DdRaw => flash_dd_windows(&dev, &img.path, verify, &tx, &cancel)
                    .map(|w| format!("Hoàn tất ghi {} vào Disk {}! Sẵn sàng cắm vào PC.", format_bytes(w), dev.disk_number)),
                WriteMode::WindowsUefiNtfs => flash_windows_iso(&dev, &img.path, scheme, fs, &label, &wue, &tx, &cancel)
                    .map(|_| format!("Hoàn tất tạo USB Windows ({}) trên Disk {}!", fs.label(), dev.disk_number)),
            };
            match res {
                Ok(msg) => {
                    let _ = tx.send(WorkerEvent::Done(msg));
                }
                Err(err) => {
                    let _ = tx.send(WorkerEvent::Error(err));
                }
            }
        });
    }

    fn start_checksum(&mut self) {
        let Some(img) = self.selected_image.clone() else { return };
        let (tx, rx) = mpsc::channel();
        self.cancel_flag.store(false, Ordering::Relaxed);
        let cancel = self.cancel_flag.clone();
        self.worker_rx = Some(rx);
        self.is_busy = true;
        self.progress = 0.0;
        self.indeterminate = false;
        self.stage_text = format!("Đang tính SHA-256 & MD5 cho {}...", img.filename);

        std::thread::spawn(move || {
            let started = Instant::now();
            let mut last_emit = Instant::now();
            let res = compute_checksums(
                &img.path,
                |done, total| {
                    if last_emit.elapsed().as_millis() >= 200 || done >= total {
                        let bps = done as f64 / started.elapsed().as_secs_f64().max(0.001);
                        let _ = tx.send(WorkerEvent::Progress {
                            percent: (done as f32 * 100.0) / total.max(1) as f32,
                            written: done,
                            speed_mbps: bps / (1024.0 * 1024.0),
                            eta_sec: if bps > 0.0 { ((total.saturating_sub(done)) as f64 / bps) as i64 } else { 0 },
                        });
                        last_emit = Instant::now();
                    }
                },
                || cancel.load(Ordering::Relaxed),
            );
            match res {
                Ok((sha, md5)) => {
                    let _ = tx.send(WorkerEvent::Checksums {
                        filename: img.filename,
                        sha256: sha,
                        md5,
                    });
                }
                Err(e) => {
                    let _ = tx.send(WorkerEvent::Error(e.to_string()));
                }
            }
        });
    }

    fn start_format(&mut self) {
        let Some(dev) = self.current_usb().cloned() else { return };
        let scheme = self.fmt_scheme;
        let fs = self.fmt_fs;
        let label = self.fmt_label.clone();
        let (tx, rx) = mpsc::channel();
        self.cancel_flag.store(false, Ordering::Relaxed);
        self.worker_rx = Some(rx);
        self.is_busy = true;
        self.indeterminate = true;
        self.tab = Tab::Flash;

        std::thread::spawn(move || match format_usb_windows(&dev, scheme, fs, &label, &tx) {
            Ok(()) => {
                let _ = tx.send(WorkerEvent::Done(format!(
                    "Đã cứu và định dạng sạch Disk {} ({}).",
                    dev.disk_number,
                    fs.diskpart_name().to_uppercase()
                )));
            }
            Err(e) => {
                let _ = tx.send(WorkerEvent::Error(e));
            }
        });
    }

    fn start_bad_blocks(&mut self) {
        let Some(dev) = self.current_usb().cloned() else { return };
        let (tx, rx) = mpsc::channel();
        self.cancel_flag.store(false, Ordering::Relaxed);
        let cancel = self.cancel_flag.clone();
        self.worker_rx = Some(rx);
        self.is_busy = true;
        self.progress = 0.0;
        self.indeterminate = false;
        self.tab = Tab::Flash;

        std::thread::spawn(move || match scan_bad_blocks_windows(&dev, &tx, &cancel) {
            Ok(bad) => {
                let _ = tx.send(WorkerEvent::Done(format!(
                    "Hoàn tất quét 512 MiB đầu Disk {}: phát hiện {bad} khối lỗi.",
                    dev.disk_number
                )));
            }
            Err(e) => {
                let _ = tx.send(WorkerEvent::Error(e));
            }
        });
    }

    fn poll_worker(&mut self) {
        let mut finished = false;
        if let Some(rx) = &self.worker_rx {
            while let Ok(evt) = rx.try_recv() {
                match evt {
                    WorkerEvent::Stage(s) => {
                        self.stage_text = s.clone();
                        self.logs.push(s);
                    }
                    WorkerEvent::Log(l) => self.logs.push(l),
                    WorkerEvent::Progress {
                        percent,
                        written,
                        speed_mbps,
                        eta_sec,
                    } => {
                        self.indeterminate = percent < 0.0;
                        if percent >= 0.0 {
                            self.progress = (percent / 100.0).clamp(0.0, 1.0);
                        }
                        self.written_bytes = written;
                        self.speed_mbps = speed_mbps;
                        self.eta_sec = eta_sec;
                    }
                    WorkerEvent::Checksums { filename, sha256, md5 } => {
                        self.last_sha256 = Some(sha256.clone());
                        self.last_md5 = Some(md5.clone());
                        self.stage_text = format!("Đã tính xong SHA-256 & MD5 cho {filename}.");
                        self.progress = 1.0;
                        self.logs.push(format!("SHA-256 ({filename}): {sha256}"));
                        self.logs.push(format!("MD5     ({filename}): {md5}"));
                        self.toast_text = Some(("Đã tính xong mã kiểm tra SHA-256 & MD5.".to_string(), Instant::now()));
                        finished = true;
                    }
                    WorkerEvent::Done(msg) => {
                        self.progress = 1.0;
                        self.indeterminate = false;
                        self.stage_text = msg.clone();
                        self.logs.push(format!("[OK] {msg}"));
                        self.toast_text = Some((msg, Instant::now()));
                        finished = true;
                    }
                    WorkerEvent::Error(err) => {
                        self.indeterminate = false;
                        self.stage_text = err.clone();
                        self.logs.push(format!("[LỖI] {err}"));
                        self.toast_text = Some((err, Instant::now()));
                        finished = true;
                    }
                }
            }
        }
        if finished {
            self.is_busy = false;
            self.worker_rx = None;
            self.refresh_devices(true);
        }
    }

    fn card_frame(&self) -> egui::Frame {
        let (bg, border) = if self.dark_mode {
            (Color32::from_rgb(17, 26, 46), Color32::from_rgba_premultiplied(148, 163, 184, 48))
        } else {
            (Color32::WHITE, Color32::from_rgb(203, 213, 225))
        };
        egui::Frame::new()
            .fill(bg)
            .stroke(Stroke::new(1.0_f32, border))
            .corner_radius(CornerRadius::same(12))
            .inner_margin(Margin::same(14))
    }

    fn accent(&self) -> Color32 {
        if self.dark_mode {
            Color32::from_rgb(52, 211, 153)
        } else {
            Color32::from_rgb(5, 150, 105)
        }
    }

    fn muted(&self) -> Color32 {
        if self.dark_mode {
            Color32::from_rgb(148, 163, 184)
        } else {
            Color32::from_rgb(71, 85, 105)
        }
    }
}

impl eframe::App for RufusXApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.poll_worker();

        // Tự động phát hiện cắm/rút USB mỗi 2 giây khi không bận
        if !self.is_busy && self.last_usb_poll.elapsed() >= Duration::from_secs(2) {
            self.refresh_devices(false);
        }
        ctx.request_repaint_after(if self.is_busy {
            Duration::from_millis(120)
        } else {
            Duration::from_secs(2)
        });

        // Hỗ trợ kéo-thả tệp .iso / .img trực tiếp vào cửa sổ
        let dropped = ctx.input(|i| i.raw.dropped_files.clone());
        if !self.is_busy {
            if let Some(first) = dropped.first().and_then(|f| f.path.clone()) {
                self.tab = Tab::Flash;
                self.load_image(first);
            }
        }

        // Phím F5 quét lại USB
        if !self.is_busy && ctx.input(|i| i.key_pressed(egui::Key::F5)) {
            self.refresh_devices(true);
        }

        // Top Bar
        egui::TopBottomPanel::top("rufusx_top")
            .frame(
                egui::Frame::new()
                    .fill(if self.dark_mode {
                        Color32::from_rgb(11, 17, 32)
                    } else {
                        Color32::WHITE
                    })
                    .inner_margin(Margin::symmetric(16, 10))
                    .stroke(Stroke::new(
                        1.0_f32,
                        if self.dark_mode {
                            Color32::from_rgba_premultiplied(148, 163, 184, 38)
                        } else {
                            Color32::from_rgb(226, 232, 240)
                        },
                    )),
            )
            .show(ctx, |ui| {
                ui.horizontal(|ui| {
                    ui.label(RichText::new("RufusX").size(19.0).strong());
                    badge_pill(ui, "v1.3 Win", self.accent(), self.dark_mode);
                    ui.add_space(16.0);

                    for (t, label) in [
                        (Tab::Flash, "Ghi ISO"),
                        (Tab::Tools, "Công cụ USB"),
                        (Tab::Rescue, "Kho ISO (22)"),
                    ] {
                        let active = self.tab == t;
                        let btn = egui::Button::new(
                            RichText::new(label)
                                .strong()
                                .color(if active { Color32::from_rgb(4, 19, 13) } else { ui.visuals().text_color() }),
                        )
                        .fill(if active { self.accent() } else { Color32::TRANSPARENT })
                        .corner_radius(CornerRadius::same(8));
                        if ui.add_sized([110.0, 32.0], btn).clicked() {
                            self.tab = t;
                        }
                    }

                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui.button(if self.dark_mode { "Sáng" } else { "Tối" }).clicked() {
                            self.dark_mode = !self.dark_mode;
                            apply_theme(ctx, self.dark_mode);
                        }
                        if ui.button("Nhật ký").clicked() {
                            self.show_log_modal = true;
                        }
                        if ui.add_enabled(!self.is_busy, egui::Button::new("Quét USB (F5)")).clicked() {
                            self.refresh_devices(true);
                        }
                    });
                });
            });

        // Nội dung chính
        egui::CentralPanel::default()
            .frame(
                egui::Frame::new()
                    .fill(if self.dark_mode {
                        Color32::from_rgb(9, 14, 26)
                    } else {
                        Color32::from_rgb(244, 247, 251)
                    })
                    .inner_margin(Margin::same(16)),
            )
            .show(ctx, |ui| {
                if let Some((msg, when)) = self.toast_text.clone() {
                    if when.elapsed() < Duration::from_secs(5) {
                        egui::Frame::new()
                            .fill(Color32::from_rgba_premultiplied(16, 185, 129, 36))
                            .stroke(Stroke::new(1.0_f32, self.accent()))
                            .corner_radius(CornerRadius::same(10))
                            .inner_margin(Margin::symmetric(12, 8))
                            .show(ui, |ui| {
                                ui.horizontal(|ui| {
                                    ui.label(RichText::new(msg).strong());
                                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                        if ui.small_button("Đóng").clicked() {
                                            self.toast_text = None;
                                        }
                                    });
                                });
                            });
                        ui.add_space(10.0);
                    } else {
                        self.toast_text = None;
                    }
                }

                egui::ScrollArea::vertical().auto_shrink([false; 2]).show(ui, |ui| match self.tab {
                    Tab::Flash => self.ui_flash_tab(ui),
                    Tab::Tools => self.ui_tools_tab(ui),
                    Tab::Rescue => self.ui_rescue_tab(ui),
                });
            });

        self.ui_modals(ctx);
    }
}

impl RufusXApp {
    fn ui_flash_tab(&mut self, ui: &mut egui::Ui) {
        // 2 thẻ Hero USB <-> ISO
        ui.columns(2, |cols| {
            let usb_ready = self.current_usb().is_some();
            let usb_title = self
                .current_usb()
                .map(|d| d.friendly_name.clone())
                .unwrap_or_else(|| "Chưa cắm USB".to_string());
            let usb_sub = self
                .current_usb()
                .map(|d| format!("{} · Disk {}", format_bytes(d.size_bytes), d.disk_number))
                .unwrap_or_else(|| "Cắm USB — tự động nhận ngay".to_string());
            hero_card(&mut cols[0], "USB ĐÍCH", &usb_title, &usb_sub, usb_ready, self.dark_mode, self.accent(), self.muted());

            let iso_ready = self.selected_image.is_some();
            let iso_title = self
                .selected_image
                .as_ref()
                .map(|i| i.filename.clone())
                .unwrap_or_else(|| "Chưa chọn tệp ISO".to_string());
            let iso_sub = self
                .selected_image
                .as_ref()
                .map(|i| {
                    format!(
                        "{} · Đề xuất: {}",
                        format_bytes(i.size_bytes),
                        if i.recommended_mode == WriteMode::WindowsUefiNtfs {
                            "Windows UEFI:NTFS"
                        } else {
                            "DD / Raw"
                        }
                    )
                })
                .unwrap_or_else(|| "Chọn hoặc kéo thả tệp .ISO vào cửa sổ".to_string());
            hero_card(&mut cols[1], "TỆP ISO / IMG", &iso_title, &iso_sub, iso_ready, self.dark_mode, self.accent(), self.muted());
        });

        ui.add_space(10.0);

        // Thanh khóa an toàn
        egui::Frame::new()
            .fill(Color32::from_rgba_premultiplied(16, 185, 129, 22))
            .stroke(Stroke::new(1.0_f32, Color32::from_rgba_premultiplied(52, 211, 153, 80)))
            .corner_radius(CornerRadius::same(10))
            .inner_margin(Margin::symmetric(12, 8))
            .show(ui, |ui| {
                ui.label("Khóa an toàn bật: mọi ổ hệ thống Windows (IsSystem / IsBoot / ổ gắn trong) đều tự động bị ẩn và chặn ghi tuyệt đối.");
            });

        ui.add_space(12.0);

        // Thẻ 1: Thiết bị USB đích
        self.card_frame().show(ui, |ui| {
            ui.label(RichText::new("1. Thiết bị USB đích").size(15.0).strong());
            ui.add_space(6.0);
            let cur_label = self
                .current_usb()
                .map(|d| d.display_name())
                .unwrap_or_else(|| "Chưa phát hiện thiết bị USB".to_string());
            egui::ComboBox::from_id_salt("usb_combo")
                .width(ui.available_width() - 8.0)
                .selected_text(cur_label)
                .show_ui(ui, |ui| {
                    for (idx, d) in self.devices.iter().enumerate() {
                        ui.selectable_value(&mut self.selected_usb_idx, idx, d.display_name());
                    }
                });
            ui.add_space(6.0);
            if ui
                .checkbox(&mut self.include_fixed_usb, "Hiện ổ cứng gắn ngoài USB dung lượng lớn (> 256 GB)")
                .changed()
            {
                self.refresh_devices(true);
            }
        });

        ui.add_space(12.0);

        // Thẻ 2: Tệp nguồn ISO / IMG
        self.card_frame().show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.vertical(|ui| {
                    ui.label(RichText::new("2. Nguồn tệp ISO / IMG").size(15.0).strong());
                    if let Some(img) = &self.selected_image {
                        ui.label(RichText::new(&img.filename).strong());
                        ui.label(
                            RichText::new(format!("{} · {}", format_bytes(img.size_bytes), img.path.display()))
                                .small()
                                .color(self.muted()),
                        );
                    } else {
                        ui.label(
                            RichText::new("Kéo thả tệp .iso / .img vào cửa sổ hoặc bấm Chọn tệp (hỗ trợ cả .gz, .xz)")
                                .color(self.muted()),
                        );
                    }
                });
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if ui
                        .add_enabled(
                            !self.is_busy,
                            egui::Button::new(RichText::new("Chọn tệp ISO").strong())
                                .min_size(Vec2::new(124.0, 36.0))
                                .corner_radius(CornerRadius::same(8)),
                        )
                        .clicked()
                    {
                        if let Some(p) = rfd::FileDialog::new()
                            .add_filter("Ảnh đĩa ISO/IMG", &["iso", "img", "raw", "bin", "gz", "xz"])
                            .add_filter("Tất cả tệp", &["*"])
                            .pick_file()
                        {
                            self.load_image(p);
                        }
                    }
                });
            });

            if let Some(img) = &self.selected_image {
                ui.add_space(6.0);
                ui.horizontal_wrapped(|ui| {
                    badge_pill(ui, &format_bytes(img.size_bytes), Color32::from_rgb(56, 189, 248), self.dark_mode);
                    if img.is_windows_iso {
                        badge_pill(ui, "Windows ISO", self.accent(), self.dark_mode);
                    }
                    if img.is_android_iso {
                        badge_pill(ui, "Android PC", Color32::from_rgb(6, 182, 212), self.dark_mode);
                    }
                    if img.is_hybrid_mbr || img.is_gpt {
                        badge_pill(ui, "Hybrid Bootable", self.accent(), self.dark_mode);
                    }
                    if img.is_udf {
                        badge_pill(ui, "UDF", Color32::from_rgb(56, 189, 248), self.dark_mode);
                    }
                    if img.compression != Compression::None {
                        badge_pill(ui, img.compression.label(), Color32::from_rgb(245, 158, 11), self.dark_mode);
                    }
                });
                for w in &img.warnings {
                    ui.add_space(6.0);
                    egui::Frame::new()
                        .fill(Color32::from_rgba_premultiplied(245, 158, 11, 28))
                        .stroke(Stroke::new(1.0_f32, Color32::from_rgb(245, 158, 11)))
                        .corner_radius(CornerRadius::same(8))
                        .inner_margin(Margin::symmetric(10, 6))
                        .show(ui, |ui| {
                            ui.label(w);
                        });
                }
            }

            if let Some(sha) = self.last_sha256.clone() {
                ui.add_space(6.0);
                ui.horizontal(|ui| {
                    ui.label(RichText::new(format!("SHA-256: {sha}")).monospace().small());
                    if ui.small_button("Sao chép").clicked() {
                        ui.ctx().copy_text(sha);
                        self.show_toast("Đã sao chép SHA-256.");
                    }
                });
                if let Some(md5) = &self.last_md5 {
                    ui.label(RichText::new(format!("MD5: {md5}")).monospace().small().color(self.muted()));
                }
            }
        });

        ui.add_space(12.0);

        // Thẻ 3: Cấu hình ghi & Windows User Experience
        self.card_frame().show(ui, |ui| {
            ui.label(RichText::new("3. Chế độ ghi & Cấu hình khởi động").size(15.0).strong());
            ui.add_space(6.0);
            ui.horizontal_wrapped(|ui| {
                ui.selectable_value(&mut self.write_mode, WriteMode::DdRaw, "DD / Raw (Linux · Android PC · Rescue)");
                ui.selectable_value(
                    &mut self.write_mode,
                    WriteMode::WindowsUefiNtfs,
                    "Windows UEFI:NTFS (Win 7/10/11 > 4 GB)",
                );
            });

            if self.write_mode == WriteMode::DdRaw {
                ui.add_space(6.0);
                ui.checkbox(&mut self.verify_after_write, "Xác minh SHA-256 ngược từ USB sau khi ghi xong");
            } else {
                ui.add_space(8.0);
                ui.horizontal(|ui| {
                    ui.label("Sơ đồ:");
                    ui.selectable_value(&mut self.scheme, PartitionScheme::Gpt, "GPT (UEFI)");
                    ui.selectable_value(&mut self.scheme, PartitionScheme::Mbr, "MBR (BIOS/UEFI)");
                    ui.add_space(12.0);
                    ui.label("Định dạng:");
                    egui::ComboBox::from_id_salt("fs_combo")
                        .selected_text(self.target_fs.label())
                        .show_ui(ui, |ui| {
                            ui.selectable_value(&mut self.target_fs, TargetFs::Ntfs, TargetFs::Ntfs.label());
                            ui.selectable_value(&mut self.target_fs, TargetFs::ExFat, TargetFs::ExFat.label());
                            ui.selectable_value(&mut self.target_fs, TargetFs::Fat32, TargetFs::Fat32.label());
                        });
                });
                ui.add_space(6.0);
                ui.horizontal(|ui| {
                    ui.label("Nhãn USB:");
                    ui.add(egui::TextEdit::singleline(&mut self.volume_label).desired_width(180.0));
                });

                ui.add_space(8.0);
                egui::CollapsingHeader::new(RichText::new("Windows User Experience (Rufus 4.16 — autounattend.xml)").strong())
                    .default_open(self.show_wue_details)
                    .show(ui, |ui| {
                        ui.checkbox(&mut self.wue.enabled, "Bật tạo tệp autounattend.xml trên USB");
                        ui.add_enabled_ui(self.wue.enabled, |ui| {
                            ui.checkbox(&mut self.wue.bypass_requirements, "Bỏ qua kiểm tra TPM 2.0, Secure Boot, 4 GB RAM & CPU");
                            ui.checkbox(&mut self.wue.bypass_msa, "Bỏ qua bắt buộc tài khoản Microsoft Online");
                            ui.checkbox(&mut self.wue.disable_data_collection, "Tắt câu hỏi thu thập dữ liệu quyền riêng tư");
                            ui.checkbox(&mut self.wue.classic_context_menu, "Khôi phục menu chuột phải cổ điển Windows 11");
                            ui.horizontal(|ui| {
                                ui.label("Tài khoản cục bộ tùy chọn:");
                                ui.add(egui::TextEdit::singleline(&mut self.wue.local_username).desired_width(180.0));
                            });
                        });
                    });
            }
        });

        ui.add_space(12.0);

        // Thẻ 4: Tiến độ & CTA chính
        self.card_frame().show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.label(&self.stage_text);
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    ui.label(
                        RichText::new(format!("{:.1} MB/s · ETA {}", self.speed_mbps, format_eta(self.eta_sec)))
                            .monospace()
                            .color(self.muted()),
                    );
                });
            });
            ui.add_space(8.0);
            let bar = if self.indeterminate {
                egui::ProgressBar::new(0.35).animate(true).text("Đang xử lý...")
            } else {
                egui::ProgressBar::new(self.progress)
                    .show_percentage()
                    .animate(self.is_busy)
            };
            ui.add(bar.desired_height(18.0));
            ui.add_space(10.0);

            ui.horizontal(|ui| {
                if ui
                    .add_enabled(
                        !self.is_busy && self.selected_image.is_some(),
                        egui::Button::new("Kiểm tra SHA-256").min_size(Vec2::new(140.0, 38.0)),
                    )
                    .clicked()
                {
                    self.start_checksum();
                }

                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if self.is_busy {
                        if ui
                            .add(
                                egui::Button::new(RichText::new("Dừng khẩn cấp").strong().color(Color32::WHITE))
                                    .fill(Color32::from_rgb(239, 68, 68))
                                    .min_size(Vec2::new(160.0, 40.0))
                                    .corner_radius(CornerRadius::same(10)),
                            )
                            .clicked()
                        {
                            self.cancel_flag.store(true, Ordering::Relaxed);
                            self.push_log("Người dùng yêu cầu dừng tác vụ.");
                        }
                    } else {
                        let ready = self.current_usb().is_some() && self.selected_image.is_some();
                        if ui
                            .add_enabled(
                                ready,
                                egui::Button::new(
                                    RichText::new("Bắt đầu ghi USB")
                                        .strong()
                                        .size(15.0)
                                        .color(if ready { Color32::from_rgb(4, 19, 13) } else { self.muted() }),
                                )
                                .fill(if ready { self.accent() } else { Color32::from_rgb(30, 41, 59) })
                                .min_size(Vec2::new(180.0, 42.0))
                                .corner_radius(CornerRadius::same(10)),
                            )
                            .clicked()
                        {
                            self.confirm = ConfirmAction::Flash;
                        }
                    }
                });
            });
        });
    }

    fn ui_tools_tab(&mut self, ui: &mut egui::Ui) {
        let has_usb = !self.is_busy && self.current_usb().is_some();
        self.card_frame().show(ui, |ui| {
            ui.label(RichText::new("Cứu & Định dạng nhanh USB").size(16.0).strong());
            ui.label(
                RichText::new("Xóa sạch phân vùng Hybrid ISO / UEFI:NTFS lỗi và khôi phục USB về 1 phân vùng đầy dung lượng.")
                    .color(self.muted()),
            );
            ui.add_space(10.0);
            ui.horizontal(|ui| {
                ui.label("Bảng phân vùng:");
                ui.selectable_value(&mut self.fmt_scheme, PartitionScheme::Gpt, "GPT");
                ui.selectable_value(&mut self.fmt_scheme, PartitionScheme::Mbr, "MBR");
                ui.add_space(12.0);
                ui.label("Định dạng:");
                ui.selectable_value(&mut self.fmt_fs, TargetFs::Fat32, "FAT32");
                ui.selectable_value(&mut self.fmt_fs, TargetFs::ExFat, "exFAT");
                ui.selectable_value(&mut self.fmt_fs, TargetFs::Ntfs, "NTFS");
            });
            ui.add_space(8.0);
            ui.horizontal(|ui| {
                ui.label("Nhãn ổ đĩa:");
                ui.add(egui::TextEdit::singleline(&mut self.fmt_label).desired_width(180.0));
            });
            ui.add_space(10.0);
            if ui
                .add_enabled(
                    has_usb,
                    egui::Button::new(RichText::new("Xóa sạch & Định dạng USB").strong().color(Color32::WHITE))
                        .fill(Color32::from_rgb(239, 68, 68))
                        .min_size(Vec2::new(200.0, 38.0))
                        .corner_radius(CornerRadius::same(8)),
                )
                .clicked()
            {
                self.confirm = ConfirmAction::Format;
            }
        });

        ui.add_space(12.0);

        self.card_frame().show(ui, |ui| {
            ui.label(RichText::new("Chẩn đoán phần cứng USB").size(16.0).strong());
            ui.label(
                RichText::new("Quét kiểm tra lỗi đọc tuần tự 512 MiB đầu USB (chế độ chỉ đọc, không phá hủy dữ liệu).")
                    .color(self.muted()),
            );
            ui.add_space(10.0);
            if ui
                .add_enabled(has_usb, egui::Button::new("Bắt đầu quét Bad Blocks").min_size(Vec2::new(200.0, 38.0)))
                .clicked()
            {
                self.start_bad_blocks();
            }
        });
    }

    fn ui_rescue_tab(&mut self, ui: &mut egui::Ui) {
        ui.label(
            RichText::new(format!("Kho ISO Cứu Hộ & Hệ Điều Hành ({} bản)", RESCUE_CATALOG.len()))
                .size(18.0)
                .strong(),
        );
        ui.label(
            RichText::new("Windows (gốc & Ghost Spectre), CachyOS, EndeavourOS, Debian, công cụ cứu hộ và Android PC.")
                .color(self.muted()),
        );
        ui.add_space(10.0);

        ui.horizontal(|ui| {
            ui.add(
                egui::TextEdit::singleline(&mut self.rescue_search)
                    .hint_text("Tìm nhanh: Ghost Spectre, Win 10, CachyOS, Endeavour, Debian...")
                    .desired_width(ui.available_width() - 80.0),
            );
            if !self.rescue_search.is_empty() && ui.button("Xóa").clicked() {
                self.rescue_search.clear();
            }
        });

        ui.add_space(8.0);
        ui.horizontal_wrapped(|ui| {
            for grp in RescueGroup::ALL_GROUPS {
                let cnt = if grp == RescueGroup::All {
                    RESCUE_CATALOG.len()
                } else {
                    RESCUE_CATALOG.iter().filter(|i| i.group == grp).count()
                };
                let active = self.rescue_group == grp;
                let btn = egui::Button::new(
                    RichText::new(format!("{} ({cnt})", grp.label())).strong().color(if active {
                        Color32::from_rgb(4, 19, 13)
                    } else {
                        ui.visuals().text_color()
                    }),
                )
                .fill(if active {
                    self.accent()
                } else if self.dark_mode {
                    Color32::from_rgb(22, 32, 51)
                } else {
                    Color32::from_rgb(226, 232, 240)
                })
                .corner_radius(CornerRadius::same(20));
                if ui.add(btn).clicked() {
                    self.rescue_group = grp;
                }
            }
        });

        ui.add_space(10.0);
        let q = self.rescue_search.trim().to_lowercase();
        let mut shown = 0;

        for item in RESCUE_CATALOG {
            if self.rescue_group != RescueGroup::All && item.group != self.rescue_group {
                continue;
            }
            if !q.is_empty()
                && !item.name.to_lowercase().contains(&q)
                && !item.category.to_lowercase().contains(&q)
                && !item.summary.to_lowercase().contains(&q)
            {
                continue;
            }
            shown += 1;
            let color = match item.group {
                RescueGroup::Windows => Color32::from_rgb(56, 189, 248),
                RescueGroup::Linux => self.accent(),
                RescueGroup::Rescue => Color32::from_rgb(245, 158, 11),
                RescueGroup::Android => Color32::from_rgb(6, 182, 212),
                RescueGroup::All => self.accent(),
            };
            self.card_frame().show(ui, |ui| {
                ui.horizontal(|ui| {
                    ui.vertical(|ui| {
                        ui.horizontal_wrapped(|ui| {
                            ui.label(RichText::new(item.name).size(15.0).strong());
                            badge_pill(ui, item.category, color, self.dark_mode);
                            ui.label(RichText::new(item.size_hint).monospace().small().color(self.muted()));
                        });
                        ui.label(RichText::new(item.summary).color(self.muted()));
                        ui.label(RichText::new(format!("Khuyên dùng: {}", item.recommended_mode)).small());
                    });
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui
                            .add(
                                egui::Button::new(RichText::new("Mở trang tải").strong())
                                    .min_size(Vec2::new(112.0, 34.0))
                                    .corner_radius(CornerRadius::same(8)),
                            )
                            .clicked()
                        {
                            let _ = open::that(item.download_url);
                            self.show_toast(format!("Đã mở trang tải {}.", item.name));
                        }
                    });
                });
            });
            ui.add_space(8.0);
        }

        if shown == 0 {
            ui.label(RichText::new("Không tìm thấy bản ISO phù hợp với từ khóa vừa nhập.").color(self.muted()));
        }
    }

    fn ui_modals(&mut self, ctx: &egui::Context) {
        if self.confirm != ConfirmAction::None {
            let usb_desc = self
                .current_usb()
                .map(|d| d.display_name())
                .unwrap_or_else(|| "USB".to_string());
            let (title, body, cta) = match self.confirm {
                ConfirmAction::Flash => (
                    "Cảnh báo: Toàn bộ dữ liệu trên USB sẽ bị xóa!",
                    format!(
                        "Thiết bị đích: {usb_desc}\nTệp nguồn: {}\nChế độ: {}\n\nHành động này không thể hoàn tác.",
                        self.selected_image.as_ref().map(|i| i.filename.as_str()).unwrap_or(""),
                        if self.write_mode == WriteMode::WindowsUefiNtfs {
                            "Windows UEFI:NTFS (Chuẩn Rufus)"
                        } else {
                            "DD / Raw"
                        }
                    ),
                    "Xóa & Ghi USB",
                ),
                ConfirmAction::Format => (
                    "Xác nhận xóa sạch và định dạng USB?",
                    format!(
                        "Thiết bị: {usb_desc}\nĐịnh dạng mới: {} / {} ({})\n\nToàn bộ dữ liệu trên USB sẽ mất vĩnh viễn.",
                        if self.fmt_scheme == PartitionScheme::Gpt { "GPT" } else { "MBR" },
                        self.fmt_fs.diskpart_name().to_uppercase(),
                        self.fmt_label
                    ),
                    "Định dạng USB",
                ),
                ConfirmAction::None => ("", String::new(), ""),
            };

            egui::Window::new(title)
                .collapsible(false)
                .resizable(false)
                .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
                .show(ctx, |ui| {
                    ui.set_max_width(440.0);
                    ui.label(body);
                    ui.add_space(12.0);
                    ui.horizontal(|ui| {
                        if ui.button("Hủy bỏ").clicked() {
                            self.confirm = ConfirmAction::None;
                        }
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui
                                .add(
                                    egui::Button::new(RichText::new(cta).strong().color(Color32::WHITE))
                                        .fill(Color32::from_rgb(239, 68, 68)),
                                )
                                .clicked()
                            {
                                let act = self.confirm;
                                self.confirm = ConfirmAction::None;
                                match act {
                                    ConfirmAction::Flash => self.start_flash(),
                                    ConfirmAction::Format => self.start_format(),
                                    ConfirmAction::None => {}
                                }
                            }
                        });
                    });
                });
        }

        if self.show_log_modal {
            let mut open = self.show_log_modal;
            egui::Window::new("Nhật ký kỹ thuật RufusX")
                .open(&mut open)
                .default_size([560.0, 360.0])
                .show(ctx, |ui| {
                    let full = self.logs.join("\n");
                    egui::ScrollArea::vertical().max_height(280.0).show(ui, |ui| {
                        ui.label(RichText::new(&full).monospace().small());
                    });
                    ui.add_space(8.0);
                    if ui.button("Sao chép toàn bộ nhật ký").clicked() {
                        ui.ctx().copy_text(full);
                        self.show_toast("Đã sao chép nhật ký.");
                    }
                });
            self.show_log_modal = open;
        }
    }
}

fn hero_card(
    ui: &mut egui::Ui,
    tag: &str,
    title: &str,
    subtitle: &str,
    ready: bool,
    dark: bool,
    accent: Color32,
    muted: Color32,
) {
    let border = if ready {
        accent
    } else if dark {
        Color32::from_rgba_premultiplied(148, 163, 184, 48)
    } else {
        Color32::from_rgb(203, 213, 225)
    };
    let bg = if dark {
        if ready { Color32::from_rgb(16, 34, 48) } else { Color32::from_rgb(17, 26, 46) }
    } else {
        Color32::WHITE
    };
    egui::Frame::new()
        .fill(bg)
        .stroke(Stroke::new(1.0_f32, border))
        .corner_radius(CornerRadius::same(12))
        .inner_margin(Margin::same(12))
        .show(ui, |ui| {
            ui.set_min_width(ui.available_width());
            ui.horizontal(|ui| {
                let (rect, _) = ui.allocate_exact_size(Vec2::splat(9.0), egui::Sense::hover());
                ui.painter().circle_filled(rect.center(), 4.5, if ready { accent } else { muted });
                ui.label(RichText::new(tag).small().strong().color(muted));
            });
            ui.label(RichText::new(title).size(15.0).strong());
            ui.label(RichText::new(subtitle).small().color(muted));
        });
}

fn badge_pill(ui: &mut egui::Ui, text: &str, color: Color32, dark: bool) {
    let bg = Color32::from_rgba_unmultiplied(color.r(), color.g(), color.b(), if dark { 42 } else { 32 });
    let fg = if dark { color } else { Color32::from_rgb(15, 23, 42) };
    egui::Frame::new()
        .fill(bg)
        .stroke(Stroke::new(1.0_f32, Color32::from_rgba_unmultiplied(color.r(), color.g(), color.b(), 110)))
        .corner_radius(CornerRadius::same(20))
        .inner_margin(Margin::symmetric(8, 2))
        .show(ui, |ui| {
            ui.label(RichText::new(text).small().strong().color(fg));
        });
}

fn format_eta(sec: i64) -> String {
    if sec < 0 {
        return "--:--".to_string();
    }
    let m = sec / 60;
    let s = sec % 60;
    let h = m / 60;
    if h > 0 {
        format!("{h:02}:{:02}:{s:02}", m % 60)
    } else {
        format!("{m:02}:{s:02}")
    }
}

fn apply_theme(ctx: &egui::Context, dark: bool) {
    let mut visuals = if dark { egui::Visuals::dark() } else { egui::Visuals::light() };
    visuals.selection.bg_fill = if dark {
        Color32::from_rgb(16, 185, 129)
    } else {
        Color32::from_rgb(5, 150, 105)
    };
    visuals.selection.stroke = Stroke::new(1.0_f32, Color32::from_rgb(4, 19, 13));
    if dark {
        visuals.panel_fill = Color32::from_rgb(9, 14, 26);
        visuals.window_fill = Color32::from_rgb(17, 26, 46);
    }
    ctx.set_visuals(visuals);
}

/// Nạp font hệ thống hỗ trợ đầy đủ dấu tiếng Việt (Segoe UI trên Windows, Noto/DejaVu trên Linux).
fn install_vietnamese_font(ctx: &egui::Context) {
    let candidates = [
        r"C:\Windows\Fonts\segoeui.ttf",
        r"C:\Windows\Fonts\arial.ttf",
        "/usr/share/fonts/noto/NotoSans-Regular.ttf",
        "/usr/share/fonts/TTF/DejaVuSans.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    ];
    for path in candidates {
        if let Ok(bytes) = std::fs::read(path) {
            let mut fonts = egui::FontDefinitions::default();
            fonts
                .font_data
                .insert("vn_sys".to_owned(), Arc::new(egui::FontData::from_owned(bytes)));
            if let Some(prop) = fonts.families.get_mut(&egui::FontFamily::Proportional) {
                prop.insert(0, "vn_sys".to_owned());
            }
            ctx.set_fonts(fonts);
            break;
        }
    }
}
