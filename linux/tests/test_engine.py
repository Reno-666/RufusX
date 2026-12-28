"""Unit tests kiểm tra toàn bộ lõi RufusX Linux (an toàn thiết bị, phân tích ISO, WUE XML, flash DD + verify)."""

from __future__ import annotations

import gzip
import hashlib
import json
import os
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from engine.device_manager import filter_lsblk_devices  # noqa: E402
from engine.flash_helper import _find_uefi_ntfs_image, main as helper_main  # noqa: E402
from engine.iso_inspector import compute_checksums, inspect_image  # noqa: E402
from engine.win_unattend import WindowsExperienceOptions, build_autounattend_xml  # noqa: E402


class TestDeviceSafety(unittest.TestCase):
    def test_system_disk_is_always_blocked(self) -> None:
        sample = {
            "blockdevices": [
                {
                    "name": "nvme0n1",
                    "path": "/dev/nvme0n1",
                    "size": 512_000_000_000,
                    "model": "NVMe OS",
                    "vendor": "Samsung",
                    "tran": "nvme",
                    "rm": False,
                    "ro": False,
                    "hotplug": False,
                    "type": "disk",
                    "children": [{"mountpoints": ["/", "/efi"]}],
                },
                {
                    "name": "sda",
                    "path": "/dev/sda",
                    "size": 64_000_000_000,
                    "model": "USB OS Disk",
                    "vendor": "SanDisk",
                    "tran": "usb",
                    "rm": True,
                    "ro": False,
                    "hotplug": True,
                    "type": "disk",
                    "children": [{"mountpoints": ["/"]}],
                },
                {
                    "name": "sdb",
                    "path": "/dev/sdb",
                    "size": 16_000_000_000,
                    "model": "SanDisk 3.2Gen1",
                    "vendor": "USB",
                    "tran": "usb",
                    "rm": False,
                    "ro": False,
                    "hotplug": False,
                    "type": "disk",
                    "children": [
                        {"label": "WIN10_PRO", "mountpoints": ["/run/media/tien/WIN10_PRO"]},
                        {"label": "RUFUS_BOOT", "mountpoints": []},
                    ],
                },
                {
                    "name": "sdc",
                    "path": "/dev/sdc",
                    "size": 1_000_000_000_000,
                    "model": "External SSD",
                    "vendor": "WD",
                    "tran": "usb",
                    "rm": False,
                    "ro": False,
                    "hotplug": False,
                    "type": "disk",
                    "children": [],
                },
            ]
        }
        normal = filter_lsblk_devices(sample, include_fixed_usb=False)
        self.assertEqual([d.path for d in normal], ["/dev/sdb"])
        self.assertEqual(normal[0].partition_labels, ["WIN10_PRO", "RUFUS_BOOT"])

        with_fixed = filter_lsblk_devices(sample, include_fixed_usb=True)
        self.assertEqual([d.path for d in with_fixed], ["/dev/sdb", "/dev/sdc"])


class TestIsoInspector(unittest.TestCase):
    def test_hybrid_iso_detection(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            iso_path = os.path.join(tmp, "rescue.iso")
            buf = bytearray(0x9000)
            buf[446] = 0x80  # Bootable MBR entry
            buf[510:512] = b"\x55\xaa"
            buf[0x8000:0x8006] = b"\x01CD001"
            buf[0x8028:0x8034] = b"RUFUSX_LIVE "
            buf[0x8800:0x8806] = b"\x00CD001"
            buf[0x8807:0x881E] = b"EL TORITO SPECIFICATION"
            with open(iso_path, "wb") as fh:
                fh.write(buf)

            info = inspect_image(iso_path)
            self.assertTrue(info.is_iso9660)
            self.assertTrue(info.is_hybrid_mbr)
            self.assertTrue(info.is_el_torito)
            self.assertEqual(info.volume_label, "RUFUSX_LIVE")
            self.assertEqual(info.recommended_mode, "dd_raw")

            sha, md5 = compute_checksums(iso_path)
            self.assertEqual(sha, hashlib.sha256(buf).hexdigest())
            self.assertEqual(md5, hashlib.md5(buf).hexdigest())

    def test_gzip_detection(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            gz_path = os.path.join(tmp, "disk.img.gz")
            with gzip.open(gz_path, "wb") as gz:
                gz.write(b"RUFUSX" * 1024)
            info = inspect_image(gz_path)
            self.assertEqual(info.compression, "gzip")
            self.assertEqual(info.recommended_mode, "dd_raw")


class TestWindowsUnattend(unittest.TestCase):
    def test_valid_xml_with_rufus_416_options(self) -> None:
        xml_str = build_autounattend_xml(
            WindowsExperienceOptions(
                bypass_requirements=True,
                bypass_msa=True,
                disable_data_collection=True,
                classic_context_menu=True,
                local_username="tien.rescue",
            )
        )
        root = ET.fromstring(xml_str)
        self.assertTrue(root.tag.endswith("unattend"))
        self.assertIn("BypassTPMCheck", xml_str)
        self.assertIn("BypassNRO", xml_str)
        self.assertIn("86ca1aa0-34aa-4e8b-a509-50c905bae2a2", xml_str)
        self.assertIn("<Name>tien.rescue</Name>", xml_str)


class TestFlashHelperOnFileTarget(unittest.TestCase):
    def test_dd_gzip_streaming_and_sha256_verify(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = os.urandom(512 * 1024)
            src_gz = os.path.join(tmp, "rescue.img.gz")
            dst_img = os.path.join(tmp, "fake_usb.img")
            with gzip.open(src_gz, "wb") as gz:
                gz.write(payload)
            with open(dst_img, "wb") as fh:
                fh.write(b"\x00" * (1024 * 1024))

            rc = helper_main(["flash-dd", "--image", src_gz, "--device", dst_img, "--verify", "--allow-file-target"])
            self.assertEqual(rc, 0)
            with open(dst_img, "rb") as fh:
                written = fh.read(len(payload))
            self.assertEqual(written, payload)

            rc_bb = helper_main(["badblocks", "--device", dst_img, "--allow-file-target"])
            self.assertEqual(rc_bb, 0)

    def test_embedded_uefi_ntfs_image_present(self) -> None:
        img = _find_uefi_ntfs_image()
        self.assertIsNotNone(img)
        assert img is not None
        self.assertEqual(os.path.getsize(img), 1048576)

    def test_rescue_catalog_has_requested_distros(self) -> None:
        from engine.rescue_catalog import RESCUE_CATALOG

        ids = {item.id for item in RESCUE_CATALOG}
        for req in ("win10", "win11", "ghost_win10", "ghost_win11", "hirens", "cachyos", "endeavouros", "debian"):
            self.assertIn(req, ids)
        self.assertGreaterEqual(len(RESCUE_CATALOG), 22)


if __name__ == "__main__":
    unittest.main()
