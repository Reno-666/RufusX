package com.rufusx.app.data

enum class RescueGroup(val label: String) {
    ALL("Tất cả"),
    WINDOWS("Windows"),
    LINUX("Linux"),
    RESCUE("Cứu hộ"),
    ANDROID("Android PC")
}

data class RescueIsoItem(
    val id: String,
    val name: String,
    val group: RescueGroup,
    val category: String,
    val sizeHint: String,
    val androidReadyNote: String,
    val summary: String,
    val downloadUrl: String
)

object RescueCatalog {
    val items: List<RescueIsoItem> = listOf(
        // Windows
        RescueIsoItem(
            id = "win11",
            name = "Windows 11 ISO (Microsoft)",
            group = RescueGroup.WINDOWS,
            category = "Windows Chính chủ",
            sizeHint = "~5.4 GB",
            androidReadyNote = "Ghi thẳng Windows UEFI:NTFS",
            summary = "Bản Windows 11 gốc từ Microsoft. RufusX Android tự tạo 2 phân vùng exFAT + UEFI:NTFS và autounattend.xml bỏ qua TPM/MSA.",
            downloadUrl = "https://www.microsoft.com/software-download/windows11"
        ),
        RescueIsoItem(
            id = "win10",
            name = "Windows 10 ISO (Microsoft)",
            group = RescueGroup.WINDOWS,
            category = "Windows Chính chủ",
            sizeHint = "~5.0 GB",
            androidReadyNote = "Ghi thẳng Windows UEFI:NTFS",
            summary = "Bản Windows 10 gốc ổn định từ Microsoft, tương thích rộng cho máy tính văn phòng và phần cứng đời cũ.",
            downloadUrl = "https://www.microsoft.com/software-download/windows10ISO"
        ),
        RescueIsoItem(
            id = "ghost_win11",
            name = "Ghost Spectre Windows 11 Superlite",
            group = RescueGroup.WINDOWS,
            category = "Windows Tối ưu (Cộng đồng)",
            sizeHint = "~3.4 GB",
            androidReadyNote = "Ghi thẳng Windows UEFI:NTFS",
            summary = "Bản Windows 11 rút gọn cực nhẹ cho gaming và máy yếu. Lấy link trong mô tả video kênh chính chủ @GHOSTSPECTRE để tránh trang giả mạo.",
            downloadUrl = "https://www.youtube.com/@GHOSTSPECTRE/videos"
        ),
        RescueIsoItem(
            id = "ghost_win10",
            name = "Ghost Spectre Windows 10 Superlite",
            group = RescueGroup.WINDOWS,
            category = "Windows Tối ưu (Cộng đồng)",
            sizeHint = "~2.8 GB",
            androidReadyNote = "Ghi thẳng Windows UEFI:NTFS",
            summary = "Bản Windows 10 Superlite nhẹ RAM/CPU kèm Ghost Toolbox. Lấy link trong phần mô tả video chính chủ @GHOSTSPECTRE.",
            downloadUrl = "https://www.youtube.com/@GHOSTSPECTRE/videos"
        ),
        RescueIsoItem(
            id = "hirens",
            name = "Hiren's BootCD PE (Win11 Live)",
            group = RescueGroup.WINDOWS,
            category = "Windows PE Cứu hộ",
            sizeHint = "~3.2 GB",
            androidReadyNote = "Ghi thẳng Windows UEFI:NTFS",
            summary = "Môi trường Windows 11 PE chạy thẳng từ USB với đầy đủ công cụ cứu dữ liệu, test ổ cứng và sửa boot PC hỏng.",
            downloadUrl = "https://www.hirensbootcd.org/download/"
        ),
        // Linux
        RescueIsoItem(
            id = "cachyos",
            name = "CachyOS",
            group = RescueGroup.LINUX,
            category = "Linux Hiệu năng cao",
            sizeHint = "~2.7 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Bản Linux nền Arch tối ưu kernel BORE và gói x86-64-v3/v4, phản hồi cực mượt cho máy hiện đại và chơi game.",
            downloadUrl = "https://cachyos.org/download/"
        ),
        RescueIsoItem(
            id = "endeavouros",
            name = "EndeavourOS",
            group = RescueGroup.LINUX,
            category = "Linux Arch-based",
            sizeHint = "~2.8 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Bản Linux gần Arch thuần gọn nhẹ với trình cài Calamares nhanh gọn, hỗ trợ KDE/GNOME/XFCE.",
            downloadUrl = "https://endeavouros.com/#Download"
        ),
        RescueIsoItem(
            id = "debian",
            name = "Debian (Netinst & Live)",
            group = RescueGroup.LINUX,
            category = "Linux Ổn định",
            sizeHint = "~650 MB – 3.2 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Hệ điều hành Linux bền bỉ huyền thoại, ít lỗi vặt, phù hợp máy chủ và máy tính cấu hình thấp.",
            downloadUrl = "https://www.debian.org/download"
        ),
        RescueIsoItem(
            id = "archlinux",
            name = "Arch Linux",
            group = RescueGroup.LINUX,
            category = "Linux Tối giản",
            sizeHint = "~1.2 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Bản cài tối giản kèm archinstall và đầy đủ tiện ích terminal cứu hộ chroot, phân vùng, mạng.",
            downloadUrl = "https://archlinux.org/download/"
        ),
        RescueIsoItem(
            id = "ubuntu",
            name = "Ubuntu 24.04 LTS Desktop",
            group = RescueGroup.LINUX,
            category = "Linux Phổ thông",
            sizeHint = "~5.9 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Chạy Live Linux đầy đủ trình duyệt và quản lý tệp để cứu dữ liệu nhanh hoặc cài mới ổn định dài hạn.",
            downloadUrl = "https://ubuntu.com/download/desktop"
        ),
        RescueIsoItem(
            id = "mint",
            name = "Linux Mint Cinnamon",
            group = RescueGroup.LINUX,
            category = "Linux Dễ dùng",
            sizeHint = "~2.8 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Giao diện quen thuộc giống Windows, nhẹ và chạy Live rất nhanh trên laptop cũ.",
            downloadUrl = "https://linuxmint.com/download.php"
        ),
        RescueIsoItem(
            id = "fedora",
            name = "Fedora Workstation",
            group = RescueGroup.LINUX,
            category = "Linux Hiện đại",
            sizeHint = "~2.3 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Cập nhật nhân Linux và phần mềm mới nhanh, hỗ trợ phần cứng laptop đời mới rất tốt.",
            downloadUrl = "https://fedoraproject.org/workstation/download"
        ),
        RescueIsoItem(
            id = "zorin",
            name = "Zorin OS Core / Lite",
            group = RescueGroup.LINUX,
            category = "Linux Cho máy cũ",
            sizeHint = "~3.4 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Giao diện tinh tế dễ dùng cho người chuyển từ Windows, có bản Lite giúp máy cũ chạy mượt.",
            downloadUrl = "https://zorin.com/os/download/"
        ),
        RescueIsoItem(
            id = "bazzite",
            name = "Bazzite (Gaming Linux)",
            group = RescueGroup.LINUX,
            category = "Linux Gaming",
            sizeHint = "~5.5 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Hệ điều hành chuyên chơi game (Steam/Proton/driver GPU cài sẵn) theo phong cách SteamOS.",
            downloadUrl = "https://bazzite.gg/"
        ),
        RescueIsoItem(
            id = "kali",
            name = "Kali Linux Live",
            group = RescueGroup.LINUX,
            category = "Linux Bảo mật & Mạng",
            sizeHint = "~4.1 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Chạy Live từ USB với bộ công cụ kiểm tra mạng, chẩn đoán hệ thống và phục hồi điều tra số.",
            downloadUrl = "https://www.kali.org/get-kali/#kali-live"
        ),
        // Cứu hộ
        RescueIsoItem(
            id = "ventoy",
            name = "Ventoy Live CD",
            group = RescueGroup.RESCUE,
            category = "Đa năng Multi-ISO",
            sizeHint = "~200 MB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Tạo USB đa khởi động: chỉ cần chép nhiều file ISO Windows/Linux vào USB mà không cần format lại.",
            downloadUrl = "https://www.ventoy.net/en/download.html"
        ),
        RescueIsoItem(
            id = "systemrescue",
            name = "SystemRescue",
            group = RescueGroup.RESCUE,
            category = "Cứu hộ Hệ thống",
            sizeHint = "~1.2 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Sửa GRUB, cứu dữ liệu, kiểm tra ổ cứng/NVMe và khôi phục phân vùng khi PC không vào được OS.",
            downloadUrl = "https://www.system-rescue.org/Download/"
        ),
        RescueIsoItem(
            id = "rescuezilla",
            name = "Rescuezilla",
            group = RescueGroup.RESCUE,
            category = "Sao lưu & Phục hồi",
            sizeHint = "~1.4 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Sao lưu và khôi phục nguyên ổ đĩa bằng giao diện trực quan (tương thích Clonezilla).",
            downloadUrl = "https://rescuezilla.com/download"
        ),
        RescueIsoItem(
            id = "gparted",
            name = "GParted Live",
            group = RescueGroup.RESCUE,
            category = "Phân vùng ổ đĩa",
            sizeHint = "~550 MB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Sửa bảng phân vùng GPT/MBR, chia lại ổ đĩa và cứu phân vùng bị mất dữ liệu.",
            downloadUrl = "https://gparted.org/download.php"
        ),
        RescueIsoItem(
            id = "memtest86",
            name = "Memtest86+",
            group = RescueGroup.RESCUE,
            category = "Chẩn đoán RAM",
            sizeHint = "~15 MB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Kiểm tra RAM lỗi phần cứng gây màn hình xanh hoặc khởi động lại đột ngột.",
            downloadUrl = "https://www.memtest.org/"
        ),
        // Android PC
        RescueIsoItem(
            id = "blissos",
            name = "Bliss OS (Android PC x86_64)",
            group = RescueGroup.ANDROID,
            category = "Android cho PC",
            sizeHint = "~2.4 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Chạy Android đầy đủ trên PC/Laptop x86_64, hỗ trợ cả UEFI lẫn BIOS từ USB.",
            downloadUrl = "https://blissos.org/#download"
        ),
        RescueIsoItem(
            id = "fydeos",
            name = "FydeOS (ChromeOS + Android)",
            group = RescueGroup.ANDROID,
            category = "Android / ChromeOS PC",
            sizeHint = "~2.2 GB",
            androidReadyNote = "Ghi thẳng DD / Raw OTG",
            summary = "Hệ điều hành nhẹ nền ChromiumOS chạy mượt ứng dụng Android và Linux trên laptop cũ.",
            downloadUrl = "https://fydeos.io/download/pc/"
        )
    )
}
