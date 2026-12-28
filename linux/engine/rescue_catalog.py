"""Danh mục 22 bản ISO Windows, Linux, Cứu hộ và Android PC cho RufusX."""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class RescueIsoItem:
    id: str
    name: str
    group: str  # windows | linux | rescue | android
    category: str
    size_hint: str
    recommended_mode: str
    summary: str
    download_url: str


RESCUE_GROUPS: list[tuple[str, str]] = [
    ("all", "Tất cả"),
    ("windows", "Windows"),
    ("linux", "Linux"),
    ("rescue", "Cứu hộ"),
    ("android", "Android PC"),
]

RESCUE_CATALOG: list[RescueIsoItem] = [
    # ── Windows (Chính chủ & Cộng đồng tối ưu) ──────────────────────────────────
    RescueIsoItem(
        id="win11",
        name="Windows 11 ISO (Microsoft)",
        group="windows",
        category="Windows Chính chủ",
        size_hint="~5.4 GB",
        recommended_mode="Windows UEFI:NTFS",
        summary="Bản Windows 11 gốc từ Microsoft. RufusX tự tạo 2 phân vùng exFAT/NTFS + UEFI:NTFS và autounattend.xml bỏ qua TPM/MSA.",
        download_url="https://www.microsoft.com/software-download/windows11",
    ),
    RescueIsoItem(
        id="win10",
        name="Windows 10 ISO (Microsoft)",
        group="windows",
        category="Windows Chính chủ",
        size_hint="~5.0 GB",
        recommended_mode="Windows UEFI:NTFS",
        summary="Bản Windows 10 gốc ổn định từ Microsoft, tương thích rộng cho máy tính văn phòng và phần cứng đời cũ.",
        download_url="https://www.microsoft.com/software-download/windows10ISO",
    ),
    RescueIsoItem(
        id="ghost_win11",
        name="Ghost Spectre Windows 11 Superlite",
        group="windows",
        category="Windows Tối ưu (Cộng đồng)",
        size_hint="~3.4 GB",
        recommended_mode="Windows UEFI:NTFS",
        summary="Bản Windows 11 rút gọn tối đa cho gaming và máy cấu hình yếu. Lấy link tải trong mô tả video kênh chính chủ @GHOSTSPECTRE để tránh trang giả mạo.",
        download_url="https://www.youtube.com/@GHOSTSPECTRE/videos",
    ),
    RescueIsoItem(
        id="ghost_win10",
        name="Ghost Spectre Windows 10 Superlite",
        group="windows",
        category="Windows Tối ưu (Cộng đồng)",
        size_hint="~2.8 GB",
        recommended_mode="Windows UEFI:NTFS",
        summary="Bản Windows 10 Superlite nhẹ RAM/CPU với Ghost Toolbox. Lấy link trong phần mô tả video chính chủ @GHOSTSPECTRE (chỉ nên dùng cho máy cá nhân/gaming).",
        download_url="https://www.youtube.com/@GHOSTSPECTRE/videos",
    ),
    RescueIsoItem(
        id="hirens",
        name="Hiren's BootCD PE (Win11 Live)",
        group="windows",
        category="Windows PE Cứu hộ",
        size_hint="~3.2 GB",
        recommended_mode="Windows UEFI:NTFS",
        summary="Môi trường Windows 11 PE chạy thẳng từ USB với đầy đủ công cụ cứu dữ liệu, kiểm tra ổ cứng, sửa boot và khôi phục hệ thống.",
        download_url="https://www.hirensbootcd.org/download/",
    ),
    # ── Linux (Đa dạng cho cứu hộ, desktop, gaming & máy cũ) ────────────────────
    RescueIsoItem(
        id="cachyos",
        name="CachyOS",
        group="linux",
        category="Linux Hiệu năng cao",
        size_hint="~2.7 GB",
        recommended_mode="DD / Raw",
        summary="Bản Linux nền Arch tối ưu kernel BORE và gói x86-64-v3/v4, phản hồi cực mượt cho máy tính hiện đại và chơi game.",
        download_url="https://cachyos.org/download/",
    ),
    RescueIsoItem(
        id="endeavouros",
        name="EndeavourOS",
        group="linux",
        category="Linux Arch-based",
        size_hint="~2.8 GB",
        recommended_mode="DD / Raw",
        summary="Bản Linux gần Arch thuần gọn nhẹ với trình cài đồ họa Calamares nhanh gọn, dễ tùy chọn KDE/GNOME/XFCE.",
        download_url="https://endeavouros.com/#Download",
    ),
    RescueIsoItem(
        id="debian",
        name="Debian (Netinst & Live)",
        group="linux",
        category="Linux Ổn định",
        size_hint="~650 MB – 3.2 GB",
        recommended_mode="DD / Raw",
        summary="Hệ điều hành Linux bền bỉ huyền thoại, ít lỗi vặt, phù hợp máy chủ, máy làm việc lâu dài và PC cấu hình thấp.",
        download_url="https://www.debian.org/download",
    ),
    RescueIsoItem(
        id="archlinux",
        name="Arch Linux",
        group="linux",
        category="Linux Tối giản",
        size_hint="~1.2 GB",
        recommended_mode="DD / Raw",
        summary="Bản cài tối giản kèm công cụ archinstall và đầy đủ tiện ích terminal cứu hộ chroot, phân vùng, mạng.",
        download_url="https://archlinux.org/download/",
    ),
    RescueIsoItem(
        id="ubuntu",
        name="Ubuntu 24.04 LTS Desktop",
        group="linux",
        category="Linux Phổ thông",
        size_hint="~5.9 GB",
        recommended_mode="DD / Raw",
        summary="Khởi động Live Linux đầy đủ trình duyệt và quản lý tệp để cứu dữ liệu nhanh hoặc cài mới ổn định dài hạn.",
        download_url="https://ubuntu.com/download/desktop",
    ),
    RescueIsoItem(
        id="mint",
        name="Linux Mint Cinnamon",
        group="linux",
        category="Linux Dễ dùng",
        size_hint="~2.8 GB",
        recommended_mode="DD / Raw",
        summary="Giao diện trực quan giống Windows, nhẹ và chạy Live rất nhanh trên laptop đời cũ.",
        download_url="https://linuxmint.com/download.php",
    ),
    RescueIsoItem(
        id="fedora",
        name="Fedora Workstation",
        group="linux",
        category="Linux Hiện đại",
        size_hint="~2.3 GB",
        recommended_mode="DD / Raw",
        summary="Cập nhật nhân Linux và phần mềm mới nhanh nhưng vẫn rất ổn định, hỗ trợ phần cứng laptop đời mới xuất sắc.",
        download_url="https://fedoraproject.org/workstation/download",
    ),
    RescueIsoItem(
        id="zorin",
        name="Zorin OS Core / Lite",
        group="linux",
        category="Linux Cho máy cũ",
        size_hint="~3.4 GB",
        recommended_mode="DD / Raw",
        summary="Thiết kế đẹp mắt thân thiện người chuyển từ Windows, có bản Lite hồi sinh máy tính cũ chạy mượt.",
        download_url="https://zorin.com/os/download/",
    ),
    RescueIsoItem(
        id="bazzite",
        name="Bazzite (Gaming Linux)",
        group="linux",
        category="Linux Gaming",
        size_hint="~5.5 GB",
        recommended_mode="DD / Raw",
        summary="Hệ điều hành chuyên chơi game (Steam, Proton, NVIDIA/AMD sẵn sàng) theo kiểu SteamOS cho PC và máy cầm tay.",
        download_url="https://bazzite.gg/",
    ),
    RescueIsoItem(
        id="kali",
        name="Kali Linux Live",
        group="linux",
        category="Linux Bảo mật & Mạng",
        size_hint="~4.1 GB",
        recommended_mode="DD / Raw",
        summary="Chạy Live trực tiếp từ USB với bộ công cụ kiểm tra mạng, chẩn đoán hệ thống và phục hồi điều tra số.",
        download_url="https://www.kali.org/get-kali/#kali-live",
    ),
    # ── Cứu hộ & Công cụ phần cứng ──────────────────────────────────────────────
    RescueIsoItem(
        id="ventoy",
        name="Ventoy Live CD",
        group="rescue",
        category="Đa năng Multi-ISO",
        size_hint="~200 MB",
        recommended_mode="DD / Raw",
        summary="Tạo USB đa khởi động: chỉ cần chép nhiều file ISO Windows/Linux vào USB là chọn boot được ngay không cần format lại.",
        download_url="https://www.ventoy.net/en/download.html",
    ),
    RescueIsoItem(
        id="systemrescue",
        name="SystemRescue",
        group="rescue",
        category="Cứu hộ Hệ thống",
        size_hint="~1.2 GB",
        recommended_mode="DD / Raw",
        summary="Bộ công cụ sửa GRUB, cứu dữ liệu, kiểm tra ổ cứng/NVMe và sửa phân vùng khi PC không vào được hệ điều hành.",
        download_url="https://www.system-rescue.org/Download/",
    ),
    RescueIsoItem(
        id="rescuezilla",
        name="Rescuezilla",
        group="rescue",
        category="Sao lưu & Phục hồi",
        size_hint="~1.4 GB",
        recommended_mode="DD / Raw",
        summary="Giao diện đồ họa trực quan sao lưu và khôi phục nguyên ổ đĩa (tương thích Clonezilla) trước khi cài lại máy.",
        download_url="https://rescuezilla.com/download",
    ),
    RescueIsoItem(
        id="gparted",
        name="GParted Live",
        group="rescue",
        category="Phân vùng ổ đĩa",
        size_hint="~550 MB",
        recommended_mode="DD / Raw",
        summary="Chỉnh sửa, sửa lỗi bảng phân vùng GPT/MBR, thay đổi kích thước ổ đĩa không mất dữ liệu.",
        download_url="https://gparted.org/download.php",
    ),
    RescueIsoItem(
        id="memtest86",
        name="Memtest86+",
        group="rescue",
        category="Chẩn đoán RAM",
        size_hint="~15 MB",
        recommended_mode="DD / Raw",
        summary="Kiểm tra lỗi RAM vật lý chuyên sâu khi máy tính hay bị màn hình xanh (BSOD) hoặc treo đột ngột.",
        download_url="https://www.memtest.org/",
    ),
    # ── Android cho PC ──────────────────────────────────────────────────────────
    RescueIsoItem(
        id="blissos",
        name="Bliss OS (Android PC x86_64)",
        group="android",
        category="Android cho PC",
        size_hint="~2.4 GB",
        recommended_mode="DD / Raw",
        summary="Chạy Android đầy đủ trên PC/Laptop x86_64, hỗ trợ khởi động cả UEFI lẫn BIOS từ USB.",
        download_url="https://blissos.org/#download",
    ),
    RescueIsoItem(
        id="fydeos",
        name="FydeOS (ChromeOS + Android)",
        group="android",
        category="Android / ChromeOS PC",
        size_hint="~2.2 GB",
        recommended_mode="DD / Raw",
        summary="Hệ điều hành nhẹ nền ChromiumOS hỗ trợ chạy ứng dụng Android và Linux mượt mà trên laptop cũ.",
        download_url="https://fydeos.io/download/pc/",
    ),
]
