//! Phân tích tệp ảnh ISO/IMG/RAW/nén và tính mã băm SHA-256 / MD5.

use md5::Md5;
use sha2::{Digest, Sha256};
use std::fs::File;
use std::io::{self, Read};
use std::path::{Path, PathBuf};

const GZIP_MAGIC: &[u8] = &[0x1f, 0x8b];
const XZ_MAGIC: &[u8] = &[0xfd, 0x37, 0x7a, 0x58, 0x5a, 0x00];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Compression {
    None,
    Gzip,
    Xz,
}

impl Compression {
    pub fn label(self) -> &'static str {
        match self {
            Self::None => "none",
            Self::Gzip => "GZIP",
            Self::Xz => "XZ",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WriteMode {
    DdRaw,
    WindowsUefiNtfs,
}

#[derive(Debug, Clone)]
pub struct ImageInfo {
    pub path: PathBuf,
    pub filename: String,
    pub size_bytes: u64,
    pub compression: Compression,
    pub is_iso9660: bool,
    pub is_udf: bool,
    pub is_el_torito: bool,
    pub is_hybrid_mbr: bool,
    pub is_gpt: bool,
    pub is_windows_iso: bool,
    pub is_android_iso: bool,
    pub volume_label: String,
    pub recommended_mode: WriteMode,
    pub warnings: Vec<String>,
}

pub fn format_bytes(bytes: u64) -> String {
    const UNITS: [&str; 5] = ["B", "KB", "MB", "GB", "TB"];
    let mut val = bytes as f64;
    let mut idx = 0;
    while val >= 1024.0 && idx < UNITS.len() - 1 {
        val /= 1024.0;
        idx += 1;
    }
    if idx == 0 {
        format!("{bytes} B")
    } else {
        format!("{val:.1} {}", UNITS[idx])
    }
}

pub fn detect_compression(header: &[u8]) -> Compression {
    if header.starts_with(GZIP_MAGIC) {
        Compression::Gzip
    } else if header.starts_with(XZ_MAGIC) {
        Compression::Xz
    } else {
        Compression::None
    }
}

pub fn inspect_image(path: &Path) -> io::Result<ImageInfo> {
    let meta = std::fs::metadata(path)?;
    let size_bytes = meta.len();
    let filename = path
        .file_name()
        .map(|s| s.to_string_lossy().to_string())
        .unwrap_or_else(|| "image.iso".to_string());

    let mut file = File::open(path)?;
    let mut head = vec![0u8; 0x9000];
    let n = read_up_to(&mut file, &mut head)?;
    head.truncate(n);

    let compression = detect_compression(&head);
    let mut info = ImageInfo {
        path: path.to_path_buf(),
        filename: filename.clone(),
        size_bytes,
        compression,
        is_iso9660: false,
        is_udf: false,
        is_el_torito: false,
        is_hybrid_mbr: false,
        is_gpt: false,
        is_windows_iso: false,
        is_android_iso: false,
        volume_label: String::new(),
        recommended_mode: WriteMode::DdRaw,
        warnings: Vec::new(),
    };

    if compression != Compression::None {
        info.warnings.push(format!(
            "Tệp nén ({}): RufusX sẽ giải nén trực tiếp trong lúc ghi chế độ DD.",
            compression.label()
        ));
        return Ok(info);
    }

    if head.len() >= 512 && head[510] == 0x55 && head[511] == 0xaa {
        if head[446..510].iter().any(|&b| b != 0) {
            info.is_hybrid_mbr = true;
        }
    }
    if head.len() >= 520 && &head[512..520] == b"EFI PART" {
        info.is_gpt = true;
    }
    if head.len() >= 0x8050 && &head[0x8000..0x8006] == b"\x01CD001" {
        info.is_iso9660 = true;
        let raw_lbl = &head[0x8028..0x8048];
        info.volume_label = String::from_utf8_lossy(raw_lbl)
            .replace('\0', "")
            .trim()
            .to_string();
    }
    if head.len() >= 0x8828 && &head[0x8800..0x8806] == b"\x00CD001" {
        if head[0x8807..0x8828]
            .windows(9)
            .any(|w| w == b"EL TORITO")
        {
            info.is_el_torito = true;
        }
    }
    if head.len() > 0x8000 {
        let region = &head[0x8000..];
        if region.windows(5).any(|w| w == b"BEA01" || w == b"NSR02" || w == b"NSR03") {
            info.is_udf = true;
        }
    }

    let lower = filename.to_lowercase();
    let lbl_up = info.volume_label.to_uppercase();
    info.is_android_iso = lower.contains("bliss")
        || lower.contains("android-x86")
        || lower.contains("fydeos")
        || lbl_up.contains("ANDROID");

    // Nhận diện Windows ISO (kể cả Ghost Spectre, Windows 10/11 gốc, Hiren's BootCD PE)
    info.is_windows_iso = !info.is_hybrid_mbr
        && (info.is_udf || info.is_iso9660)
        && (lower.contains("win10")
            || lower.contains("win11")
            || lower.contains("windows")
            || lower.contains("ghost")
            || lower.contains("hbcd")
            || lower.contains("hiren")
            || lower.contains("wpe")
            || lbl_up.starts_with("CCCOMA")
            || lbl_up.starts_with("ESD-ISO")
            || lbl_up.contains("WIN10")
            || lbl_up.contains("WIN11")
            || lbl_up.contains("HBCD")
            || info.is_udf);

    if info.is_windows_iso {
        info.recommended_mode = WriteMode::WindowsUefiNtfs;
        info.warnings.push(
            "Phát hiện Windows / WinPE ISO: tự chọn chế độ 'Windows UEFI:NTFS' (2 phân vùng NTFS/exFAT + UEFI:NTFS 1 MiB) hỗ trợ install.wim > 4 GB."
                .to_string(),
        );
    } else if info.is_hybrid_mbr || info.is_gpt {
        info.recommended_mode = WriteMode::DdRaw;
    } else if !info.is_el_torito {
        info.warnings.push(
            "Không tìm thấy chữ ký khởi động chuẩn (MBR/GPT/El Torito) trong phần đầu tệp."
                .to_string(),
        );
    }

    Ok(info)
}

fn read_up_to(file: &mut File, buf: &mut [u8]) -> io::Result<usize> {
    let mut total = 0;
    while total < buf.len() {
        let n = file.read(&mut buf[total..])?;
        if n == 0 {
            break;
        }
        total += n;
    }
    Ok(total)
}

pub fn compute_checksums<F, C>(path: &Path, mut on_progress: F, is_cancelled: C) -> io::Result<(String, String)>
where
    F: FnMut(u64, u64),
    C: Fn() -> bool,
{
    let total = std::fs::metadata(path)?.len();
    let mut file = File::open(path)?;
    let mut sha = Sha256::new();
    let mut md5 = Md5::new();
    let mut buf = vec![0u8; 2 * 1024 * 1024];
    let mut read_bytes = 0u64;

    loop {
        if is_cancelled() {
            return Err(io::Error::new(io::ErrorKind::Interrupted, "Đã hủy tính mã kiểm tra."));
        }
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        sha.update(&buf[..n]);
        md5.update(&buf[..n]);
        read_bytes += n as u64;
        on_progress(read_bytes, total);
    }

    Ok((to_hex(&sha.finalize()), to_hex(&md5.finalize())))
}

pub fn to_hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}
