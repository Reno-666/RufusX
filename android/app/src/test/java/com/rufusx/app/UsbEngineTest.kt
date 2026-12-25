package com.rufusx.app

import com.rufusx.app.usb.Fat32Formatter
import com.rufusx.app.usb.IsoInspector
import com.rufusx.app.usb.ScsiProtocol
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
}
