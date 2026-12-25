package com.rufusx.app.data

data class RescueIsoItem(
    val id: String,
    val name: String,
    val category: String,
    val sizeHint: String,
    val androidReadyNote: String,
    val summary: String,
    val downloadUrl: String
)

object RescueCatalog {
    val items: List<RescueIsoItem> = listOf(
        RescueIsoItem(
            id = "ventoy",
            name = "Ventoy Live CD",
            category = "Đa năng Multi-ISO",
            sizeHint = "~200 MB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Cách nhanh nhất để cài Windows/Linux từ điện thoại: ghi Ventoy ISO vào USB rồi chép mọi tệp ISO khác vào.",
            downloadUrl = "https://www.ventoy.net/en/download.html"
        ),
        RescueIsoItem(
            id = "systemrescue",
            name = "SystemRescue",
            category = "Cứu hộ hệ thống",
            sizeHint = "~1.2 GB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Bộ cứu hộ chuyên sâu sửa GRUB, cứu dữ liệu, kiểm tra ổ đĩa và sửa phân vùng khi PC không khởi động.",
            downloadUrl = "https://www.system-rescue.org/Download/"
        ),
        RescueIsoItem(
            id = "rescuezilla",
            name = "Rescuezilla",
            category = "Sao lưu & Phục hồi",
            sizeHint = "~1.4 GB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Sao lưu & khôi phục toàn bộ ổ cứng bằng giao diện đồ họa trước khi cài lại hệ điều hành.",
            downloadUrl = "https://rescuezilla.com/download"
        ),
        RescueIsoItem(
            id = "gparted",
            name = "GParted Live",
            category = "Phân vùng ổ đĩa",
            sizeHint = "~550 MB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Sửa bảng phân vùng GPT/MBR, chia lại ổ đĩa và cứu phân vùng bị mất dữ liệu.",
            downloadUrl = "https://gparted.org/download.php"
        ),
        RescueIsoItem(
            id = "mint",
            name = "Linux Mint Cinnamon",
            category = "Hệ điều hành Linux",
            sizeHint = "~2.8 GB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Gọn nhẹ, giao diện thân thiện giống Windows, chạy Live rất mượt trên máy tính cũ.",
            downloadUrl = "https://linuxmint.com/download.php"
        ),
        RescueIsoItem(
            id = "ubuntu",
            name = "Ubuntu 24.04 LTS",
            category = "Hệ điều hành Linux",
            sizeHint = "~5.9 GB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Bản Linux phổ biến nhất để chạy Live cứu tệp hoặc cài mới hệ điều hành ổn định.",
            downloadUrl = "https://ubuntu.com/download/desktop"
        ),
        RescueIsoItem(
            id = "memtest86",
            name = "Memtest86+",
            category = "Chẩn đoán RAM",
            sizeHint = "~15 MB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Kiểm tra RAM lỗi phần cứng gây màn hình xanh hoặc khởi động lại đột ngột.",
            downloadUrl = "https://www.memtest.org/"
        ),
        RescueIsoItem(
            id = "blissos",
            name = "Bliss OS (Android PC x86_64)",
            category = "Hệ điều hành Android PC",
            sizeHint = "~2.4 GB",
            androidReadyNote = "Ghi thẳng từ Android OTG",
            summary = "Cài hoặc chạy trực tiếp Android x86_64 trên máy tính / laptop để cứu hộ hoặc biến PC cũ thành máy Android.",
            downloadUrl = "https://blissos.org/#download"
        ),
        RescueIsoItem(
            id = "win11",
            name = "Windows 11 ISO (Microsoft)",
            category = "Hệ điều hành Windows",
            sizeHint = "~5.4 GB",
            androidReadyNote = "Ghi thẳng từ Android OTG (exFAT + UEFI:NTFS)",
            summary = "Tải ISO Windows 11 gốc từ Microsoft. RufusX Android tự tạo USB 2 phân vùng chuẩn Rufus + autounattend.xml bỏ qua TPM/MSA.",
            downloadUrl = "https://www.microsoft.com/software-download/windows11"
        )
    )
}
