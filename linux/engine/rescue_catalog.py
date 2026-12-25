"""Danh mục bộ cài & ISO cứu hộ máy tính chính chủ."""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class RescueIsoItem:
    id: str
    name: str
    category: str
    size_hint: str
    recommended_mode: str
    summary: str
    download_url: str


RESCUE_CATALOG: list[RescueIsoItem] = [
    RescueIsoItem(
        id="systemrescue",
        name="SystemRescue",
        category="Cứu hộ hệ thống",
        size_hint="~1.2 GB",
        recommended_mode="DD / Raw Hybrid",
        summary="Bộ công cụ sửa GRUB, cứu dữ liệu, kiểm tra ổ cứng/NVMe và phân vùng khi máy không vào được OS.",
        download_url="https://www.system-rescue.org/Download/",
    ),
    RescueIsoItem(
        id="rescuezilla",
        name="Rescuezilla",
        category="Sao lưu & Phục hồi",
        size_hint="~1.4 GB",
        recommended_mode="DD / Raw Hybrid",
        summary="Giao diện đồ họa trực quan sao lưu/khôi phục nguyên ổ đĩa (tương thích Clonezilla) trước khi cài lại máy.",
        download_url="https://rescuezilla.com/download",
    ),
    RescueIsoItem(
        id="ventoy",
        name="Ventoy Live CD",
        category="Đa năng Multi-ISO",
        size_hint="~200 MB",
        recommended_mode="DD / Raw Hybrid",
        summary="Tạo USB đa khởi động: chỉ cần chép nhiều file ISO Windows/Linux vào USB mà không cần format lại.",
        download_url="https://www.ventoy.net/en/download.html",
    ),
    RescueIsoItem(
        id="gparted",
        name="GParted Live",
        category="Phân vùng ổ đĩa",
        size_hint="~550 MB",
        recommended_mode="DD / Raw Hybrid",
        summary="Chỉnh sửa, sửa lỗi bảng phân vùng GPT/MBR, thay đổi kích thước ổ đĩa không mất dữ liệu.",
        download_url="https://gparted.org/download.php",
    ),
    RescueIsoItem(
        id="ubuntu",
        name="Ubuntu 24.04 LTS Desktop",
        category="Hệ điều hành Linux",
        size_hint="~5.9 GB",
        recommended_mode="DD / Raw Hybrid",
        summary="Khởi động Live Linux đầy đủ trình duyệt & trình quản lý tệp để cứu dữ liệu hoặc cài mới ổn định.",
        download_url="https://ubuntu.com/download/desktop",
    ),
    RescueIsoItem(
        id="mint",
        name="Linux Mint Cinnamon",
        category="Hệ điều hành Linux",
        size_hint="~2.8 GB",
        recommended_mode="DD / Raw Hybrid",
        summary="Nhẹ, giao diện quen thuộc giống Windows, chạy Live rất nhanh để cứu hộ máy cấu hình yếu.",
        download_url="https://linuxmint.com/download.php",
    ),
    RescueIsoItem(
        id="memtest86",
        name="Memtest86+",
        category="Chẩn đoán phần cứng",
        size_hint="~15 MB",
        recommended_mode="DD / Raw Hybrid",
        summary="Kiểm tra lỗi RAM vật lý khi máy tính bị màn hình xanh (BSOD) hoặc treo đột ngột.",
        download_url="https://www.memtest.org/",
    ),
    RescueIsoItem(
        id="blissos",
        name="Bliss OS (Android cho PC x86_64)",
        category="Hệ điều hành Android PC",
        size_hint="~2.4 GB",
        recommended_mode="DD / Raw Hybrid",
        summary="Chạy Android đầy đủ trên PC/Laptop x86_64, hỗ trợ cả UEFI lẫn BIOS từ USB.",
        download_url="https://blissos.org/#download",
    ),
    RescueIsoItem(
        id="win11",
        name="Windows 11 ISO (Chính chủ Microsoft)",
        category="Hệ điều hành Windows",
        size_hint="~5.4 GB",
        recommended_mode="Windows UEFI:NTFS (Chuẩn Rufus)",
        summary="Tải ISO Windows 11 gốc từ Microsoft. RufusX tự tạo 2 phân vùng exFAT/NTFS + UEFI:NTFS boot được 100% và tạo autounattend.xml bỏ qua TPM/MSA.",
        download_url="https://www.microsoft.com/software-download/windows11",
    ),
]
