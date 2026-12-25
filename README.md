# RufusX — Tạo USB Khởi Động & Cứu Hộ PC cho Linux và Android

<p align="center">
  <img src="assets/icons/rufusx-128.png" alt="Biểu tượng RufusX" width="112" height="112" />
</p>

**RufusX** là phiên bản viết lại hoàn toàn lấy cảm hứng từ **Rufus 4.16**, thiết kế chuyên biệt cho **Linux** và **Android** với mục tiêu cốt lõi: **ghi tệp ISO cứu hộ / cài đặt hệ điều hành ra USB ngay cả khi máy tính khác bị hỏng**, kể cả khi trên tay bạn chỉ có một chiếc điện thoại Android và cáp USB OTG (không cần Root).

---

## Tính năng nổi bật

### 1. Phiên bản Linux (`linux/` — GTK4 + Libadwaita)
- **Hai chế độ ghi như Rufus**:
  - **DD / Raw Streaming**: Ghi trực tiếp các tệp `.iso` Hybrid (Ubuntu, Mint, Fedora, Arch, SystemRescue, Rescuezilla, Ventoy, GParted Live), `.img`, `.raw`, `.bin` và **tự động giải nén streaming** cho `.gz`, `.xz`, `.zst`, `.bz2` không tốn dung lượng tạm.
  - **ISO File-Copy (UEFI)**: Tự tạo bảng phân vùng **GPT / MBR**, định dạng **FAT32 / exFAT / NTFS**, xả nội dung ISO Windows 10/11 bằng `7z`, tự động nhận diện `sources/install.wim` > 4 GB (hỗ trợ chia tệp bằng `wimsplit` nếu có).
- **Tùy chỉnh Windows User Experience (chuẩn Rufus 4.16)**: Tự sinh tệp `autounattend.xml` bỏ qua kiểm tra TPM 2.0 / Secure Boot / 4 GB RAM khi cứu máy đời cũ, bỏ qua bắt buộc tài khoản Microsoft Online, tắt câu hỏi quyền riêng tư, bật lại menu chuột phải cổ điển Windows 11, và tạo sẵn tài khoản cục bộ (hỗ trợ cả dấu chấm trong tên user).
- **Khóa an toàn đa lớp**: Tự động lọc và chặn tuyệt đối mọi ổ đĩa chứa `/`, `/boot`, `/home`, `[SWAP]` ở cả giao diện lẫn helper đặc quyền `pkexec`.
- **Báo cáo tốc độ cổng USB** (USB 2.0 / 3.0 / 3.2 / 4.0 / 4.1) từ `sysfs`.
- **Xác minh SHA-256 sau khi ghi**, tính mã băm **SHA-256 / MD5**, **Định dạng nhanh cứu USB lỗi phân vùng**, **Quét Bad Blocks (chỉ đọc)**, **Đẩy USB an toàn** (`udisksctl power-off`).

### 2. Phiên bản Android (`android/` — Kotlin + Jetpack Compose + USB OTG)
- **Ghi tệp ISO / IMG / `.img.gz` trực tiếp qua USB OTG — KHÔNG CẦN ROOT**: Cài đặt giao thức USB Mass Storage Bulk-Only Transport (CBW/CSW) cùng bộ lệnh SCSI (`INQUIRY`, `TEST UNIT READY`, `REQUEST SENSE`, `READ CAPACITY 10/16`, `READ 10`, `WRITE 10`, `SYNCHRONIZE CACHE 10`) chạy hoàn toàn ở user-space.
- **Giữ kết nối ổn định khi tắt màn hình**: Sử dụng Android Foreground Service kèm `PARTIAL_WAKE_LOCK` và thanh thông báo tiến độ thực (MB/s, %).
- **Phân tích cấu trúc ISO trước khi ghi**: Tự nhận diện Hybrid MBR/GPT, ISO-9660, El Torito, GZIP và cảnh báo sớm nếu chọn Windows ISO không hỗ trợ ghi DD trực tiếp.
- **Xác minh SHA-256 ngược từ USB** sau khi ghi xong để đảm bảo USB cứu hộ không lỗi bit.
- **Cứu & Format nhanh USB sang FAT32 ngay trên điện thoại**: Tự tạo MBR + VBR + FSInfo + bảng FAT32 sạch bằng Kotlin thuần sau khi ghi ISO xong, cùng công cụ **Wipe MBR/GPT** và **Quét Bad Blocks**.

### 3. Tính năng cứu hộ chung cho cả hai nền tảng
- **Kho ISO Cứu Hộ Chính Chủ**: Tích hợp sẵn danh mục đường dẫn tải chính thức của SystemRescue, Rescuezilla, Ventoy Live CD, GParted Live, Linux Mint, Ubuntu LTS, Memtest86+ và Windows 11.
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

### Trên Linux

Tải bản đóng gói sẵn tại [Releases](https://github.com/Reno-666/RufusX/releases) tương ứng với distro của bạn:

```bash
# Arch Linux / EndeavourOS / Manjaro
sudo pacman -U RufusX-v1.0.0-arch-linux-any.pkg.tar.zst

# Ubuntu / Debian / Linux Mint
sudo apt install ./RufusX-v1.0.0-linux-all.deb

# Mọi distro Linux (Portable — chạy ngay không cần cài)
tar -xzf RufusX-v1.0.0-linux-portable.tar.gz
cd RufusX-v1.0.0-linux-portable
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
