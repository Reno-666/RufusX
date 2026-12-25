package com.rufusx.app

import com.rufusx.app.usb.BlockWriter
import com.rufusx.app.usb.ByteArraySource
import com.rufusx.app.usb.Fat32Formatter
import com.rufusx.app.usb.IsoInspector
import com.rufusx.app.usb.ScsiProtocol
import com.rufusx.app.usb.UdfIsoReader
import com.rufusx.app.usb.WindowsExFatFlasher
import com.rufusx.app.usb.WindowsExperienceConfig
import com.rufusx.app.usb.WindowsUnattendGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

class UsbEngineTest {

    @Test
    fun scsiCbwAndCswRoundTripIsExact() {
        val cdb = ScsiProtocol.cdbWrite10(lba = 2048L, blockCount = 128)
        assertEquals(10, cdb.size)
        assertEquals(0x2A.toByte(), cdb[0])

        val cbw = ScsiProtocol.buildCbw(
            tag = 42,
            transferLength = 65536,
            direction = ScsiProtocol.DIR_OUT,
            lun = 0,
            cdb = cdb
        )
        assertEquals(31, cbw.size)
        val bb = ByteBuffer.wrap(cbw).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(ScsiProtocol.CBW_SIGNATURE, bb.int)
        assertEquals(42, bb.int)
        assertEquals(65536, bb.int)
        assertEquals(ScsiProtocol.DIR_OUT, bb.get())
        assertEquals(0.toByte(), bb.get())
        assertEquals(10.toByte(), bb.get())

        val cswRaw = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(ScsiProtocol.CSW_SIGNATURE)
            .putInt(42)
            .putInt(0)
            .put(0)
            .array()
        val csw = ScsiProtocol.parseCsw(cswRaw)
        assertTrue(csw.isValidSignature)
        assertEquals(42, csw.tag)
        assertEquals(ScsiProtocol.CSW_STATUS_OK, csw.status)
    }

    @Test
    fun scsiReadCapacity10Parses32GbUsb() {
        val lastLba = 62_521_343 // ~32 GB
        val raw = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt(lastLba)
            .putInt(512)
            .array()
        val cap = ScsiProtocol.parseReadCapacity10(raw)
        assertEquals(62_521_344L, cap.totalBlocks)
        assertEquals(512, cap.blockSize)
    }

    @Test
    fun isoInspectorDetectsHybridIsoAndGzip() {
        val iso = ByteArray(0x9000)
        iso[446] = 0x80.toByte()
        iso[510] = 0x55
        iso[511] = 0xAA.toByte()
        iso[0x8000] = 0x01
        "CD001".toByteArray().copyInto(iso, 0x8001)
        "RESCUE_ISO".toByteArray().copyInto(iso, 0x8028)
        iso[0x8800] = 0x00
        "CD001".toByteArray().copyInto(iso, 0x8801)
        "EL TORITO SPECIFICATION".toByteArray().copyInto(iso, 0x8807)

        val info = IsoInspector.inspectStream(ByteArrayInputStream(iso), "rescue.iso", iso.size.toLong())
        assertTrue(info.isIso9660)
        assertTrue(info.isHybridMbr)
        assertTrue(info.isElTorito)
        assertEquals("RESCUE_ISO", info.volumeLabel)
        assertTrue(info.isBootableDirectly)

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write("HELLO RUFUSX".toByteArray()) }
        val gzBytes = gzOut.toByteArray()
        val gzInfo = IsoInspector.inspectStream(ByteArrayInputStream(gzBytes), "disk.img.gz", gzBytes.size.toLong())
        assertTrue(gzInfo.isGzip)
        assertFalse(gzInfo.isIso9660)
    }

    @Test
    fun fat32FormatterGeneratesValidMbrVbrFsInfoAndFat() {
        // Mô phỏng USB 16 GB (31_250_000 sectors)
        val layout = Fat32Formatter.computeLayout(totalBlocks = 31_250_000L, sectorSize = 512)
        assertEquals(Fat32Formatter.PARTITION_START_LBA, layout.partitionStartLba)
        assertEquals(16, layout.sectorsPerCluster)

        val mbr = Fat32Formatter.buildMbrSector(layout)
        assertEquals(0x55.toByte(), mbr[510])
        assertEquals(0xAA.toByte(), mbr[511])
        assertEquals(0x0C.toByte(), mbr[450]) // FAT32 LBA

        val vbr = Fat32Formatter.buildVbrSector(layout, "RUFUSX_OK")
        assertEquals(0x55.toByte(), vbr[510])
        assertEquals(0xAA.toByte(), vbr[511])
        assertEquals("FAT32   ", String(vbr, 82, 8, Charsets.US_ASCII))
        assertEquals("RUFUSX_OK  ", String(vbr, 71, 11, Charsets.US_ASCII))

        val fsInfo = Fat32Formatter.buildFsInfoSector(layout)
        val bb = ByteBuffer.wrap(fsInfo).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x41615252, bb.getInt(0))
        assertEquals(0x61417272, bb.getInt(484))
        assertEquals(0xAA550000.toInt(), bb.getInt(508))

        val fat0 = Fat32Formatter.buildFirstFatSector()
        val fbb = ByteBuffer.wrap(fat0).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x0FFFFFF8, fbb.getInt(0))
        assertEquals(0x0FFFFFFF, fbb.getInt(4))
        assertEquals(0x0FFFFFFF, fbb.getInt(8))
    }

    @Test
    fun windowsUdfReaderAndExFatUefiNtfsFlasherWorkEndToEnd() {
        // Dựng ảnh UDF 1.02 giả lập chứa efi/boot/bootx64.efi & sources/install.wim trong RAM
        val sector = 2048
        val isoBytes = ByteArray(280 * sector)
        val bb = ByteBuffer.wrap(isoBytes).order(ByteOrder.LITTLE_ENDIAN)
        // AVDP tại sector 256 -> trỏ MVDS ở sector 257 (dài 4 sector)
        bb.putShort(256 * sector, 2)
        bb.putInt(256 * sector + 16, 4 * sector)
        bb.putInt(256 * sector + 20, 257)
        // Partition Descriptor (Tag 5) tại sector 257 -> partitionStart = 262
        bb.putShort(257 * sector, 5)
        bb.putInt(257 * sector + 188, 262)
        // Logical Volume Descriptor (Tag 6) tại sector 258 -> blockSize = 2048, FSD = block 0 của partition
        bb.putShort(258 * sector, 6)
        bb.putInt(258 * sector + 212, sector)
        bb.putInt(258 * sector + 252, 0)
        // Terminating Descriptor (Tag 8) tại sector 259
        bb.putShort(259 * sector, 8)
        // File Set Descriptor (Tag 256) tại partition block 0 (sector 262) -> root ICB = block 1
        bb.putShort(262 * sector, 256)
        bb.putInt(262 * sector + 404, 1)

        // Root Dir File Entry (Tag 261) tại partition block 1 (sector 263), inline FID (adType=3)
        val rootFe = 263 * sector
        val fidName = byteArrayOf(8) + "bootmgr.efi".toByteArray(Charsets.US_ASCII)
        val fidLen = ((38 + fidName.size + 3) / 4) * 4
        bb.putShort(rootFe, 261)
        isoBytes[rootFe + 27] = 4 // Directory
        bb.putShort(rootFe + 34, 3) // In-ICB data
        bb.putLong(rootFe + 56, fidLen.toLong())
        bb.putInt(rootFe + 172, fidLen)
        // FID tại rootFe + 176 trỏ đến file ICB = block 2
        val fidOff = rootFe + 176
        bb.putShort(fidOff, 257)
        isoBytes[fidOff + 18] = 0 // Regular file
        isoBytes[fidOff + 19] = fidName.size.toByte()
        bb.putInt(fidOff + 24, 2)
        fidName.copyInto(isoBytes, fidOff + 38)

        // File Entry (Tag 261) của bootmgr.efi tại partition block 2 (sector 264) -> ShortAD block 3
        val payload = "MZ_FAKE_WINDOWS_BOOTMGR_EFI_PAYLOAD".toByteArray(Charsets.US_ASCII)
        val fileFe = 264 * sector
        bb.putShort(fileFe, 261)
        isoBytes[fileFe + 27] = 5 // Regular file
        bb.putShort(fileFe + 34, 0) // Short AD
        bb.putLong(fileFe + 56, payload.size.toLong())
        bb.putInt(fileFe + 172, 8)
        bb.putInt(fileFe + 176, payload.size)
        bb.putInt(fileFe + 180, 3) // Data tại partition block 3 (sector 265)
        payload.copyInto(isoBytes, 265 * sector)

        val entries = UdfIsoReader.listEntries(ByteArraySource(isoBytes))
        assertEquals(1, entries.size)
        assertEquals("bootmgr.efi", entries[0].path)
        assertEquals(payload.size.toLong(), entries[0].size)

        // Kiểm tra bộ ghi exFAT + UEFI:NTFS trên ổ USB ảo 16 MB trong RAM
        val fakeBlocks = 32_768L // 16 MB
        val fakeDisk = ByteArray((fakeBlocks * 512).toInt())
        val writer = object : BlockWriter {
            override val totalBlocks: Long = fakeBlocks
            override val blockSize: Int = 512
            override fun writeBlocks(startLba: Long, data: ByteArray, length: Int) {
                System.arraycopy(data, 0, fakeDisk, (startLba * 512).toInt(), length)
            }
            override fun syncCache() = Unit
        }
        val fakeUefi = ByteArray(1024 * 1024).also {
            "RUFUS_UEFI_NTFS".toByteArray().copyInto(it, 0)
        }
        val written = WindowsExFatFlasher.flashWindowsIso(
            source = ByteArraySource(isoBytes),
            writer = writer,
            uefiNtfsImg = fakeUefi,
            volumeLabel = "WIN11_USB",
            unattendConfig = WindowsExperienceConfig(),
            onProgress = { _, _, _, _ -> },
            isCancelled = { false }
        )
        assertTrue(written > payload.size)
        // Xác minh MBR 2 phân vùng chuẩn Rufus: P1 = 0x07 (exFAT), P2 = 0xEF (UEFI:NTFS)
        assertEquals(0x07.toByte(), fakeDisk[450])
        assertEquals(0xEF.toByte(), fakeDisk[466])
        assertEquals(0x55.toByte(), fakeDisk[510])
        assertEquals(0xAA.toByte(), fakeDisk[511])
        // Xác minh phân vùng 1 bắt đầu bằng chữ ký EXFAT
        val p1Off = WindowsExFatFlasher.PARTITION1_START_LBA.toInt() * 512
        assertEquals("EXFAT   ", String(fakeDisk, p1Off + 3, 8, Charsets.US_ASCII))
        // Xác minh phân vùng 2 chứa đúng ảnh UEFI:NTFS
        val layout = WindowsExFatFlasher.computeLayout(fakeBlocks)
        assertEquals("RUFUS_UEFI_NTFS", String(fakeDisk, layout.uefiStartLba.toInt() * 512, 15, Charsets.US_ASCII))
        // Xác minh XML autounattend chứa BypassTPMCheck
        assertTrue(WindowsUnattendGenerator.buildXml(WindowsExperienceConfig()).contains("BypassTPMCheck"))
    }
}
