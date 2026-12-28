//! Lõi quản lý thiết bị USB và ghi đĩa Native cho Windows (DD/Raw, Windows UEFI:NTFS, Format, Bad Blocks).

use crate::iso_inspector::{detect_compression, format_bytes, to_hex, Compression};
use crate::win_unattend::{build_autounattend_xml, WindowsExperienceOptions};
use flate2::read::GzDecoder;
use serde::Deserialize;
use sha2::{Digest, Sha256};
use std::fs::{File, OpenOptions};
use std::io::{self, Read, Seek, SeekFrom, Write};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::Sender;
use std::sync::Arc;
use std::time::Instant;
use xz2::read::XzDecoder;

/// Nhúng thẳng tệp uefi-ntfs.img (1 MiB chính chủ Rufus) vào trong RufusX.exe để hoạt động 100% offline.
pub const UEFI_NTFS_IMG: &[u8] = include_bytes!("../../assets/uefi-ntfs.img");
const CHUNK_SIZE: usize = 4 * 1024 * 1024;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WindowsUsbDevice {
    pub disk_number: u32,
    pub friendly_name: String,
    pub size_bytes: u64,
    pub bus_type: String,
    pub is_read_only: bool,
    pub drive_letters: Vec<String>,
    pub labels: Vec<String>,
}

#[allow(dead_code)]
impl WindowsUsbDevice {
    pub fn physical_path(&self) -> String {
        format!(r"\\.\PhysicalDrive{}", self.disk_number)
    }

    pub fn display_name(&self) -> String {
        let letters = if self.drive_letters.is_empty() {
            String::new()
        } else {
            format!(" · {}", self.drive_letters.join(", "))
        };
        let lbls = if self.labels.is_empty() {
            String::new()
        } else {
            format!(" · {}", self.labels.iter().take(2).cloned().collect::<Vec<_>>().join(", "))
        };
        format!(
            "{} ({}{}{}) [Disk {}]",
            self.friendly_name,
            format_bytes(self.size_bytes),
            letters,
            lbls,
            self.disk_number
        )
    }

    pub fn signature(&self) -> (u32, u64, Vec<String>, Vec<String>) {
        (
            self.disk_number,
            self.size_bytes,
            self.drive_letters.clone(),
            self.labels.clone(),
        )
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PartitionScheme {
    Gpt,
    Mbr,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TargetFs {
    Ntfs,
    ExFat,
    Fat32,
}

impl TargetFs {
    pub fn diskpart_name(self) -> &'static str {
        match self {
            Self::Ntfs => "ntfs",
            Self::ExFat => "exfat",
            Self::Fat32 => "fat32",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Ntfs => "NTFS + UEFI:NTFS",
            Self::ExFat => "exFAT + UEFI:NTFS",
            Self::Fat32 => "FAT32",
        }
    }
}

#[derive(Debug, Clone)]
pub enum WorkerEvent {
    Stage(String),
    Log(String),
    Progress {
        percent: f32, // < 0 là indeterminate
        written: u64,
        speed_mbps: f64,
        eta_sec: i64,
    },
    Checksums {
        filename: String,
        sha256: String,
        md5: String,
    },
    Done(String),
    Error(String),
}

#[derive(Debug, Deserialize)]
struct RawDiskJson {
    #[serde(rename = "Number")]
    number: u32,
    #[serde(rename = "FriendlyName", default)]
    friendly_name: String,
    #[serde(rename = "Size", default)]
    size: u64,
    #[serde(rename = "BusType", default)]
    bus_type: String,
    #[serde(rename = "IsSystem", default)]
    is_system: bool,
    #[serde(rename = "IsBoot", default)]
    is_boot: bool,
    #[serde(rename = "IsReadOnly", default)]
    is_read_only: bool,
    #[serde(rename = "DriveLetters", default)]
    drive_letters: Vec<String>,
    #[serde(rename = "Labels", default)]
    labels: Vec<String>,
}

/// Lọc JSON ổ đĩa từ Windows Storage CIM — luôn chặn tuyệt đối ổ System/Boot và ổ gắn trong.
pub fn filter_windows_disks(json_text: &str, include_fixed_usb: bool) -> Result<Vec<WindowsUsbDevice>, String> {
    let trimmed = json_text.trim();
    if trimmed.is_empty() || trimmed == "null" {
        return Ok(Vec::new());
    }
    let raw_list: Vec<RawDiskJson> = if trimmed.starts_with('[') {
        serde_json::from_str(trimmed).map_err(|e| format!("Lỗi đọc JSON Get-Disk: {e}"))?
    } else {
        let one: RawDiskJson = serde_json::from_str(trimmed).map_err(|e| format!("Lỗi đọc JSON Get-Disk: {e}"))?;
        vec![one]
    };

    let mut out = Vec::new();
    for d in raw_list {
        // Khóa an toàn tuyệt đối: không bao giờ hiển thị ổ hệ điều hành hoặc ổ chứa phân vùng Boot
        if d.is_system || d.is_boot || d.size == 0 {
            continue;
        }
        let bus = d.bus_type.to_uppercase();
        let is_usb = bus == "USB" || bus == "SD" || bus == "MMC";
        if !is_usb {
            continue;
        }
        if !include_fixed_usb && d.size > 256 * 1024 * 1024 * 1024 {
            continue;
        }
        out.push(WindowsUsbDevice {
            disk_number: d.number,
            friendly_name: if d.friendly_name.trim().is_empty() {
                format!("USB Disk {}", d.number)
            } else {
                d.friendly_name.trim().to_string()
            },
            size_bytes: d.size,
            bus_type: bus,
            is_read_only: d.is_read_only,
            drive_letters: d
                .drive_letters
                .into_iter()
                .filter(|s| !s.trim().is_empty())
                .map(|s| format!("{}:", s.trim().trim_end_matches(':')))
                .collect(),
            labels: d.labels.into_iter().filter(|s| !s.trim().is_empty()).collect(),
        });
    }
    Ok(out)
}

#[allow(dead_code)]
pub fn sanitize_volume_label(label: &str, fs: TargetFs) -> String {
    let clean: String = label
        .to_uppercase()
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-' || *c == ' ')
        .collect();
    let trimmed = clean.trim();
    let fallback = if trimmed.is_empty() { "RUFUSX" } else { trimmed };
    let max_len = match fs {
        TargetFs::Fat32 => 11,
        TargetFs::ExFat | TargetFs::Ntfs => 15,
    };
    fallback.chars().take(max_len).collect()
}

/// Ghi DD + giải nén streaming (.gz/.xz) + xác minh SHA-256 trên luồng file/thiết bị bất kỳ (dùng chung cả cho test!).
pub fn flash_dd_stream_to_target(
    image_path: &Path,
    target_path: &Path,
    verify: bool,
    tx: &Sender<WorkerEvent>,
    cancel: &Arc<AtomicBool>,
) -> Result<u64, String> {
    let mut probe = File::open(image_path).map_err(|e| format!("Không mở được tệp nguồn: {e}"))?;
    let mut magic = [0u8; 16];
    let n = probe.read(&mut magic).map_err(|e| format!("Lỗi đọc đầu tệp: {e}"))?;
    let comp = detect_compression(&magic[..n]);
    let total_size = if comp == Compression::None {
        Some(std::fs::metadata(image_path).map(|m| m.len()).unwrap_or(0))
    } else {
        None
    };

    let src_file = File::open(image_path).map_err(|e| format!("Không mở được tệp ảnh: {e}"))?;
    let mut reader: Box<dyn Read> = match comp {
        Compression::None => Box::new(src_file),
        Compression::Gzip => Box::new(GzDecoder::new(src_file)),
        Compression::Xz => Box::new(XzDecoder::new(src_file)),
    };

    let _ = tx.send(WorkerEvent::Stage(format!(
        "Đang ghi trực tiếp (DD{}) vào {}...",
        if comp == Compression::None {
            "".to_string()
        } else {
            format!(" + giải nén {}", comp.label())
        },
        target_path.display()
    )));

    let mut dst = OpenOptions::new()
        .read(true)
        .write(true)
        .open(target_path)
        .map_err(|e| format!("Không mở được đích ghi {} (cần chạy quyền Administrator): {e}", target_path.display()))?;

    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; CHUNK_SIZE];
    let mut written: u64 = 0;
    let started = Instant::now();
    let mut last_emit = Instant::now();

    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err("Người dùng đã hủy quá trình ghi.".to_string());
        }
        let mut filled = 0;
        while filled < buf.len() {
            let r = reader
                .read(&mut buf[filled..])
                .map_err(|e| format!("Lỗi đọc luồng ảnh: {e}"))?;
            if r == 0 {
                break;
            }
            filled += r;
        }
        if filled == 0 {
            break;
        }
        if verify {
            hasher.update(&buf[..filled]);
        }
        // Windows raw disk yêu cầu ghi theo bội số sector 512 byte
        let aligned = ((filled + 511) / 512) * 512;
        if aligned > filled {
            buf[filled..aligned].fill(0);
        }
        dst.write_all(&buf[..aligned])
            .map_err(|e| format!("Lỗi ghi dữ liệu xuống USB tại offset {written}: {e}"))?;
        written += filled as u64;

        if last_emit.elapsed().as_millis() >= 250 {
            let elapsed = started.elapsed().as_secs_f64().max(0.001);
            let bps = written as f64 / elapsed;
            let pct = total_size
                .map(|t| if t > 0 { (written as f32 * 100.0) / t as f32 } else { 0.0 })
                .unwrap_or(-1.0);
            let eta = total_size
                .map(|t| if t > written && bps > 0.0 { ((t - written) as f64 / bps) as i64 } else { 0 })
                .unwrap_or(-1);
            let _ = tx.send(WorkerEvent::Progress {
                percent: pct,
                written,
                speed_mbps: bps / (1024.0 * 1024.0),
                eta_sec: eta,
            });
            last_emit = Instant::now();
        }
    }

    let _ = tx.send(WorkerEvent::Stage("Đang đồng bộ bộ đệm phần cứng USB (Flush)...".to_string()));
    dst.flush().map_err(|e| format!("Lỗi flush bộ đệm: {e}"))?;
    dst.sync_all().map_err(|e| format!("Lỗi sync USB: {e}"))?;

    if verify {
        let expected = to_hex(&hasher.finalize());
        let _ = tx.send(WorkerEvent::Stage("Đang đọc ngược lại dữ liệu USB để xác minh SHA-256...".to_string()));
        dst.seek(SeekFrom::Start(0))
            .map_err(|e| format!("Không thể đưa con trỏ về đầu USB để xác minh: {e}"))?;
        let mut verifier = Sha256::new();
        let mut read_back: u64 = 0;
        let v_started = Instant::now();
        let mut v_emit = Instant::now();

        while read_back < written {
            if cancel.load(Ordering::Relaxed) {
                return Err("Đã hủy bước xác minh SHA-256.".to_string());
            }
            let rem = (written - read_back) as usize;
            let req = rem.min(CHUNK_SIZE);
            let aligned = ((req + 511) / 512) * 512;
            let r = dst
                .read(&mut buf[..aligned])
                .map_err(|e| format!("Lỗi đọc lại từ USB tại offset {read_back}: {e}"))?;
            if r == 0 {
                return Err("USB kết thúc sớm trong lúc xác minh SHA-256.".to_string());
            }
            let take = r.min(req);
            verifier.update(&buf[..take]);
            read_back += take as u64;

            if v_emit.elapsed().as_millis() >= 250 || read_back >= written {
                let elapsed = v_started.elapsed().as_secs_f64().max(0.001);
                let bps = read_back as f64 / elapsed;
                let pct = (read_back as f32 * 100.0) / written.max(1) as f32;
                let eta = if written > read_back && bps > 0.0 {
                    ((written - read_back) as f64 / bps) as i64
                } else {
                    0
                };
                let _ = tx.send(WorkerEvent::Progress {
                    percent: pct,
                    written: read_back,
                    speed_mbps: bps / (1024.0 * 1024.0),
                    eta_sec: eta,
                });
                v_emit = Instant::now();
            }
        }

        let actual = to_hex(&verifier.finalize());
        let _ = tx.send(WorkerEvent::Log(format!("SHA-256 nguồn: {expected}")));
        let _ = tx.send(WorkerEvent::Log(format!("SHA-256 USB  : {actual}")));
        if actual != expected {
            return Err("XÁC MINH THẤT BẠI: Dữ liệu trên USB không khớp SHA-256 nguồn!".to_string());
        }
        let _ = tx.send(WorkerEvent::Log("Xác minh SHA-256 khớp 100%!".to_string()));
    }

    Ok(written)
}

#[cfg(windows)]
mod win_impl {
    use super::*;
    use std::ffi::OsStr;
    use std::os::windows::ffi::OsStrExt;
    use std::os::windows::process::CommandExt;
    use std::process::Command;
    use windows_sys::Win32::Foundation::{CloseHandle, INVALID_HANDLE_VALUE};
    use windows_sys::Win32::Storage::FileSystem::{
        CreateFileW, FILE_SHARE_READ, FILE_SHARE_WRITE, OPEN_EXISTING,
    };
    use windows_sys::Win32::System::IO::DeviceIoControl;
    use windows_sys::Win32::System::Ioctl::{FSCTL_DISMOUNT_VOLUME, FSCTL_LOCK_VOLUME};

    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    const GENERIC_READ: u32 = 0x8000_0000;
    const GENERIC_WRITE: u32 = 0x4000_0000;

    fn run_powershell(script: &str) -> Result<String, String> {
        let out = Command::new("powershell.exe")
            .args(["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script])
            .creation_flags(CREATE_NO_WINDOW)
            .output()
            .map_err(|e| format!("Không chạy được PowerShell: {e}"))?;
        let stdout = String::from_utf8_lossy(&out.stdout).to_string();
        let stderr = String::from_utf8_lossy(&out.stderr).to_string();
        if !out.status.success() {
            return Err(format!("PowerShell lỗi: {}", stderr.trim()));
        }
        Ok(stdout)
    }

    fn run_diskpart(commands: &str, tx: &Sender<WorkerEvent>) -> Result<(), String> {
        let tmp = std::env::temp_dir().join(format!("rufusx_dp_{}.txt", std::process::id()));
        std::fs::write(&tmp, commands).map_err(|e| format!("Không tạo được script diskpart: {e}"))?;
        let _ = tx.send(WorkerEvent::Log(format!("DiskPart:\n{}", commands.trim())));
        let out = Command::new("diskpart.exe")
            .args(["/s", &tmp.to_string_lossy()])
            .creation_flags(CREATE_NO_WINDOW)
            .output();
        let _ = std::fs::remove_file(&tmp);
        let out = out.map_err(|e| format!("Không chạy được diskpart.exe: {e}"))?;
        let stdout = String::from_utf8_lossy(&out.stdout);
        let stderr = String::from_utf8_lossy(&out.stderr);
        if !stdout.trim().is_empty() {
            let _ = tx.send(WorkerEvent::Log(stdout.trim().to_string()));
        }
        if !out.status.success() {
            return Err(format!("DiskPart thất bại: {} {}", stderr.trim(), stdout.trim()));
        }
        Ok(())
    }

    fn lock_and_dismount_letters(letters: &[String], tx: &Sender<WorkerEvent>) {
        for letter in letters {
            let clean = letter.trim().trim_end_matches(':');
            if clean.is_empty() {
                continue;
            }
            let vol = format!(r"\\.\{clean}:");
            let wide: Vec<u16> = OsStr::new(&vol).encode_wide().chain(std::iter::once(0)).collect();
            unsafe {
                let h = CreateFileW(
                    wide.as_ptr(),
                    GENERIC_READ | GENERIC_WRITE,
                    FILE_SHARE_READ | FILE_SHARE_WRITE,
                    std::ptr::null(),
                    OPEN_EXISTING,
                    0,
                    std::ptr::null_mut(),
                );
                if h != INVALID_HANDLE_VALUE {
                    let mut br = 0u32;
                    let _ = DeviceIoControl(h, FSCTL_LOCK_VOLUME, std::ptr::null(), 0, std::ptr::null_mut(), 0, &mut br, std::ptr::null_mut());
                    let _ = DeviceIoControl(h, FSCTL_DISMOUNT_VOLUME, std::ptr::null(), 0, std::ptr::null_mut(), 0, &mut br, std::ptr::null_mut());
                    let _ = CloseHandle(h);
                    let _ = tx.send(WorkerEvent::Log(format!("Đã khóa và tháo phân vùng {clean}:")));
                }
            }
        }
    }

    pub fn list_usb_devices(include_fixed_usb: bool) -> Result<Vec<WindowsUsbDevice>, String> {
        let ps = r#"
$ErrorActionPreference = 'SilentlyContinue'
$disks = Get-Disk | Where-Object { $_.BusType -in @('USB','SD','MMC') -and -not $_.IsSystem -and -not $_.IsBoot }
$res = @()
foreach ($d in $disks) {
    $parts = Get-Partition -DiskNumber $d.Number
    $letters = @()
    $labels = @()
    foreach ($p in $parts) {
        if ($p.DriveLetter) {
            $letters += [string]$p.DriveLetter
            $v = Get-Volume -DriveLetter $p.DriveLetter
            if ($v -and $v.FileSystemLabel) { $labels += [string]$v.FileSystemLabel }
        }
    }
    $res += [PSCustomObject]@{
        Number = [int]$d.Number
        FriendlyName = [string]$d.FriendlyName
        Size = [uint64]$d.Size
        BusType = [string]$d.BusType
        IsSystem = [bool]$d.IsSystem
        IsBoot = [bool]$d.IsBoot
        IsReadOnly = [bool]$d.IsReadOnly
        DriveLetters = $letters
        Labels = $labels
    }
}
$res | ConvertTo-Json -Depth 4 -Compress
"#;
        let json = run_powershell(ps)?;
        filter_windows_disks(&json, include_fixed_usb)
    }

    fn verify_disk_is_safe(disk_number: u32) -> Result<(), String> {
        let ps = format!(
            "$d = Get-Disk -Number {disk_number}; if (-not $d) {{ throw 'Không thấy đĩa' }}; \
             if ($d.IsSystem -or $d.IsBoot) {{ throw 'BỊ CHẶN AN TOÀN: Ổ đĩa chứa hệ điều hành Windows!' }}; \
             if ($d.BusType -notin @('USB','SD','MMC')) {{ throw ('BỊ CHẶN AN TOÀN: Không phải thiết bị USB (' + $d.BusType + ')') }}"
        );
        run_powershell(&ps).map(|_| ())
    }

    pub fn flash_dd_windows(
        device: &WindowsUsbDevice,
        image_path: &Path,
        verify: bool,
        tx: &Sender<WorkerEvent>,
        cancel: &Arc<AtomicBool>,
    ) -> Result<u64, String> {
        verify_disk_is_safe(device.disk_number)?;
        let _ = tx.send(WorkerEvent::Stage(format!(
            "Đang gỡ phân vùng và làm sạch Disk {}...",
            device.disk_number
        )));
        lock_and_dismount_letters(&device.drive_letters, tx);
        run_diskpart(&format!("select disk {}\nattributes disk clear readonly\nclean\n", device.disk_number), tx)?;

        let phys = device.physical_path();
        flash_dd_stream_to_target(image_path, Path::new(&phys), verify, tx, cancel)
    }

    pub fn flash_windows_iso(
        device: &WindowsUsbDevice,
        image_path: &Path,
        scheme: PartitionScheme,
        fs: TargetFs,
        label: &str,
        wue: &WindowsExperienceOptions,
        tx: &Sender<WorkerEvent>,
        cancel: &Arc<AtomicBool>,
    ) -> Result<(), String> {
        verify_disk_is_safe(device.disk_number)?;
        let safe_label = sanitize_volume_label(label, fs);
        let disk_mb = device.size_bytes / (1024 * 1024);
        if disk_mb < 64 {
            return Err("USB quá nhỏ (< 64 MB) để tạo USB cài Windows.".to_string());
        }

        let use_uefi_ntfs = matches!(fs, TargetFs::Ntfs | TargetFs::ExFat);
        let _ = tx.send(WorkerEvent::Stage(format!(
            "Đang tạo phân vùng {} ({}) trên Disk {}...",
            if scheme == PartitionScheme::Gpt { "GPT" } else { "MBR" },
            fs.label(),
            device.disk_number
        )));
        lock_and_dismount_letters(&device.drive_letters, tx);

        let convert = if scheme == PartitionScheme::Gpt { "convert gpt" } else { "convert mbr" };
        let dp_script = if use_uefi_ntfs {
            let p1_mb = disk_mb.saturating_sub(4); // Chừa 1 MiB đầu + 1 MiB UEFI:NTFS + 2 MiB dự phòng GPT
            if scheme == PartitionScheme::Gpt {
                format!(
                    "select disk {}\nattributes disk clear readonly\nclean\n{}\n\
                     create partition primary size={}\nformat fs={} quick label=\"{}\"\nassign\n\
                     create partition primary size=1\nset id=c12a7328-f81f-11d2-ba4b-00a0c93ec93b override\n",
                    device.disk_number, convert, p1_mb, fs.diskpart_name(), safe_label
                )
            } else {
                format!(
                    "select disk {}\nattributes disk clear readonly\nclean\n{}\n\
                     create partition primary size={}\nactive\nformat fs={} quick label=\"{}\"\nassign\n\
                     create partition primary size=1\nset id=ef override\n",
                    device.disk_number, convert, p1_mb, fs.diskpart_name(), safe_label
                )
            }
        } else {
            format!(
                "select disk {}\nattributes disk clear readonly\nclean\n{}\n\
                 create partition primary\n{}format fs=fat32 quick label=\"{}\"\nassign\n",
                device.disk_number,
                convert,
                if scheme == PartitionScheme::Mbr { "active\n" } else { "" },
                safe_label
            )
        };
        run_diskpart(&dp_script, tx)?;

        // Lấy ký tự ổ đĩa của phân vùng 1 và byte offset của phân vùng 2 (UEFI:NTFS)
        let info_ps = format!(
            "$p1 = (Get-Partition -DiskNumber {} | Sort-Object PartitionNumber)[0]; \
             $p2 = (Get-Partition -DiskNumber {} | Sort-Object PartitionNumber)[1]; \
             \"$($p1.DriveLetter)|$($p2.Offset)\"",
            device.disk_number, device.disk_number
        );
        let raw_info = run_powershell(&info_ps)?;
        let mut parts = raw_info.trim().split('|');
        let usb_letter = parts.next().unwrap_or("").trim().to_string();
        let p2_offset: u64 = parts.next().unwrap_or("0").trim().parse().unwrap_or(0);
        if usb_letter.is_empty() {
            return Err("Không lấy được ký tự ổ đĩa USB mới tạo sau khi phân vùng.".to_string());
        }

        if use_uefi_ntfs {
            if p2_offset == 0 {
                return Err("Không xác định được vị trí phân vùng UEFI:NTFS ở cuối USB.".to_string());
            }
            let _ = tx.send(WorkerEvent::Stage(
                "Đang ghi trình nạp UEFI:NTFS (1 MiB chuẩn Rufus) vào phân vùng 2...".to_string(),
            ));
            let mut raw_disk = OpenOptions::new()
                .read(true)
                .write(true)
                .open(device.physical_path())
                .map_err(|e| format!("Không mở được ổ đĩa vật lý để ghi UEFI:NTFS: {e}"))?;
            raw_disk
                .seek(SeekFrom::Start(p2_offset))
                .map_err(|e| format!("Lỗi seek tới offset phân vùng UEFI:NTFS: {e}"))?;
            raw_disk
                .write_all(UEFI_NTFS_IMG)
                .map_err(|e| format!("Lỗi ghi uefi-ntfs.img: {e}"))?;
            raw_disk.sync_all().map_err(|e| format!("Lỗi sync UEFI:NTFS: {e}"))?;
            let _ = tx.send(WorkerEvent::Log(format!(
                "Đã ghi xong uefi-ntfs.img (1 MiB) tại offset {p2_offset}."
            )));
        }

        // Mount Windows ISO bằng PowerShell native rồi sao chép siêu tốc bằng Robocopy
        let iso_escaped = image_path.to_string_lossy().replace('\'', "''");
        let _ = tx.send(WorkerEvent::Stage("Đang gắn kết tệp Windows ISO (Mount-DiskImage)...".to_string()));
        let iso_letter = run_powershell(&format!(
            "$img = Mount-DiskImage -ImagePath '{iso_escaped}' -PassThru; \
             Start-Sleep -Milliseconds 600; \
             ($img | Get-Volume).DriveLetter"
        ))?
        .trim()
        .to_string();

        if iso_letter.is_empty() {
            let _ = run_powershell(&format!("Dismount-DiskImage -ImagePath '{iso_escaped}'"));
            return Err("Windows không thể mount tệp ISO này. Hãy kiểm tra tệp ISO không bị hỏng.".to_string());
        }

        let copy_result = (|| -> Result<(), String> {
            let _ = tx.send(WorkerEvent::Stage(format!(
                "Đang sao chép toàn bộ tệp Windows từ {iso_letter}:\\ sang {usb_letter}:\\ (Robocopy)..."
            )));
            let _ = tx.send(WorkerEvent::Progress {
                percent: -1.0,
                written: 0,
                speed_mbps: 0.0,
                eta_sec: -1,
            });
            let rc = Command::new("robocopy.exe")
                .args([
                    &format!("{iso_letter}:\\"),
                    &format!("{usb_letter}:\\"),
                    "/E",
                    "/R:1",
                    "/W:1",
                    "/MT:4",
                    "/NP",
                    "/NFL",
                    "/NDL",
                ])
                .creation_flags(CREATE_NO_WINDOW)
                .status()
                .map_err(|e| format!("Không chạy được robocopy.exe: {e}"))?;

            // Robocopy trả mã 0..7 là thành công; >= 8 mới là lỗi
            if rc.code().unwrap_or(16) >= 8 {
                return Err(format!("Robocopy sao chép ISO gặp lỗi (mã {:?}).", rc.code()));
            }
            if cancel.load(Ordering::Relaxed) {
                return Err("Đã hủy quá trình tạo USB Windows.".to_string());
            }

            // Tạo autounattend.xml chuẩn Rufus 4.16 nếu bật
            if wue.is_any_active() {
                let xml_path = Path::new(&format!("{usb_letter}:\\autounattend.xml"));
                std::fs::write(xml_path, build_autounattend_xml(wue))
                    .map_err(|e| format!("Không ghi được autounattend.xml: {e}"))?;
                let _ = tx.send(WorkerEvent::Log("Đã tạo autounattend.xml (Windows User Experience) trên USB.".to_string()));
            }
            Ok(())
        })();

        let _ = run_powershell(&format!("Dismount-DiskImage -ImagePath '{iso_escaped}'"));
        copy_result
    }

    pub fn format_usb_windows(
        device: &WindowsUsbDevice,
        scheme: PartitionScheme,
        fs: TargetFs,
        label: &str,
        tx: &Sender<WorkerEvent>,
    ) -> Result<(), String> {
        verify_disk_is_safe(device.disk_number)?;
        let safe_label = sanitize_volume_label(label, fs);
        let convert = if scheme == PartitionScheme::Gpt { "convert gpt" } else { "convert mbr" };
        let _ = tx.send(WorkerEvent::Stage(format!(
            "Đang xóa sạch và định dạng {} ({}) cho Disk {}...",
            if scheme == PartitionScheme::Gpt { "GPT" } else { "MBR" },
            fs.diskpart_name().to_uppercase(),
            device.disk_number
        )));
        lock_and_dismount_letters(&device.drive_letters, tx);
        let dp = format!(
            "select disk {}\nattributes disk clear readonly\nclean\n{}\ncreate partition primary\nformat fs={} quick label=\"{}\"\nassign\n",
            device.disk_number, convert, fs.diskpart_name(), safe_label
        );
        run_diskpart(&dp, tx)
    }

    pub fn scan_bad_blocks_windows(
        device: &WindowsUsbDevice,
        tx: &Sender<WorkerEvent>,
        cancel: &Arc<AtomicBool>,
    ) -> Result<u64, String> {
        verify_disk_is_safe(device.disk_number)?;
        let total = device.size_bytes.min(512 * 1024 * 1024); // Quét nhanh 512 MiB đầu
        let _ = tx.send(WorkerEvent::Stage(format!(
            "Đang quét Bad Blocks (chỉ đọc {}) trên Disk {}...",
            format_bytes(total),
            device.disk_number
        )));
        let mut dev = File::open(device.physical_path())
            .map_err(|e| format!("Không mở được ổ đĩa để quét Bad Blocks: {e}"))?;
        let mut buf = vec![0u8; 1024 * 1024];
        let mut scanned = 0u64;
        let mut bad = 0u64;
        let started = Instant::now();
        let mut last_emit = Instant::now();

        while scanned < total {
            if cancel.load(Ordering::Relaxed) {
                return Err("Đã hủy quét Bad Blocks.".to_string());
            }
            let req = ((total - scanned) as usize).min(buf.len());
            match dev.read(&mut buf[..req]) {
                Ok(0) => break,
                Ok(n) => scanned += n as u64,
                Err(e) => {
                    bad += 1;
                    let _ = tx.send(WorkerEvent::Log(format!("Khối lỗi tại offset {scanned}: {e}")));
                    scanned += req as u64;
                    let _ = dev.seek(SeekFrom::Start(scanned));
                }
            }
            if last_emit.elapsed().as_millis() >= 250 || scanned >= total {
                let speed = scanned as f64 / started.elapsed().as_secs_f64().max(0.001);
                let _ = tx.send(WorkerEvent::Progress {
                    percent: (scanned as f32 * 100.0) / total.max(1) as f32,
                    written: scanned,
                    speed_mbps: speed / (1024.0 * 1024.0),
                    eta_sec: if speed > 0.0 { ((total - scanned) as f64 / speed) as i64 } else { 0 },
                });
                last_emit = Instant::now();
            }
        }
        Ok(bad)
    }
}

#[cfg(not(windows))]
mod win_impl {
    use super::*;

    pub fn list_usb_devices(_include_fixed_usb: bool) -> Result<Vec<WindowsUsbDevice>, String> {
        Ok(Vec::new())
    }

    pub fn flash_dd_windows(
        _device: &WindowsUsbDevice,
        _image_path: &Path,
        _verify: bool,
        _tx: &Sender<WorkerEvent>,
        _cancel: &Arc<AtomicBool>,
    ) -> Result<u64, String> {
        Err("Chức năng ghi ổ đĩa Windows chỉ hoạt động khi chạy RufusX.exe trên Windows.".to_string())
    }

    pub fn flash_windows_iso(
        _device: &WindowsUsbDevice,
        _image_path: &Path,
        _scheme: PartitionScheme,
        _fs: TargetFs,
        _label: &str,
        _wue: &WindowsExperienceOptions,
        _tx: &Sender<WorkerEvent>,
        _cancel: &Arc<AtomicBool>,
    ) -> Result<(), String> {
        Err("Chức năng ghi Windows ISO chỉ hoạt động khi chạy RufusX.exe trên Windows.".to_string())
    }

    pub fn format_usb_windows(
        _device: &WindowsUsbDevice,
        _scheme: PartitionScheme,
        _fs: TargetFs,
        _label: &str,
        _tx: &Sender<WorkerEvent>,
    ) -> Result<(), String> {
        Err("Chức năng định dạng Windows chỉ hoạt động khi chạy RufusX.exe trên Windows.".to_string())
    }

    pub fn scan_bad_blocks_windows(
        _device: &WindowsUsbDevice,
        _tx: &Sender<WorkerEvent>,
        _cancel: &Arc<AtomicBool>,
    ) -> Result<u64, String> {
        Err("Chức năng quét Bad Blocks Windows chỉ hoạt động khi chạy RufusX.exe trên Windows.".to_string())
    }
}

pub use win_impl::{
    flash_dd_windows, flash_windows_iso, format_usb_windows, list_usb_devices, scan_bad_blocks_windows,
};
