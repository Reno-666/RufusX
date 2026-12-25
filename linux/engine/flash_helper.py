#!/usr/bin/env python3
"""Helper đặc quyền thực thi ghi ISO, format, xác minh SHA-256 và quét bad blocks.

Chạy qua pkexec từ giao diện RufusX hoặc chạy trực tiếp trong môi trường kiểm thử.
Mọi trạng thái được phát qua stdout theo định dạng JSON Lines.
"""

from __future__ import annotations

import argparse
import bz2
import gzip
import hashlib
import json
import lzma
import os
import shutil
import subprocess
import sys
import tempfile
import time
from typing import BinaryIO

# Cho phép chạy trực tiếp như script độc lập qua pkexec
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from engine.device_manager import is_safe_target_device  # noqa: E402
from engine.iso_inspector import FAT32_MAX_FILE, detect_compression, format_bytes  # noqa: E402
from engine.win_unattend import WindowsExperienceOptions, build_autounattend_xml  # noqa: E402

CHUNK_SIZE = 4 * 1024 * 1024  # 4 MB cho hiệu năng ghi tuần tự cao trên USB


def emit(event_type: str, **payload: object) -> None:
    msg = {"type": event_type, **payload}
    print(json.dumps(msg, ensure_ascii=False), flush=True)


def run_cmd(cmd: list[str], check: bool = True) -> subprocess.CompletedProcess[str]:
    emit("log", message=f"$ {' '.join(cmd)}")
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if proc.stdout.strip():
        emit("log", message=proc.stdout.strip())
    if proc.stderr.strip():
        emit("log", message=proc.stderr.strip())
    if check and proc.returncode != 0:
        raise RuntimeError(f"Lệnh thất bại ({proc.returncode}): {' '.join(cmd)}\n{proc.stderr.strip()}")
    return proc


def unmount_all_partitions(device_path: str) -> None:
    emit("stage", stage="unmount", message=f"Đang gỡ gắn kết các phân vùng trên {device_path}...")
    proc = subprocess.run(
        ["lsblk", "-ln", "-o", "PATH,MOUNTPOINT", device_path],
        capture_output=True,
        text=True,
        check=False,
    )
    for line in proc.stdout.splitlines():
        parts = line.split(None, 1)
        if len(parts) == 2 and parts[1].strip():
            part_path = parts[0]
            emit("log", message=f"Gỡ gắn kết {part_path} ({parts[1].strip()})")
            subprocess.run(["umount", "-f", part_path], capture_output=True, check=False)


def open_image_stream(image_path: str) -> tuple[BinaryIO, str, int | None, subprocess.Popen | None]:
    """Mở luồng đọc tệp ảnh, tự giải nén streaming cho .gz/.xz/.bz2/.zst."""
    with open(image_path, "rb") as probe:
        magic = probe.read(16)
    comp = detect_compression(magic)
    if comp == "none":
        return open(image_path, "rb"), "none", os.path.getsize(image_path), None
    if comp == "gzip":
        return gzip.open(image_path, "rb"), "gzip", None, None
    if comp == "xz":
        return lzma.open(image_path, "rb"), "xz", None, None
    if comp == "bzip2":
        return bz2.open(image_path, "rb"), "bzip2", None, None
    if comp == "zstd":
        if not shutil.which("zstd"):
            raise RuntimeError("Cần công cụ 'zstd' để giải nén tệp .zst.")
        proc = subprocess.Popen(["zstd", "-dc", image_path], stdout=subprocess.PIPE)
        assert proc.stdout is not None
        return proc.stdout, "zstd", None, proc
    return open(image_path, "rb"), "none", os.path.getsize(image_path), None


def verify_device_sha256(target_path: str, total_bytes: int, expected_sha256: str) -> None:
    emit("stage", stage="verify", message="Đang đọc lại dữ liệu trên USB để đối chiếu SHA-256...")
    hasher = hashlib.sha256()
    read_so_far = 0
    started = time.monotonic()
    last_emit = 0.0

    with open(target_path, "rb") as dev:
        while read_so_far < total_bytes:
            to_read = min(CHUNK_SIZE, total_bytes - read_so_far)
            buf = dev.read(to_read)
            if not buf:
                raise RuntimeError("USB kết thúc sớm hơn dữ liệu đã ghi trong lúc xác minh.")
            hasher.update(buf)
            read_so_far += len(buf)
            now = time.monotonic()
            if now - last_emit >= 0.25 or read_so_far == total_bytes:
                elapsed = max(now - started, 0.001)
                speed = read_so_far / elapsed
                eta = (total_bytes - read_so_far) / speed if speed > 0 else 0
                emit(
                    "progress",
                    stage="verify",
                    written=read_so_far,
                    total=total_bytes,
                    percent=round(read_so_far * 100.0 / max(total_bytes, 1), 2),
                    speed_bps=int(speed),
                    eta_sec=int(eta),
                )
                last_emit = now

    actual = hasher.hexdigest()
    emit("log", message=f"SHA-256 nguồn: {expected_sha256}")
    emit("log", message=f"SHA-256 USB  : {actual}")
    if actual != expected_sha256:
        raise RuntimeError(
            "XÁC MINH THẤT BẠI: Dữ liệu đọc lại từ USB không khớp SHA-256 nguồn! "
            "USB có thể bị lỗi khối (bad block) hoặc lỏng cổng cắm."
        )
    emit("log", message="Xác minh SHA-256 khớp 100%!")


def ensure_safe_target(target_path: str, allow_regular_file: bool) -> None:
    if allow_regular_file and os.path.isfile(target_path):
        return
    ok, reason = is_safe_target_device(target_path)
    if not ok:
        raise RuntimeError(reason)


def cmd_flash_dd(args: argparse.Namespace) -> None:
    ensure_safe_target(args.device, args.allow_file_target)
    if not args.allow_file_target:
        unmount_all_partitions(args.device)

    stream, comp, total_size, subproc = open_image_stream(args.image)
    emit(
        "stage",
        stage="write",
        message=f"Đang ghi trực tiếp (DD{f' + giải nén {comp}' if comp != 'none' else ''}) vào {args.device}...",
    )

    hasher = hashlib.sha256()
    written = 0
    started = time.monotonic()
    last_emit = 0.0
    mode = "r+b" if os.path.exists(args.device) else "wb"

    try:
        with stream, open(args.device, mode, buffering=0) as dev:
            while True:
                chunk = stream.read(CHUNK_SIZE)
                if not chunk:
                    break
                if args.verify:
                    hasher.update(chunk)
                dev.write(chunk)
                written += len(chunk)
                now = time.monotonic()
                if now - last_emit >= 0.25:
                    elapsed = max(now - started, 0.001)
                    speed = written / elapsed
                    pct = round(written * 100.0 / total_size, 2) if total_size else -1.0
                    eta = int((total_size - written) / speed) if (total_size and speed > 0) else -1
                    emit(
                        "progress",
                        stage="write",
                        written=written,
                        total=total_size or 0,
                        percent=pct,
                        speed_bps=int(speed),
                        eta_sec=eta,
                    )
                    last_emit = now

            emit("stage", stage="sync", message="Đang xả bộ đệm (fsync) để đảm bảo an toàn dữ liệu...")
            dev.flush()
            os.fsync(dev.fileno())
    finally:
        if subproc:
            subproc.wait()

    if not args.allow_file_target:
        subprocess.run(["sync"], check=False)
        if shutil.which("blockdev"):
            subprocess.run(["blockdev", "--rereadpt", args.device], capture_output=True, check=False)

    emit(
        "progress",
        stage="write",
        written=written,
        total=written,
        percent=100.0,
        speed_bps=int(written / max(time.monotonic() - started, 0.001)),
        eta_sec=0,
    )

    if args.verify:
        verify_device_sha256(args.device, written, hasher.hexdigest())

    emit(
        "done",
        message=f"Hoàn tất ghi {format_bytes(written)} vào {args.device}.",
        written_bytes=written,
        sha256=hasher.hexdigest() if args.verify else "",
    )


def _first_partition_path(device_path: str) -> str:
    if device_path[-1].isdigit():
        return f"{device_path}p1"
    return f"{device_path}1"


def _sanitize_label(label: str, fs: str) -> str:
    clean = "".join(ch for ch in label.upper() if ch.isalnum() or ch in "_- ")
    clean = clean.strip() or "RUFUSX"
    return clean[:11] if fs == "fat32" else clean[:15]


def _format_partition(part_path: str, fs: str, label: str) -> None:
    safe_label = _sanitize_label(label, fs)
    if fs == "fat32":
        run_cmd(["mkfs.vfat", "-F", "32", "-n", safe_label, part_path])
    elif fs == "exfat":
        if not shutil.which("mkfs.exfat"):
            raise RuntimeError("Thiếu công cụ mkfs.exfat (cài gói exfatprogs).")
        run_cmd(["mkfs.exfat", "-L", safe_label, part_path])
    elif fs == "ntfs":
        mkntfs = shutil.which("mkfs.ntfs") or shutil.which("mkntfs")
        if not mkntfs:
            raise RuntimeError("Thiếu công cụ mkfs.ntfs (cài gói ntfs-3g).")
        run_cmd([mkntfs, "-Q", "-L", safe_label, part_path])
    elif fs == "ext4":
        run_cmd(["mkfs.ext4", "-F", "-L", safe_label, part_path])
    else:
        raise RuntimeError(f"Hệ thống tệp không được hỗ trợ: {fs}")


def _repartition_single(device_path: str, scheme: str, fs: str) -> str:
    if not shutil.which("parted"):
        raise RuntimeError("Thiếu công cụ 'parted' để tạo phân vùng.")
    if shutil.which("wipefs"):
        run_cmd(["wipefs", "-a", device_path], check=False)

    label_type = "gpt" if scheme == "gpt" else "msdos"
    part_fs = {"fat32": "fat32", "exfat": "ntfs", "ntfs": "ntfs", "ext4": "ext4"}.get(fs, "fat32")
    run_cmd(["parted", "-s", device_path, "mklabel", label_type])
    run_cmd(["parted", "-s", device_path, "mkpart", "primary", part_fs, "1MiB", "100%"])
    if scheme == "gpt" and fs == "fat32":
        run_cmd(["parted", "-s", device_path, "set", "1", "esp", "on"], check=False)
    else:
        run_cmd(["parted", "-s", device_path, "set", "1", "boot", "on"], check=False)

    subprocess.run(["udevadm", "settle"], capture_output=True, check=False)
    part_path = _first_partition_path(device_path)
    for _ in range(15):
        if os.path.exists(part_path):
            break
        time.sleep(0.2)
    if not os.path.exists(part_path):
        raise RuntimeError(f"Không thấy phân vùng mới {part_path} sau khi phân vùng.")
    return part_path


def cmd_flash_iso(args: argparse.Namespace) -> None:
    """Chế độ ISO File-Copy (UEFI): Tạo GPT/MBR + Format + Xả ISO bằng 7z + autounattend.xml."""
    if not shutil.which("7z"):
        raise RuntimeError("Thiếu công cụ '7z' (7zip) để trích xuất tệp ISO.")
    ensure_safe_target(args.device, False)
    unmount_all_partitions(args.device)

    emit("stage", stage="partition", message=f"Đang tạo bảng phân vùng {args.scheme.upper()} trên {args.device}...")
    part_path = _repartition_single(args.device, args.scheme, args.fs)

    emit("stage", stage="format", message=f"Đang định dạng {args.fs.upper()} ({args.label})...")
    _format_partition(part_path, args.fs, args.label)

    mount_dir = tempfile.mkdtemp(prefix="rufusx_mnt_")
    try:
        emit("stage", stage="extract", message="Đang giải nén tệp cài đặt từ ISO vào USB...")
        run_cmd(["mount", part_path, mount_dir])

        # Nếu FAT32 và có install.wim > 4GB, kiểm tra wimsplit trước khi xả toàn bộ
        wim_split_needed = False
        if args.fs == "fat32":
            probe = subprocess.run(["7z", "l", "-slt", args.image], capture_output=True, text=True, check=False)
            cur = ""
            for line in probe.stdout.splitlines():
                if line.startswith("Path = "):
                    cur = line[7:].strip().replace("\\", "/").lower()
                elif line.startswith("Size = ") and cur == "sources/install.wim":
                    sz_str = line[7:].strip()
                    if sz_str.isdigit() and int(sz_str) > FAT32_MAX_FILE:
                        wim_split_needed = True
                        break

        if wim_split_needed and not shutil.which("wimsplit"):
            raise RuntimeError(
                "Tệp sources/install.wim trong ISO lớn hơn 4 GB (vượt giới hạn FAT32) và máy chưa cài 'wimsplit' (wimlib). "
                "Hãy chọn định dạng exFAT hoặc NTFS rồi thử lại."
            )

        extract_cmd = ["7z", "x", "-y", f"-o{mount_dir}", args.image]
        if wim_split_needed:
            extract_cmd.insert(3, "-x!sources/install.wim")

        proc = subprocess.Popen(
            extract_cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
        )
        assert proc.stdout is not None
        file_count = 0
        for line in proc.stdout:
            clean = line.strip()
            if clean:
                file_count += 1
                if file_count % 25 == 0:
                    emit("progress", stage="extract", written=file_count, total=0, percent=-1.0, speed_bps=0, eta_sec=-1)
        rc = proc.wait()
        if rc != 0:
            raise RuntimeError(f"7z giải nén thất bại với mã lỗi {rc}.")

        if wim_split_needed:
            emit("stage", stage="wimsplit", message="Đang chia nhỏ sources/install.wim (< 3.8 GB/phần) cho FAT32...")
            tmp_wim_dir = tempfile.mkdtemp(prefix="rufusx_wim_")
            try:
                run_cmd(["7z", "x", "-y", f"-o{tmp_wim_dir}", args.image, "sources/install.wim"])
                src_wim = os.path.join(tmp_wim_dir, "sources", "install.wim")
                dst_swm = os.path.join(mount_dir, "sources", "install.swm")
                os.makedirs(os.path.dirname(dst_swm), exist_ok=True)
                run_cmd(["wimsplit", src_wim, dst_swm, "3800"])
            finally:
                shutil.rmtree(tmp_wim_dir, ignore_errors=True)

        # Ghi autounattend.xml nếu bật Windows User Experience (Rufus 4.16)
        wue = WindowsExperienceOptions(
            bypass_requirements=args.wue_bypass_req,
            bypass_msa=args.wue_bypass_msa,
            disable_data_collection=args.wue_privacy,
            classic_context_menu=args.wue_classic_menu,
            local_username=args.wue_username or "",
        )
        if args.enable_wue and wue.is_any_enabled:
            xml_path = os.path.join(mount_dir, "autounattend.xml")
            with open(xml_path, "w", encoding="utf-8") as xml_fh:
                xml_fh.write(build_autounattend_xml(wue))
            emit("log", message="Đã tạo autounattend.xml (Windows User Experience) trên USB.")

        emit("stage", stage="sync", message="Đang đồng bộ dữ liệu xuống USB...")
        subprocess.run(["sync"], check=False)
        emit("done", message=f"Đã tạo USB khởi động chế độ ISO ({args.scheme.upper()}/{args.fs.upper()}) trên {args.device}.")
    finally:
        subprocess.run(["umount", mount_dir], capture_output=True, check=False)
        shutil.rmtree(mount_dir, ignore_errors=True)


def cmd_format(args: argparse.Namespace) -> None:
    """Xóa sạch bảng phân vùng cũ và định dạng lại USB về trạng thái dùng bình thường."""
    ensure_safe_target(args.device, False)
    unmount_all_partitions(args.device)

    emit("stage", stage="wipe", message=f"Đang xóa sạch bảng phân vùng cũ trên {args.device}...")
    # Zero 2MB đầu để xóa sạch dấu vết Hybrid ISO/GPT cũ
    with open(args.device, "r+b", buffering=0) as dev:
        dev.write(b"\x00" * (2 * 1024 * 1024))
        dev.flush()
        os.fsync(dev.fileno())

    part_path = _repartition_single(args.device, args.scheme, args.fs)
    emit("stage", stage="format", message=f"Đang định dạng {args.fs.upper()} với nhãn '{args.label}'...")
    _format_partition(part_path, args.fs, args.label)
    subprocess.run(["sync"], check=False)
    emit("done", message=f"Đã cứu và định dạng lại {args.device} ({args.scheme.upper()} / {args.fs.upper()}).")


def cmd_badblocks(args: argparse.Namespace) -> None:
    """Quét lỗi đọc sector trên USB (chế độ chỉ đọc không phá hủy dữ liệu)."""
    ensure_safe_target(args.device, args.allow_file_target)
    total = os.path.getsize(args.device) if args.allow_file_target else _blockdev_size(args.device)
    if args.max_mb > 0:
        total = min(total, args.max_mb * 1024 * 1024)

    emit("stage", stage="badblocks", message=f"Đang quét lỗi khối đọc trên {args.device} ({format_bytes(total)})...")
    block = 1024 * 1024
    scanned = 0
    bad_count = 0
    started = time.monotonic()
    last_emit = 0.0

    with open(args.device, "rb", buffering=0) as dev:
        while scanned < total:
            to_read = min(block, total - scanned)
            try:
                data = dev.read(to_read)
                if not data:
                    break
                scanned += len(data)
            except OSError as exc:
                bad_count += 1
                emit("log", message=f"Lỗi đọc tại offset {scanned}: {exc}")
                scanned += to_read
                dev.seek(scanned)

            now = time.monotonic()
            if now - last_emit >= 0.25 or scanned >= total:
                speed = scanned / max(now - started, 0.001)
                eta = int((total - scanned) / speed) if speed > 0 else 0
                emit(
                    "progress",
                    stage="badblocks",
                    written=scanned,
                    total=total,
                    percent=round(scanned * 100.0 / max(total, 1), 2),
                    speed_bps=int(speed),
                    eta_sec=eta,
                )
                last_emit = now

    emit(
        "done",
        message=f"Hoàn tất quét {format_bytes(scanned)}: phát hiện {bad_count} khối lỗi.",
        bad_blocks=bad_count,
    )


def _blockdev_size(device_path: str) -> int:
    proc = subprocess.run(["blockdev", "--getsize64", device_path], capture_output=True, text=True, check=True)
    return int(proc.stdout.strip())


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="RufusX Privileged Flash Helper")
    sub = parser.add_subparsers(dest="command", required=True)

    p_dd = sub.add_parser("flash-dd")
    p_dd.add_argument("--image", required=True)
    p_dd.add_argument("--device", required=True)
    p_dd.add_argument("--verify", action="store_true")
    p_dd.add_argument("--allow-file-target", action="store_true")

    p_iso = sub.add_parser("flash-iso")
    p_iso.add_argument("--image", required=True)
    p_iso.add_argument("--device", required=True)
    p_iso.add_argument("--scheme", choices=("gpt", "mbr"), default="gpt")
    p_iso.add_argument("--fs", choices=("fat32", "exfat", "ntfs"), default="fat32")
    p_iso.add_argument("--label", default="RUFUSX")
    p_iso.add_argument("--enable-wue", action="store_true")
    p_iso.add_argument("--wue-bypass-req", action="store_true")
    p_iso.add_argument("--wue-bypass-msa", action="store_true")
    p_iso.add_argument("--wue-privacy", action="store_true")
    p_iso.add_argument("--wue-classic-menu", action="store_true")
    p_iso.add_argument("--wue-username", default="")

    p_fmt = sub.add_parser("format")
    p_fmt.add_argument("--device", required=True)
    p_fmt.add_argument("--scheme", choices=("gpt", "mbr"), default="gpt")
    p_fmt.add_argument("--fs", choices=("fat32", "exfat", "ntfs", "ext4"), default="fat32")
    p_fmt.add_argument("--label", default="RUFUSX_USB")

    p_bb = sub.add_parser("badblocks")
    p_bb.add_argument("--device", required=True)
    p_bb.add_argument("--max-mb", type=int, default=0)
    p_bb.add_argument("--allow-file-target", action="store_true")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        if args.command == "flash-dd":
            cmd_flash_dd(args)
        elif args.command == "flash-iso":
            cmd_flash_iso(args)
        elif args.command == "format":
            cmd_format(args)
        elif args.command == "badblocks":
            cmd_badblocks(args)
        return 0
    except Exception as exc:  # noqa: BLE001
        emit("error", message=str(exc))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
