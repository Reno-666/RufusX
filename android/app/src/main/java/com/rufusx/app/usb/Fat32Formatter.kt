package com.rufusx.app.usb

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Tạo bảng phân vùng MBR + hệ thống tệp FAT32 chuẩn bằng Kotlin thuần (không cần root hay mkfs).
 * Giúp cứu nhanh USB sau khi ghi DD ISO bị máy tính/điện thoại nhận sai dung lượng.
 */
object Fat32Formatter {
    const val PARTITION_START_LBA = 2048L // Căn thẳng hàng 1 MiB chuẩn hiện đại
    private const val RESERVED_SECTORS = 32
    private const val NUM_FATS = 2

    data class Layout(
        val sectorSize: Int,
        val partitionStartLba: Long,
        val partitionSectors: Long,
        val sectorsPerCluster: Int,
        val sectorsPerFat: Int
    ) {
        val fat1StartLba: Long get() = partitionStartLba + RESERVED_SECTORS
        val fat2StartLba: Long get() = fat1StartLba + sectorsPerFat
        val dataStartLba: Long get() = fat2StartLba + sectorsPerFat
    }

    fun computeLayout(totalBlocks: Long, sectorSize: Int = 512): Layout {
        require(sectorSize == 512) { "Chỉ hỗ trợ định dạng FAT32 chuẩn 512 byte/sector." }
        require(totalBlocks > PARTITION_START_LBA + 131_072L) { "USB quá nhỏ (< 64 MB) cho FAT32." }
        // Giới hạn MBR 32-bit tối đa ~2 TiB
        val usableBlocks = min(totalBlocks, 0xFFFF_FFFFL)
        val partSectors = usableBlocks - PARTITION_START_LBA
        val sizeGiB = (partSectors * sectorSize) / (1024.0 * 1024.0 * 1024.0)
        val spc = when {
            sizeGiB < 8.0 -> 8     // 4 KB cluster
            sizeGiB < 16.0 -> 16   // 8 KB cluster
            sizeGiB < 32.0 -> 32   // 16 KB cluster
            else -> 64             // 32 KB cluster
        }
        // Công thức tính số sector mỗi bảng FAT chuẩn Microsoft FAT32
        val tmp1 = partSectors - RESERVED_SECTORS
        val tmp2 = (256L * spc + NUM_FATS) / 2L
        val sectorsPerFat = ((tmp1 + tmp2 - 1L) / tmp2).toInt()
        return Layout(sectorSize, PARTITION_START_LBA, partSectors, spc, sectorsPerFat)
    }

    fun sanitizeLabel(label: String): ByteArray {
        val clean = label.uppercase()
            .filter { it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' || it == ' ' }
            .trim()
            .ifEmpty { "RUFUSX_USB" }
            .take(11)
            .padEnd(11, ' ')
        return clean.toByteArray(Charsets.US_ASCII)
    }

    fun buildMbrSector(layout: Layout): ByteArray {
        val mbr = ByteArray(512)
        val buf = ByteBuffer.wrap(mbr).order(ByteOrder.LITTLE_ENDIAN)
        // Entry phân vùng 1 tại offset 446
        buf.position(446)
        buf.put(0x80.toByte())           // Bootable flag
        buf.put(0xFE.toByte()); buf.put(0xFF.toByte()); buf.put(0xFF.toByte()) // CHS start
        buf.put(0x0C.toByte())           // Partition type: FAT32 LBA (0x0C)
        buf.put(0xFE.toByte()); buf.put(0xFF.toByte()); buf.put(0xFF.toByte()) // CHS end
        buf.putInt(layout.partitionStartLba.toInt())
        buf.putInt(layout.partitionSectors.toInt())
        mbr[510] = 0x55
        mbr[511] = 0xAA.toByte()
        return mbr
    }

    fun buildVbrSector(layout: Layout, label: String): ByteArray {
        val vbr = ByteArray(512)
        val buf = ByteBuffer.wrap(vbr).order(ByteOrder.LITTLE_ENDIAN)
        // Jump boot + OEM Name
        vbr[0] = 0xEB.toByte(); vbr[1] = 0x58; vbr[2] = 0x90.toByte()
        "RUFUSX  ".toByteArray(Charsets.US_ASCII).copyInto(vbr, 3)

        buf.putShort(11, layout.sectorSize.toShort())
        vbr[13] = layout.sectorsPerCluster.toByte()
        buf.putShort(14, RESERVED_SECTORS.toShort())
        vbr[16] = NUM_FATS.toByte()
        buf.putShort(17, 0)                         // RootEntCnt = 0 cho FAT32
        buf.putShort(19, 0)                         // TotSec16 = 0
        vbr[21] = 0xF8.toByte()                     // Media descriptor: Fixed/Removable disk
        buf.putShort(22, 0)                         // FATSz16 = 0
        buf.putShort(24, 63)                        // SecPerTrk
        buf.putShort(26, 255)                       // NumHeads
        buf.putInt(28, layout.partitionStartLba.toInt())
        buf.putInt(32, layout.partitionSectors.toInt())

        // Mở rộng FAT32 BPB
        buf.putInt(36, layout.sectorsPerFat)
        buf.putShort(40, 0)                         // ExtFlags
        buf.putShort(42, 0)                         // FSVer 0.0
        buf.putInt(44, 2)                           // RootClus = 2
        buf.putShort(48, 1)                         // FSInfo sector = 1
        buf.putShort(50, 6)                         // Backup boot sector = 6
        vbr[64] = 0x80.toByte()                     // Drive number
        vbr[66] = 0x29                              // Extended boot signature
        buf.putInt(67, (System.currentTimeMillis() and 0xFFFFFFFFL).toInt())
        sanitizeLabel(label).copyInto(vbr, 71)
        "FAT32   ".toByteArray(Charsets.US_ASCII).copyInto(vbr, 82)
        vbr[510] = 0x55
        vbr[511] = 0xAA.toByte()
        return vbr
    }

    fun buildFsInfoSector(layout: Layout): ByteArray {
        val sec = ByteArray(512)
        val buf = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
        val dataSectors = layout.partitionSectors - RESERVED_SECTORS - (NUM_FATS.toLong() * layout.sectorsPerFat)
        val freeClusters = maxOf(0L, (dataSectors / layout.sectorsPerCluster) - 1L)
        buf.putInt(0, 0x41615252)                   // LeadSig 'RRaA'
        buf.putInt(484, 0x61417272)                 // StrucSig 'rrAa'
        buf.putInt(488, freeClusters.toInt())
        buf.putInt(492, 3)                          // Next free cluster hint
        buf.putInt(508, 0xAA550000.toInt())         // TrailSig
        return sec
    }

    fun buildFirstFatSector(): ByteArray {
        val sec = ByteArray(512)
        val buf = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0, 0x0FFFFFF8)                   // Media byte + EOC
        buf.putInt(4, 0x0FFFFFFF)                   // Clean shutdown marker
        buf.putInt(8, 0x0FFFFFFF)                   // Cluster 2 (Root Dir) EOC
        return sec
    }

    fun buildRootDirSector(label: String): ByteArray {
        val sec = ByteArray(512)
        sanitizeLabel(label).copyInto(sec, 0)
        sec[11] = 0x08 // Volume Label attribute
        return sec
    }

    /**
     * Thực thi format nhanh FAT32 trực tiếp lên USB OTG thông qua ScsiMassStorage.
     */
    fun formatQuickFat32(
        storage: ScsiMassStorage,
        label: String,
        onProgress: (Float, String) -> Unit
    ) {
        val layout = computeLayout(storage.info.totalBlocks, storage.info.blockSize)
        val zeros64k = ByteArray(64 * 1024)

        onProgress(0.05f, "Đang xóa sạch bảng phân vùng cũ...")
        // Xóa 1 MiB đầu đĩa để diệt sạch dấu vết Hybrid ISO / GPT cũ
        val wipeBlocks = 2048
        var pos = 0L
        while (pos < wipeBlocks) {
            storage.writeBlocks(pos, zeros64k)
            pos += zeros64k.size / 512
        }

        onProgress(0.20f, "Đang ghi MBR và Boot Sector FAT32...")
        storage.writeBlocks(0, buildMbrSector(layout))
        val vbr = buildVbrSector(layout, label)
        val fsInfo = buildFsInfoSector(layout)
        storage.writeBlocks(layout.partitionStartLba, vbr)
        storage.writeBlocks(layout.partitionStartLba + 1, fsInfo)
        storage.writeBlocks(layout.partitionStartLba + 6, vbr)
        storage.writeBlocks(layout.partitionStartLba + 7, fsInfo)

        // Xóa sạch 2 bảng FAT
        val totalFatSectors = layout.sectorsPerFat * 2L
        var cleared = 0L
        val chunkSectors = zeros64k.size / 512
        for (fatBase in listOf(layout.fat1StartLba, layout.fat2StartLba)) {
            var offset = 0L
            while (offset < layout.sectorsPerFat) {
                val count = min(chunkSectors.toLong(), layout.sectorsPerFat - offset).toInt()
                storage.writeBlocks(fatBase + offset, zeros64k, count * 512)
                offset += count
                cleared += count
                val pct = 0.25f + 0.65f * (cleared.toFloat() / totalFatSectors.toFloat())
                onProgress(pct, "Đang khởi tạo bảng cấp phát FAT32...")
            }
            storage.writeBlocks(fatBase, buildFirstFatSector())
        }

        onProgress(0.92f, "Đang khởi tạo thư mục gốc...")
        val rootClusterBytes = ByteArray(layout.sectorsPerCluster * 512)
        buildRootDirSector(label).copyInto(rootClusterBytes, 0)
        storage.writeBlocks(layout.dataStartLba, rootClusterBytes)

        onProgress(0.97f, "Đang đồng bộ bộ đệm USB (Sync Cache)...")
        storage.syncCache()
        onProgress(1.0f, "Hoàn tất định dạng nhanh FAT32!")
    }

    /** Xóa sạch 2 MiB đầu đĩa (Wipe MBR/GPT) để khôi phục USB lỗi nặng. */
    fun wipePartitionTable(storage: ScsiMassStorage, onProgress: (Float, String) -> Unit) {
        val zeros64k = ByteArray(64 * 1024)
        val totalChunks = 32 // 32 * 64 KB = 2 MiB
        for (i in 0 until totalChunks) {
            storage.writeBlocks(i.toLong() * (zeros64k.size / 512), zeros64k)
            onProgress((i + 1).toFloat() / totalChunks, "Đang xóa sạch bảng phân vùng MBR/GPT...")
        }
        storage.syncCache()
    }
}
