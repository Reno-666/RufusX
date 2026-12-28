"""Quản lý thiết bị USB trên Linux với lớp khóa an toàn chống ghi nhầm ổ hệ thống."""

from __future__ import annotations

import json
import os
import subprocess
from dataclasses import dataclass, field

from .iso_inspector import format_bytes

PROTECTED_MOUNTS = ("/", "/boot", "/boot/efi", "/efi", "/home", "/usr", "/var", "/etc", "[SWAP]")


@dataclass
class UsbDevice:
    name: str
    path: str
    size_bytes: int
    model: str
    vendor: str
    transport: str
    removable: bool
    read_only: bool
    hotplug: bool
    serial: str = ""
    usb_speed_label: str = ""
    partition_labels: list[str] = field(default_factory=list)
    mountpoints: list[str] = field(default_factory=list)
    is_system_disk: bool = False

    @property
    def display_name(self) -> str:
        title = " ".join(part for part in (self.vendor, self.model) if part).strip() or self.name
        speed = f" · {self.usb_speed_label}" if self.usb_speed_label else ""
        labels = f" · {', '.join(self.partition_labels[:2])}" if self.partition_labels else ""
        return f"{title} ({format_bytes(self.size_bytes)}{speed}{labels}) [{self.path}]"

    @property
    def signature(self) -> tuple[str, int, tuple[str, ...]]:
        return (self.path, self.size_bytes, tuple(self.partition_labels))


def _collect_labels(node: dict) -> list[str]:
    labels: list[str] = []
    if node.get("label"):
        labels.append(str(node["label"]).strip())
    for child in node.get("children") or []:
        labels.extend(_collect_labels(child))
    return [lb for lb in dict.fromkeys(labels) if lb]


def _is_usb_sysfs_device(block_name: str) -> bool:
    """Kiểm tra trực tiếp sysfs xem thiết bị khối có nằm trên bus USB thật không (kể cả UASP/bridge)."""
    sys_block = f"/sys/block/{block_name}/device"
    if not os.path.exists(sys_block):
        return False
    return "/usb" in os.path.realpath(sys_block)


def _collect_mountpoints(node: dict) -> list[str]:
    mounts: list[str] = []
    for mp in node.get("mountpoints") or []:
        if mp:
            mounts.append(str(mp))
    if node.get("mountpoint"):
        mounts.append(str(node["mountpoint"]))
    for child in node.get("children") or []:
        mounts.extend(_collect_mountpoints(child))
    return sorted(set(mounts))


def _is_protected_mount(mounts: list[str]) -> bool:
    for mp in mounts:
        if mp in PROTECTED_MOUNTS or mp.startswith("/nix") or mp.startswith("/sysroot"):
            return True
    return False


def _read_usb_speed_label(block_name: str) -> str:
    """Đọc tốc độ USB từ sysfs (hỗ trợ báo cáo USB 2.0 / 3.2 / 4.0 như Rufus 4.16)."""
    sys_block = f"/sys/block/{block_name}/device"
    if not os.path.exists(sys_block):
        return ""
    real = os.path.realpath(sys_block)
    cur = real
    for _ in range(8):
        speed_file = os.path.join(cur, "speed")
        if os.path.isfile(speed_file):
            try:
                mbps = int(open(speed_file, encoding="utf-8").read().strip())
            except (OSError, ValueError):
                return ""
            if mbps >= 80000:
                return "USB 4.1 (80 Gbps)"
            if mbps >= 40000:
                return "USB 4.0 (40 Gbps)"
            if mbps >= 20000:
                return "USB 3.2 (20 Gbps)"
            if mbps >= 10000:
                return "USB 3.2 (10 Gbps)"
            if mbps >= 5000:
                return "USB 3.0 (5 Gbps)"
            if mbps >= 480:
                return "USB 2.0 (480 Mbps)"
            return f"USB ({mbps} Mbps)"
        parent = os.path.dirname(cur)
        if parent == cur:
            break
        cur = parent
    return ""


def filter_lsblk_devices(data: dict, include_fixed_usb: bool = False) -> list[UsbDevice]:
    """Lọc danh sách thiết bị từ kết quả JSON của lsblk, luôn loại trừ ổ hệ thống."""
    devices: list[UsbDevice] = []
    for node in data.get("blockdevices") or []:
        if node.get("type") != "disk":
            continue
        name = str(node.get("name") or "")
        path = str(node.get("path") or f"/dev/{name}")
        size = int(node.get("size") or 0)
        if size <= 0 or name.startswith(("loop", "ram", "zram", "sr", "dm-")):
            continue

        tran = str(node.get("tran") or "").lower()
        rm = bool(node.get("rm"))
        ro = bool(node.get("ro"))
        hotplug = bool(node.get("hotplug"))
        mounts = _collect_mountpoints(node)
        labels = _collect_labels(node)
        is_sys = _is_protected_mount(mounts)

        # Chặn tuyệt đối ổ chứa hệ điều hành
        if is_sys:
            continue

        is_usb = tran == "usb" or _is_usb_sysfs_device(name)
        # Một số USB flash Windows (SanDisk/Kingston cố định) báo rm=0 nhưng dung lượng <= 256 GB trên bus USB
        is_usb_flash = is_usb and (rm or hotplug or size <= 256 * 1024 * 1024 * 1024)
        eligible = is_usb_flash or (is_usb and include_fixed_usb) or (
            rm and hotplug and tran in ("usb", "mmc", "")
        )
        if not eligible:
            continue

        devices.append(
            UsbDevice(
                name=name,
                path=path,
                size_bytes=size,
                model=str(node.get("model") or "").strip(),
                vendor=str(node.get("vendor") or "").strip(),
                transport="usb" if is_usb else (tran or "removable"),
                removable=rm,
                read_only=ro,
                hotplug=hotplug,
                serial=str(node.get("serial") or "").strip(),
                usb_speed_label=_read_usb_speed_label(name) if is_usb else "",
                partition_labels=labels,
                mountpoints=mounts,
                is_system_disk=is_sys,
            )
        )
    return devices


def list_usb_devices(include_fixed_usb: bool = False) -> list[UsbDevice]:
    proc = subprocess.run(
        [
            "lsblk",
            "-J",
            "-b",
            "-o",
            "NAME,PATH,SIZE,MODEL,VENDOR,TRAN,RM,RO,TYPE,MOUNTPOINTS,HOTPLUG,SERIAL,LABEL",
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    return filter_lsblk_devices(json.loads(proc.stdout), include_fixed_usb=include_fixed_usb)


def is_safe_target_device(device_path: str) -> tuple[bool, str]:
    """Xác minh độc lập thiết bị đích an toàn (không chứa hệ thống, là block device USB/removable)."""
    if not device_path.startswith("/dev/"):
        return False, "Đường dẫn thiết bị phải bắt đầu bằng /dev/."
    real_path = os.path.realpath(device_path)
    proc = subprocess.run(
        ["lsblk", "-J", "-b", "-o", "NAME,PATH,SIZE,TRAN,RM,RO,TYPE,MOUNTPOINTS,HOTPLUG", real_path],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        return False, f"Không thể truy vấn thiết bị {device_path}: {proc.stderr.strip()}"
    data = json.loads(proc.stdout)
    devs = data.get("blockdevices") or []
    if not devs:
        return False, "Không tìm thấy thiết bị khối hợp lệ."
    node = devs[0]
    if node.get("type") != "disk":
        return False, "Chỉ cho phép ghi vào thiết bị đĩa gốc (ví dụ /dev/sdb), không ghi vào phân vùng lẻ."
    if bool(node.get("ro")):
        return False, "Thiết bị đang ở chế độ chỉ đọc (Read-Only)."
    mounts = _collect_mountpoints(node)
    if _is_protected_mount(mounts):
        return False, f"BỊ CHẶN AN TOÀN: Thiết bị chứa phân vùng hệ thống ({', '.join(mounts)})."
    tran = str(node.get("tran") or "").lower()
    dev_name = str(node.get("name") or os.path.basename(real_path))
    is_usb = tran == "usb" or _is_usb_sysfs_device(dev_name)
    if not is_usb and not (bool(node.get("rm")) and bool(node.get("hotplug"))):
        return False, f"BỊ CHẶN AN TOÀN: Thiết bị không phải USB/ổ tháo rời (tran={tran or 'unknown'})."
    return True, "OK"
