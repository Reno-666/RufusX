"""Phân tích tệp ảnh ISO/IMG/RAW/nén và tính mã băm SHA-256 / MD5."""

from __future__ import annotations

import hashlib
import os
import shutil
import subprocess
from dataclasses import dataclass, field
from typing import Callable

GZIP_MAGIC = b"\x1f\x8b"
XZ_MAGIC = b"\xfd7zXZ\x00"
ZSTD_MAGIC = b"\x28\xb5\x2f\xfd"
BZ2_MAGIC = b"BZh"
FAT32_MAX_FILE = 4_294_967_295


@dataclass
class ImageInfo:
    path: str
    filename: str
    size_bytes: int
    compression: str = "none"  # none, gzip, xz, zstd, bzip2
    is_iso9660: bool = False
    is_udf: bool = False
    is_el_torito: bool = False
    is_hybrid_mbr: bool = False
    is_gpt: bool = False
    is_windows_iso: bool = False
    is_android_iso: bool = False
    has_uefi_boot: bool = False
    has_large_wim: bool = False
    large_wim_size: int = 0
    volume_label: str = ""
    recommended_mode: str = "dd_raw"  # dd_raw hoặc iso_uefi
    warnings: list[str] = field(default_factory=list)

    @property
    def is_bootable(self) -> bool:
        return self.is_hybrid_mbr or self.is_gpt or self.is_el_torito or self.has_uefi_boot

    @property
    def size_human(self) -> str:
        return format_bytes(self.size_bytes)


def format_bytes(num: int) -> str:
    val = float(num)
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if abs(val) < 1024.0 or unit == "TB":
            return f"{val:.1f} {unit}" if unit != "B" else f"{int(val)} B"
        val /= 1024.0
    return f"{num} B"


def detect_compression(header: bytes) -> str:
    if header.startswith(GZIP_MAGIC):
        return "gzip"
    if header.startswith(XZ_MAGIC):
        return "xz"
    if header.startswith(ZSTD_MAGIC):
        return "zstd"
    if header.startswith(BZ2_MAGIC):
        return "bzip2"
    return "none"


def inspect_image(path: str) -> ImageInfo:
    if not os.path.isfile(path):
        raise FileNotFoundError(f"Không tìm thấy tệp ảnh: {path}")

    size = os.path.getsize(path)
    info = ImageInfo(
        path=path,
        filename=os.path.basename(path),
        size_bytes=size,
    )

    with open(path, "rb") as fh:
        head = fh.read(0x9000)

    info.compression = detect_compression(head[:16])
    if info.compression != "none":
        info.recommended_mode = "dd_raw"
        info.warnings.append(
            f"Tệp nén ({info.compression.upper()}): sẽ được giải nén trực tiếp trong lúc ghi chế độ DD."
        )
        return info

    # Kiểm tra MBR / GPT trên 2 sector đầu tiên
    if len(head) >= 512 and head[510:512] == b"\x55\xaa":
        # Bỏ qua nếu toàn bộ 64 byte bảng phân vùng trống không có bản ghi khởi động
        if any(b != 0 for b in head[446:510]):
            info.is_hybrid_mbr = True
    if len(head) >= 1024 and head[512:520] == b"EFI PART":
        info.is_gpt = True

    # Kiểm tra ISO-9660 Primary Volume Descriptor tại sector 16 (0x8000)
    if len(head) >= 0x8050 and head[0x8000:0x8006] == b"\x01CD001":
        info.is_iso9660 = True
        raw_label = head[0x8028:0x8048]
        info.volume_label = raw_label.rstrip(b"\x00 ").decode("ascii", errors="ignore").strip()

    # Kiểm tra El Torito Boot Record tại sector 17 (0x8800)
    if len(head) >= 0x8828 and head[0x8800:0x8806] == b"\x00CD001":
        if b"EL TORITO SPECIFICATION" in head[0x8807:0x8828]:
            info.is_el_torito = True

    # Kiểm tra chữ ký UDF (BEA01 / NSR02 / NSR03) trong vùng nhận diện 0x8000..0x9000
    if b"BEA01" in head[0x8000:0x9000] or b"NSR02" in head[0x8000:0x9000] or b"NSR03" in head[0x8000:0x9000]:
        info.is_udf = True

    # Quét nhanh bên trong ISO bằng 7z cho cả ISO-9660 lẫn UDF thuần (Windows 10/11 ISO)
    if (info.is_iso9660 or info.is_udf or path.lower().endswith(".iso")) and shutil.which("7z"):
        _inspect_iso_entries_7z(path, info)

    # Đề xuất chế độ ghi tối ưu
    if info.is_windows_iso:
        info.recommended_mode = "iso_uefi"
        if info.has_large_wim:
            info.warnings.append(
                f"Phát hiện Windows ISO có install.wim lớn ({format_bytes(info.large_wim_size)} > 4 GB): "
                "RufusX sẽ tự tạo 2 phân vùng chuẩn Rufus (exFAT/NTFS + phân vùng boot UEFI:NTFS 1 MB) để PC khởi động cài Windows."
            )
    elif info.is_android_iso and (info.is_hybrid_mbr or info.is_gpt):
        info.recommended_mode = "dd_raw"
    elif info.is_hybrid_mbr or info.is_gpt:
        info.recommended_mode = "dd_raw"
    elif (info.is_iso9660 or info.is_udf) and info.has_uefi_boot:
        info.recommended_mode = "iso_uefi"
        info.warnings.append("ISO không có chữ ký Hybrid MBR: nên dùng chế độ ISO File-Copy (UEFI:NTFS).")
    else:
        info.recommended_mode = "dd_raw"
        if not info.is_bootable:
            info.warnings.append("Không tìm thấy chữ ký boot chuẩn (MBR/GPT/El Torito). Hãy kiểm tra lại tệp ảnh.")

    return info


def _inspect_iso_entries_7z(path: str, info: ImageInfo) -> None:
    try:
        proc = subprocess.run(
            ["7z", "l", "-slt", path],
            capture_output=True,
            text=True,
            timeout=12,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return

    cur_path = ""
    cur_size = 0
    for line in proc.stdout.splitlines():
        if line.startswith("Path = "):
            cur_path = line[7:].strip().replace("\\", "/").lower()
            cur_size = 0
        elif line.startswith("Size = "):
            raw = line[7:].strip()
            if raw.isdigit():
                cur_size = int(raw)
            _match_entry(cur_path, cur_size, info)
        elif not line.strip():
            cur_path = ""
            cur_size = 0


def _match_entry(entry_path: str, size: int, info: ImageInfo) -> None:
    if entry_path in ("sources/install.wim", "sources/install.esd", "sources/boot.wim", "bootmgr.efi"):
        info.is_windows_iso = True
        if entry_path.endswith("install.wim") and size > FAT32_MAX_FILE:
            info.has_large_wim = True
            info.large_wim_size = size
    elif entry_path in ("system.sfs", "system.img", "ramdisk.img", "gearlock"):
        info.is_android_iso = True
    elif entry_path in ("efi/boot/bootx64.efi", "efi/boot/bootaa64.efi", "efi/boot/bootia32.efi"):
        info.has_uefi_boot = True


def compute_checksums(
    path: str,
    on_progress: Callable[[int, int], None] | None = None,
    cancel_check: Callable[[], bool] | None = None,
) -> tuple[str, str]:
    """Tính đồng thời SHA-256 và MD5 trong một lần đọc tệp."""
    total = os.path.getsize(path)
    sha256 = hashlib.sha256()
    md5 = hashlib.md5()
    read_bytes = 0

    with open(path, "rb") as fh:
        while True:
            if cancel_check and cancel_check():
                raise InterruptedError("Đã hủy tính mã kiểm tra.")
            chunk = fh.read(1024 * 1024)
            if not chunk:
                break
            sha256.update(chunk)
            md5.update(chunk)
            read_bytes += len(chunk)
            if on_progress:
                on_progress(read_bytes, total)

    return sha256.hexdigest(), md5.hexdigest()
