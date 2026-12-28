# RufusX — Tạo USB Khởi Động & Cứu Hộ PC cho Windows, Linux và Android

<p align="center">
  <img src="assets/icons/rufusx-128.png" alt="Biểu tượng RufusX" width="112" height="112" />
</p>

**RufusX** là phiên bản viết lại hoàn toàn lấy cảm hứng từ **Rufus 4.16**, thiết kế đồng bộ cho cả **Windows (`.exe`)**, **Linux (AppImage / Arch / Debian)** và **Android (USB OTG không cần Root)** với mục tiêu cốt lõi: **ghi tệp ISO cứu hộ / cài đặt hệ điều hành ra USB ngay cả khi máy tính khác bị hỏng**.

---

## Tính năng nổi bật

### 1. Phiên bản Linux (`linux/` — GTK4 + Libadwaita)
- **Hai chế độ ghi như Rufus**:
  - **DD / Raw Streaming**: Ghi trực tiếp các tệp `.iso` Hybrid (Ubuntu, Mint, Fedora, Arch, SystemRescue, Rescuezilla, Ventoy, GParted Live), `.img`, `.raw`, `.bin` và **tự động giải nén streaming** cho `.gz`, `.xz`, `.zst`, `.bz2` không tốn dung lượng tạm.
  - **Windows / ISO UEFI:NTFS chuẩn Rufus (Boot được Windows 7/8/10/11 100%)**: Tự động tạo **2 phân vùng chuẩn Rufus** — Phân vùng 1 (**exFAT** hoặc **NTFS**) chứa toàn bộ tệp Windows ISO (kể cả `sources/install.wim` > 4 GB mà không cần chia tệp!) + Phân vùng 2 (**`UEFI:NTFS` 1 MiB** nhúng sẵn driver `exfat_x64/aa64.efi` & `ntfs_x64/aa64.efi` của Rufus) để mọi mainboard UEFI đều boot thẳng vào bộ cài Windows. Tự động trích `efi/boot/bootx64.efi` từ `boot.wim` nếu ISO thiếu, và cài thêm GRUB Legacy BIOS (`ntldr /bootmgr`) nếu chọn MBR và máy có `grub-pc`.
- **Tùy chỉnh Windows User Experience (chuẩn Rufus 4.16)**: Tự sinh tệp `autounattend.xml` bỏ qua kiểm tra TPM 2.0 / Secure Boot / 4 GB RAM khi cứu máy đời cũ, bỏ qua bắt buộc tài khoản Microsoft Online, tắt câu hỏi quyền riêng tư, bật lại menu chuột phải cổ điển Windows 11, và tạo sẵn tài khoản cục bộ (hỗ trợ cả dấu chấm trong tên user).
- **Khóa an toàn đa lớp**: Tự động lọc và chặn tuyệt đối mọi ổ đĩa chứa `/`, `/boot`, `/home`, `[SWAP]` ở cả giao diện lẫn helper đặc quyền `pkexec`.
- **Báo cáo tốc độ cổng USB** (USB 2.0 / 3.0 / 3.2 / 4.0 / 4.1) từ `sysfs`.
- **Xác minh SHA-256 sau khi ghi**, tính mã băm **SHA-256 / MD5**, **Định dạng nhanh cứu USB lỗi phân vùng**, **Quét Bad Blocks (chỉ đọc)**, **Đẩy USB an toàn** (`udisksctl power-off`).

### 2. Phiên bản Android (`android/` — Kotlin + Jetpack Compose + USB OTG)
- **Ghi được hầu hết mọi ISO từ Windows, Linux & Android PC — KHÔNG CẦN ROOT**:
  - **Chế độ DD / Raw**: Ghi trực tiếp Linux Hybrid ISO (Ubuntu, Mint, Arch, Fedora, SystemRescue, Rescuezilla, Ventoy, GParted), **Android-x86 / Bliss OS**, `.img`, `.raw` và **giải nén streaming `.img.gz`** qua USB OTG Bulk-Only SCSI.
  - **Chế độ Windows UEFI:NTFS (chuẩn Rufus)**: Tự đọc trực tiếp cấu trúc **Windows UDF 1.02 / ISO-9660** (`UdfIsoReader`), tự tạo **MBR 2 phân vùng (exFAT hỗ trợ `install.wim` > 4 GB + phân vùng `UEFI:NTFS` 1 MiB)** và sinh luôn **`autounattend.xml`** (bỏ qua TPM/Secure Boot/4 GB RAM/Microsoft Account) ngay trên điện thoại Android!
- **Giữ kết nối ổn định khi tắt màn hình**: Sử dụng Android Foreground Service kèm `PARTIAL_WAKE_LOCK` và thanh thông báo tiến độ thực (MB/s, %).
- **Phân tích cấu trúc ISO trước khi ghi**: Tự nhận diện Hybrid MBR/GPT, ISO-9660, El Torito, GZIP và cảnh báo sớm nếu chọn Windows ISO không hỗ trợ ghi DD trực tiếp.
- **Xác minh SHA-256 ngược từ USB** sau khi ghi xong để đảm bảo USB cứu hộ không lỗi bit.
- **Cứu & Format nhanh USB sang FAT32 ngay trên điện thoại**: Tự tạo MBR + VBR + FSInfo + bảng FAT32 sạch bằng Kotlin thuần sau khi ghi ISO xong, cùng công cụ **Wipe MBR/GPT** và **Quét Bad Blocks**.

### 3. Phiên bản Windows (`windows/` — Rust Native `.exe` đơn tệp)
- **Đơn tệp `.exe` Portable (không cần cài đặt, không phụ thuộc Edge WebView2 / .NET / Python)**: Chạy mượt trên Windows 10, Windows 11, **Ghost Spectre Superlite** và cả môi trường **WinPE**.
- **Nhúng sẵn biểu tượng `rufusx.ico`, quyền quản trị UAC và `uefi-ntfs.img` (1 MiB)** ngay trong `.exe`.
- **Hai chế độ ghi hoàn chỉnh**:
  - **DD / Raw Streaming**: Khóa/gỡ phân vùng qua Win32 API (`FSCTL_LOCK_VOLUME` / `FSCTL_DISMOUNT_VOLUME`), ghi trực tiếp vào `\\.\PhysicalDriveN` (tự giải nén `.gz`/`.xz`) + xác minh **SHA-256 ngược**.
  - **Windows UEFI:NTFS (Chuẩn Rufus)**: Tự tạo 2 phân vùng (**NTFS/exFAT** hỗ trợ `install.wim` > 4 GB + phân vùng **`UEFI:NTFS` 1 MiB**), mount ISO bằng `Mount-DiskImage` + sao chép siêu tốc bằng `robocopy` và tạo **`autounattend.xml`** (bỏ TPM/Secure Boot/RAM/MSA + menu chuột phải cổ điển Win 11).
- **Khóa an toàn tuyệt đối**: Chặn mọi ổ `IsSystem`, `IsBoot` và ổ gắn trong (không bao giờ ghi nhầm ổ `C:\`).

### 4. Tính năng cứu hộ chung cho cả ba nền tảng
- **Kho 22 ISO Cứu Hộ & Hệ Điều Hành (có tìm kiếm & lọc danh mục)**: Windows 11/10 gốc, Ghost Spectre Win 10/11 Superlite, Hiren's BootCD PE, CachyOS, EndeavourOS, Debian, Arch, Ubuntu, Linux Mint, Fedora, Zorin OS, Bazzite, Kali Linux, Ventoy, SystemRescue, Rescuezilla, GParted Live, Memtest86+, Bliss OS và FydeOS.
- **Giao diện Dark OLED & Light Mode** theo hệ thống thiết kế tại [`design-system/rufusx/MASTER.md`](design-system/rufusx/MASTER.md): tương phản chuẩn WCAG AA, icon vector đồng nhất, số liệu tốc độ/ETA dạng `tabular-nums`, hộp thoại xác nhận 2 lớp chống ghi nhầm USB, nhật ký kỹ thuật sao chép nhanh.
- **Bộ biểu tượng mới**: Vector SVG/PNG cho Linux (`assets/icons/`) và Adaptive Icon + Monochrome Icon cho Android 13+.

---

## Cấu trúc thư mục

```text
RufusX/
├── assets/icons/              # Biểu tượng vector SVG và PNG đa độ phân giải
├── design-system/rufusx/      # Hệ thống thiết kế UI/UX (MASTER.md, tokens)
├── linux/                     # Ứng dụng Linux (Python 3 + GTK4 + Libadwaita)
│   ├── rufusx.py
│   ├── engine/                # iso_inspector, device_manager, win_unattend, flash_helper
│   ├── ui/style.css
│   ├── packaging/             # Desktop entry & Polkit policy
│   ├── install.sh
│   └── tests/test_engine.py
├── android/                   # Ứng dụng Android (Kotlin + Jetpack Compose + Material 3)
│   └── app/src/main/java/com/rufusx/app/
│       ├── MainActivity.kt
│       ├── usb/               # ScsiMassStorage, IsoInspector, Fat32Formatter, FlashService
│       ├── data/RescueCatalog.kt
│       └── ui/                # Theme, RufusXViewModel, RufusXScreen
└── .github/workflows/ci.yml   # CI tự động chạy test Linux và build APK Android
```

---

## Hướng dẫn cài đặt & sử dụng

### Trên Windows

Tải trực tiếp tệp đơn **`RufusX-v1.3.0-windows-x64.exe`** tại [Releases](https://github.com/Reno-666/RufusX/releases) rồi nhấp đúp để chạy ngay (Windows sẽ hiện hộp thoại UAC xin quyền Administrator để ghi USB).

Tự biên dịch từ mã nguồn trên Windows (cần Rust toolchain):
```powershell
cd windows
cargo test
cargo build --release
# Tệp .exe nằm tại: windows\target\release\rufusx.exe
```

### Trên Linux

Tải bản đóng gói sẵn tại [Releases](https://github.com/Reno-666/RufusX/releases) tương ứng với distro của bạn:

```bash
# Chạy ngay KHÔNG cần cài đặt (AppImage — mọi distro Linux x86_64)
chmod +x RufusX-v1.2.0-x86_64.AppImage
./RufusX-v1.2.0-x86_64.AppImage

# Arch Linux / EndeavourOS / Manjaro
sudo pacman -U RufusX-v1.2.0-arch-linux-any.pkg.tar.zst

# Ubuntu / Debian / Linux Mint
sudo apt install ./RufusX-v1.2.0-linux-all.deb

# Portable (.tar.gz)
tar -xzf RufusX-v1.2.0-linux-portable.tar.gz
cd RufusX-v1.2.0-linux-portable
./rufusx-run.sh   # hoặc ./install.sh để thêm vào menu ứng dụng
```

Yêu cầu hệ thống: Python 3.10+, GTK 4, Libadwaita 1 (`python-gobject`, `gtk4`, `libadwaita`), `polkit` (`pkexec`), `parted`, `dosfstools`, `7z` (tùy chọn thêm `exfatprogs`, `ntfs-3g`, `wimtools`).

```bash
# Chạy trực tiếp từ mã nguồn
python3 linux/rufusx.py

# Tự đóng gói bản phát hành Linux (.pkg.tar.zst, .deb, .tar.gz)
bash linux/build_packages.sh 1.0.0

# Chạy bộ kiểm thử đơn vị
python3 -m unittest discover -s linux/tests -v
```

### Trên Android

Yêu cầu: Android 8.0+ (API 26+) hỗ trợ USB Host (OTG) và cáp chuyển đổi USB-C/Micro-USB sang USB-A OTG.

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
# Tệp APK đầu ra nằm tại: android/app/build/outputs/apk/debug/app-debug.apk
```

Cài đặt lên điện thoại bằng ADB:

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

> **Mẹo tạo USB cài Windows từ điện thoại Android**: Tải **Ventoy Live CD ISO** trong tab *Cứu hộ PC*, ghi Ventoy vào USB bằng RufusX Android, sau đó chép thẳng tệp `Win11.iso` hoặc nhiều tệp Linux ISO vào phân vùng USB là khởi động cài được ngay!

---

## Giấy phép

Phát hành theo giấy phép mã nguồn mở **GNU General Public License v3.0 (GPL-3.0)**, tôn trọng tinh thần tự do và minh bạch của dự án Rufus gốc.
