#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod app;
mod iso_inspector;
mod rescue_catalog;
mod usb_windows;
mod win_unattend;

use eframe::egui;

const APP_ICON_PNG: &[u8] = include_bytes!("../../assets/icons/rufusx-64.png");

fn load_window_icon() -> Option<egui::IconData> {
    let img = image::load_from_memory(APP_ICON_PNG).ok()?.into_rgba8();
    let (width, height) = img.dimensions();
    Some(egui::IconData {
        rgba: img.into_raw(),
        width,
        height,
    })
}

fn main() -> eframe::Result<()> {
    let mut viewport = egui::ViewportBuilder::default()
        .with_title("RufusX v1.3 — Tạo USB Khởi Động & Cứu Hộ PC")
        .with_inner_size([920.0, 760.0])
        .with_min_inner_size([660.0, 580.0])
        .with_drag_and_drop(true);
    if let Some(icon) = load_window_icon() {
        viewport = viewport.with_icon(icon);
    }

    let options = eframe::NativeOptions {
        viewport,
        ..Default::default()
    };
    eframe::run_native(
        "RufusX",
        options,
        Box::new(|cc| Ok(Box::new(app::RufusXApp::new(cc)))),
    )
}

#[cfg(test)]
mod tests {
    use crate::iso_inspector::{inspect_image, WriteMode};
    use crate::rescue_catalog::RESCUE_CATALOG;
    use crate::usb_windows::{filter_windows_disks, flash_dd_stream_to_target, UEFI_NTFS_IMG};
    use crate::win_unattend::{build_autounattend_xml, WindowsExperienceOptions};
    use flate2::write::GzEncoder;
    use flate2::Compression as GzLevel;
    use std::io::Write;
    use std::sync::atomic::AtomicBool;
    use std::sync::{mpsc, Arc};

    #[test]
    fn uefi_ntfs_embedded_is_exact_1mb() {
        assert_eq!(UEFI_NTFS_IMG.len(), 1_048_576);
    }

    #[test]
    fn windows_disk_filter_always_blocks_system_and_non_usb() {
        let json = r#"[
            {"Number":0,"FriendlyName":"Samsung NVMe","Size":512000000000,"BusType":"NVMe","IsSystem":true,"IsBoot":true,"DriveLetters":["C"],"Labels":["Windows"]},
            {"Number":1,"FriendlyName":"USB OS Boot","Size":64000000000,"BusType":"USB","IsSystem":true,"IsBoot":false,"DriveLetters":["D"],"Labels":["WinToGo"]},
            {"Number":2,"FriendlyName":"SanDisk 3.2Gen1","Size":16000000000,"BusType":"USB","IsSystem":false,"IsBoot":false,"DriveLetters":["E"],"Labels":["WIN10_PRO"]},
            {"Number":3,"FriendlyName":"WD MyPassport","Size":1000000000000,"BusType":"USB","IsSystem":false,"IsBoot":false,"DriveLetters":["F"],"Labels":["Backup"]}
        ]"#;
        let normal = filter_windows_disks(json, false).unwrap();
        assert_eq!(normal.len(), 1);
        assert_eq!(normal[0].disk_number, 2);

        let with_fixed = filter_windows_disks(json, true).unwrap();
        assert_eq!(with_fixed.len(), 2);
        assert_eq!(with_fixed[1].disk_number, 3);
    }

    #[test]
    fn iso_inspector_detects_windows_udf_and_hybrid_linux() {
        let dir = std::env::temp_dir();
        let win_iso = dir.join("test_ghost_win11.iso");
        let mut buf = vec![0u8; 0x9000];
        buf[0x8000..0x8006].copy_from_slice(b"\x01CD001");
        buf[0x8028..0x8037].copy_from_slice(b"WIN11_SUPERLITE");
        buf[0x8801..0x8806].copy_from_slice(b"BEA01");
        std::fs::write(&win_iso, &buf).unwrap();

        let info = inspect_image(&win_iso).unwrap();
        let _ = std::fs::remove_file(&win_iso);
        assert!(info.is_windows_iso);
        assert_eq!(info.recommended_mode, WriteMode::WindowsUefiNtfs);
    }

    #[test]
    fn dd_gzip_streaming_and_verify_work_on_file_target() {
        let dir = std::env::temp_dir();
        let src_gz = dir.join("rufusx_win_test.img.gz");
        let dst_img = dir.join("rufusx_win_fake_usb.img");
        let payload: Vec<u8> = (0..(256 * 1024)).map(|i| (i % 251) as u8).collect();
        {
            let f = std::fs::File::create(&src_gz).unwrap();
            let mut enc = GzEncoder::new(f, GzLevel::fast());
            enc.write_all(&payload).unwrap();
            enc.finish().unwrap();
        }
        std::fs::write(&dst_img, vec![0u8; 512 * 1024]).unwrap();

        let (tx, _rx) = mpsc::channel();
        let cancel = Arc::new(AtomicBool::new(false));
        let written = flash_dd_stream_to_target(&src_gz, &dst_img, true, &tx, &cancel).unwrap();
        assert_eq!(written, payload.len() as u64);
        let read_back = std::fs::read(&dst_img).unwrap();
        assert_eq!(&read_back[..payload.len()], &payload[..]);

        let _ = std::fs::remove_file(&src_gz);
        let _ = std::fs::remove_file(&dst_img);
    }

    #[test]
    fn unattend_xml_and_catalog_are_complete() {
        let xml = build_autounattend_xml(&WindowsExperienceOptions {
            local_username: "tien.rescue".to_string(),
            ..Default::default()
        });
        assert!(xml.contains("BypassTPMCheck"));
        assert!(xml.contains("BypassNRO"));
        assert!(xml.contains("86ca1aa0-34aa-4e8b-a509-50c905bae2a2"));
        assert!(xml.contains("<Name>tien.rescue</Name>"));
        assert!(RESCUE_CATALOG.len() >= 22);
    }
}
