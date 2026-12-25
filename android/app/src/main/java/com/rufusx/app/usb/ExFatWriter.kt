package com.rufusx.app.usb

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Giao diện ghi khối để dùng chung cho ScsiMassStorage thật và ổ ảo trong JUnit. */
interface BlockWriter {
    val totalBlocks: Long
    val blockSize: Int
    fun writeBlocks(startLba: Long, data: ByteArray, length: Int = data.size)
    fun syncCache()
}

class ScsiBlockWriter(private val storage: ScsiMassStorage) : BlockWriter {
    override val totalBlocks: Long get() = storage.info.totalBlocks
    override val blockSize: Int get() = storage.info.blockSize
    override fun writeBlocks(startLba: Long, data: ByteArray, length: Int) =
        storage.writeBlocks(startLba, data, length)
    override fun syncCache() = storage.syncCache()
}

/**
 * Tạo USB cài đặt Windows 7/8/10/11 chuẩn UEFI:NTFS ngay trên Android (KHÔNG CẦN ROOT):
 *  - Phân vùng 1 (MBR 0x07): exFAT hỗ trợ tệp > 4 GB (install.wim 5-8 GB không cần chia nhỏ)
 *  - Phân vùng 2 (MBR 0xEF, 1 MiB cuối đĩa): ảnh uefi-ntfs.img của Rufus chứa driver exFAT + NTFS cho UEFI
 *
 * Khi cắm USB vào PC/Laptop hỏng, firmware UEFI chạy uefi-ntfs.img -> nạp driver exFAT ->
 * khởi chạy thẳng \EFI\Boot\bootx64.efi của bộ cài Windows trên Phân vùng 1.
 */
object WindowsExFatFlasher {
    const val PARTITION1_START_LBA = 2048L      // 1 MiB
    const val UEFI_NTFS_SECTORS = 2048L         // 1 MiB = 1,048,576 bytes
    const val SECTOR_SIZE = 512
    const val SECTORS_PER_CLUSTER_SHIFT = 6     // 64 sectors = 32 KB/cluster
    const val SECTORS_PER_CLUSTER = 1 shl SECTORS_PER_CLUSTER_SHIFT
    const val CLUSTER_BYTES = SECTORS_PER_CLUSTER * SECTOR_SIZE // 32,768 bytes

    data class ExFatLayout(
        val partStartLba: Long,
        val partSectors: Long,
        val uefiStartLba: Long,
        val fatOffsetSectors: Int,
        val fatLengthSectors: Int,
        val clusterHeapOffsetSectors: Int,
        val clusterCount: Int,
        val bitmapCluster: Int,
        val bitmapLengthBytes: Int,
        val upcaseCluster: Int,
        val upcaseLengthBytes: Int,
        val rootCluster: Int
    ) {
        fun clusterToLba(cluster: Int): Long =
            partStartLba + clusterHeapOffsetSectors.toLong() + (cluster - 2).toLong() * SECTORS_PER_CLUSTER
    }

    fun computeLayout(totalBlocks: Long): ExFatLayout {
        require(totalBlocks > PARTITION1_START_LBA + UEFI_NTFS_SECTORS + 8192L) {
            "USB quá nhỏ để tạo phân vùng cài Windows + UEFI:NTFS."
        }
        val usableBlocks = min(totalBlocks, 0xFFFF_FFFFL)
        val uefiStart = usableBlocks - UEFI_NTFS_SECTORS
        val partSectors = uefiStart - PARTITION1_START_LBA

        val fatOffset = 24
        val estClusters = ((partSectors - fatOffset) / SECTORS_PER_CLUSTER).toInt()
        val fatLength = (((estClusters + 2L) * 4L + SECTOR_SIZE - 1) / SECTOR_SIZE).toInt()
        // Căn chỉnh ClusterHeapOffset theo bội số 64 sector để tối ưu flash USB
        val heapOffset = (((fatOffset + fatLength) + SECTORS_PER_CLUSTER - 1) / SECTORS_PER_CLUSTER) * SECTORS_PER_CLUSTER
        val clusterCount = ((partSectors - heapOffset) / SECTORS_PER_CLUSTER).toInt()

        val bitmapBytes = (clusterCount + 7) / 8
        val bitmapClusters = (bitmapBytes + CLUSTER_BYTES - 1) / CLUSTER_BYTES
        val bitmapCluster = 2
        val upcaseCluster = bitmapCluster + bitmapClusters
        val upcaseBytes = 256 * 2 // Bảng chuyển hoa cho 0x0000..0x00FF (512 byte, chuẩn exFAT tối giản)
        val rootCluster = upcaseCluster + 1

        return ExFatLayout(
            partStartLba = PARTITION1_START_LBA,
            partSectors = partSectors,
            uefiStartLba = uefiStart,
            fatOffsetSectors = fatOffset,
            fatLengthSectors = fatLength,
            clusterHeapOffsetSectors = heapOffset,
            clusterCount = clusterCount,
            bitmapCluster = bitmapCluster,
            bitmapLengthBytes = bitmapBytes,
            upcaseCluster = upcaseCluster,
            upcaseLengthBytes = upcaseBytes,
            rootCluster = rootCluster
        )
    }

    /** Tạo MBR 2 phân vùng chuẩn Rufus: P1 = exFAT (0x07), P2 = UEFI:NTFS (0xEF). */
    fun buildDualMbr(layout: ExFatLayout): ByteArray {
        val mbr = ByteArray(512)
        val buf = ByteBuffer.wrap(mbr).order(ByteOrder.LITTLE_ENDIAN)
        // Entry 1: Phân vùng dữ liệu Windows (exFAT, 0x07)
        buf.position(446)
        buf.put(0x80.toByte())
        buf.put(0xFE.toByte()); buf.put(0xFF.toByte()); buf.put(0xFF.toByte())
        buf.put(0x07.toByte())
        buf.put(0xFE.toByte()); buf.put(0xFF.toByte()); buf.put(0xFF.toByte())
        buf.putInt(layout.partStartLba.toInt())
        buf.putInt(layout.partSectors.toInt())

        // Entry 2: Phân vùng UEFI:NTFS 1 MiB cuối đĩa (0xEF = EFI System Partition)
        buf.position(462)
        buf.put(0x00.toByte())
        buf.put(0xFE.toByte()); buf.put(0xFF.toByte()); buf.put(0xFF.toByte())
        buf.put(0xEF.toByte())
        buf.put(0xFE.toByte()); buf.put(0xFF.toByte()); buf.put(0xFF.toByte())
        buf.putInt(layout.uefiStartLba.toInt())
        buf.putInt(UEFI_NTFS_SECTORS.toInt())

        mbr[510] = 0x55
        mbr[511] = 0xAA.toByte()
        return mbr
    }

    /** Tính checksum 32-bit cho 11 sector đầu vùng Boot Region của exFAT theo chuẩn Microsoft. */
    fun computeBootChecksum(elevenSectors: ByteArray): Int {
        require(elevenSectors.size == 11 * SECTOR_SIZE)
        var sum = 0
        for (i in elevenSectors.indices) {
            if (i == 106 || i == 107 || i == 112) continue // Bỏ qua VolumeFlags & PercentInUse
            val rot = ((sum and 1) shl 31) or (sum ushr 1)
            sum = rot + (elevenSectors[i].toInt() and 0xFF)
        }
        return sum
    }

    /** Tính checksum 32-bit cho bảng Up-case của exFAT. */
    fun computeTableChecksum(table: ByteArray): Int {
        var sum = 0
        for (b in table) {
            val rot = ((sum and 1) shl 31) or (sum ushr 1)
            sum = rot + (b.toInt() and 0xFF)
        }
        return sum
    }

    /** Tính NameHash 16-bit exFAT (từ tên đã chuyển chữ hoa UTF-16LE). */
    fun computeNameHash(name: String): Int {
        var hash = 0
        for (ch in name) {
            val up = upcaseChar(ch).code
            val lo = up and 0xFF
            val hi = (up ushr 8) and 0xFF
            hash = ((((hash and 1) shl 15) or (hash ushr 1)) + lo) and 0xFFFF
            hash = ((((hash and 1) shl 15) or (hash ushr 1)) + hi) and 0xFFFF
        }
        return hash
    }

    /** Tính SetChecksum 16-bit cho cụm Directory Entry exFAT (bỏ qua byte 2 và 3 của entry 0x85). */
    fun computeEntrySetChecksum(entriesBytes: ByteArray): Int {
        var sum = 0
        for (i in entriesBytes.indices) {
            if (i == 2 || i == 3) continue
            sum = ((((sum and 1) shl 15) or (sum ushr 1)) + (entriesBytes[i].toInt() and 0xFF)) and 0xFFFF
        }
        return sum
    }

    private fun upcaseChar(ch: Char): Char =
        if (ch in 'a'..'z') (ch.code - 32).toChar() else ch

    fun buildUpcaseTable(): ByteArray {
        val table = ByteArray(256 * 2)
        val bb = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 256) {
            val mapped = if (i in 'a'.code..'z'.code) i - 32 else i
            bb.putShort(mapped.toShort())
        }
        return table
    }

    fun buildBootRegion(layout: ExFatLayout): ByteArray {
        val eleven = ByteArray(11 * SECTOR_SIZE)
        val bb = ByteBuffer.wrap(eleven).order(ByteOrder.LITTLE_ENDIAN)
        // Sector 0: exFAT Main Boot Sector
        eleven[0] = 0xEB.toByte(); eleven[1] = 0x76; eleven[2] = 0x90.toByte()
        "EXFAT   ".toByteArray(Charsets.US_ASCII).copyInto(eleven, 3)
        bb.putLong(64, layout.partStartLba)
        bb.putLong(72, layout.partSectors)
        bb.putInt(80, layout.fatOffsetSectors)
        bb.putInt(84, layout.fatLengthSectors)
        bb.putInt(88, layout.clusterHeapOffsetSectors)
        bb.putInt(92, layout.clusterCount)
        bb.putInt(96, layout.rootCluster)
        bb.putInt(100, (System.currentTimeMillis() and 0xFFFFFFFFL).toInt())
        bb.putShort(104, 0x0100) // FileSystemRevision 1.00
        bb.putShort(106, 0)      // VolumeFlags
        eleven[108] = 9          // BytesPerSectorShift (512)
        eleven[109] = SECTORS_PER_CLUSTER_SHIFT.toByte()
        eleven[110] = 1          // NumberOfFats = 1
        eleven[111] = 0x80.toByte() // DriveSelect
        eleven[112] = 0xFF.toByte() // PercentInUse = unknown
        eleven[510] = 0x55; eleven[511] = 0xAA.toByte()

        // Extended Boot Sectors 1..8 đều phải có boot signature 55 AA ở cuối
        for (s in 1..8) {
            eleven[s * SECTOR_SIZE + 510] = 0x55
            eleven[s * SECTOR_SIZE + 511] = 0xAA.toByte()
        }

        val checksum = computeBootChecksum(eleven)
        val region = ByteArray(12 * SECTOR_SIZE)
        System.arraycopy(eleven, 0, region, 0, eleven.size)
        val cbuf = ByteBuffer.wrap(region, 11 * SECTOR_SIZE, SECTOR_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until (SECTOR_SIZE / 4)) cbuf.putInt(checksum)
        return region
    }

    private class DirNode(val name: String) {
        val childrenDirs = linkedMapOf<String, DirNode>()
        val childrenFiles = mutableListOf<FileNode>()
        var firstCluster: Int = 0
        var clusterCount: Int = 0
    }

    private data class FileNode(
        val name: String,
        val size: Long,
        val isoEntry: IsoEntry? = null,
        val syntheticBytes: ByteArray? = null,
        var firstCluster: Int = 0,
        var clusterCount: Int = 0
    )

    /**
     * Ghi toàn bộ tệp Windows ISO sang USB (Phân vùng 1 exFAT + Phân vùng 2 UEFI:NTFS 1 MiB).
     */
    fun flashWindowsIso(
        source: RandomAccessSource,
        writer: BlockWriter,
        uefiNtfsImg: ByteArray,
        volumeLabel: String,
        unattendConfig: WindowsExperienceConfig,
        onProgress: (Float, String, Long, Long) -> Unit,
        isCancelled: () -> Boolean
    ): Long {
        require(uefiNtfsImg.size <= UEFI_NTFS_SECTORS * SECTOR_SIZE) {
            "Ảnh uefi-ntfs.img vượt quá 1 MiB."
        }
        onProgress(0.01f, "Đang phân tích cấu trúc thư mục Windows ISO (UDF)...", 0L, 0L)
        val entries = UdfIsoReader.listEntries(source)
        if (entries.isEmpty()) throw IOException("Không tìm thấy tệp nào trong Windows ISO.")

        val layout = computeLayout(writer.totalBlocks)
        val root = DirNode("")
        var totalPayloadBytes = 0L

        for (e in entries) {
            val parts = e.path.split('/').filter { it.isNotBlank() }
            if (parts.isEmpty()) continue
            var cur = root
            for (i in 0 until parts.lastIndex) {
                val seg = parts[i]
                cur = cur.childrenDirs.getOrPut(seg) { DirNode(seg) }
            }
            val leaf = parts.last()
            if (e.isDirectory) {
                cur.childrenDirs.getOrPut(leaf) { DirNode(leaf) }
            } else {
                cur.childrenFiles.add(FileNode(name = leaf, size = e.size, isoEntry = e))
                totalPayloadBytes += e.size
            }
        }

        // Bổ sung autounattend.xml ở thư mục gốc nếu người dùng bật Windows User Experience
        if (unattendConfig.isAnyEnabled) {
            val xmlBytes = WindowsUnattendGenerator.buildXml(unattendConfig).toByteArray(Charsets.UTF_8)
            root.childrenFiles.removeAll { it.name.equals("autounattend.xml", ignoreCase = true) }
            root.childrenFiles.add(
                FileNode(name = "autounattend.xml", size = xmlBytes.size.toLong(), syntheticBytes = xmlBytes)
            )
            totalPayloadBytes += xmlBytes.size
        }

        // Cấp phát trước cluster liên tục cho toàn bộ thư mục và tệp (NoFatChain = siêu nhanh & ổn định)
        var nextCluster = layout.rootCluster
        val allDirs = mutableListOf<DirNode>()
        fun collectDirs(node: DirNode, isRoot: Boolean) {
            allDirs.add(node)
            val entrySlots = (if (isRoot) 3 else 0) +
                node.childrenDirs.values.sumOf { 2 + ((it.name.length + 14) / 15) } +
                node.childrenFiles.sumOf { 2 + ((it.name.length + 14) / 15) }
            val dirBytes = maxOf(CLUSTER_BYTES, (entrySlots + 1) * 32)
            node.clusterCount = (dirBytes + CLUSTER_BYTES - 1) / CLUSTER_BYTES
            node.firstCluster = nextCluster
            nextCluster += node.clusterCount
            for (sub in node.childrenDirs.values) collectDirs(sub, false)
        }
        collectDirs(root, true)

        val allFiles = mutableListOf<FileNode>()
        fun assignFiles(node: DirNode) {
            for (f in node.childrenFiles) {
                if (f.size > 0) {
                    f.clusterCount = ((f.size + CLUSTER_BYTES - 1) / CLUSTER_BYTES).toInt()
                    f.firstCluster = nextCluster
                    nextCluster += f.clusterCount
                } else {
                    f.clusterCount = 0
                    f.firstCluster = 0
                }
                allFiles.add(f)
            }
            for (sub in node.childrenDirs.values) assignFiles(sub)
        }
        assignFiles(root)

        val totalUsedClusters = nextCluster - 2
        if (totalUsedClusters > layout.clusterCount) {
            throw IOException(
                "Dung lượng USB không đủ! Cần tối thiểu ${IsoInspector.formatBytes(totalUsedClusters.toLong() * CLUSTER_BYTES)}."
            )
        }

        // Bước 1: Xóa sạch đầu đĩa + ghi MBR 2 phân vùng + phân vùng UEFI:NTFS (1 MiB)
        onProgress(0.03f, "Đang tạo 2 phân vùng chuẩn Rufus (exFAT + UEFI:NTFS)...", 0L, totalPayloadBytes)
        val zero64k = ByteArray(64 * 1024)
        writer.writeBlocks(0, zero64k)
        writer.writeBlocks(0, buildDualMbr(layout))

        val uefiPadded = ByteArray(UEFI_NTFS_SECTORS.toInt() * SECTOR_SIZE)
        System.arraycopy(uefiNtfsImg, 0, uefiPadded, 0, uefiNtfsImg.size)
        writer.writeBlocks(layout.uefiStartLba, uefiPadded)

        // Bước 2: Ghi Main & Backup Boot Region của exFAT
        val bootRegion = buildBootRegion(layout)
        writer.writeBlocks(layout.partStartLba, bootRegion)
        writer.writeBlocks(layout.partStartLba + 12, bootRegion)

        // Bước 3: Ghi Allocation Bitmap + Up-case Table + FAT
        onProgress(0.05f, "Đang khởi tạo bảng cấp phát exFAT...", 0L, totalPayloadBytes)
        val bitmapSizeAligned = ((layout.bitmapLengthBytes + CLUSTER_BYTES - 1) / CLUSTER_BYTES) * CLUSTER_BYTES
        val bitmap = ByteArray(bitmapSizeAligned)
        for (c in 2 until nextCluster) {
            val idx = c - 2
            bitmap[idx / 8] = (bitmap[idx / 8].toInt() or (1 shl (idx % 8))).toByte()
        }
        writer.writeBlocks(layout.clusterToLba(layout.bitmapCluster), bitmap)

        val upcase = buildUpcaseTable()
        val upcaseChecksum = computeTableChecksum(upcase)
        val upcaseClusterBuf = ByteArray(CLUSTER_BYTES)
        System.arraycopy(upcase, 0, upcaseClusterBuf, 0, upcase.size)
        writer.writeBlocks(layout.clusterToLba(layout.upcaseCluster), upcaseClusterBuf)

        writeFatTable(writer, layout, nextCluster, allDirs)

        // Bước 4: Ghi toàn bộ nội dung thư mục exFAT
        val safeLabel = volumeLabel.ifBlank { "RUFUSX_WIN" }.take(11)
        for (dir in allDirs) {
            if (isCancelled()) throw InterruptedException("Đã hủy ghi Windows ISO.")
            val dirBuf = buildDirectoryClusterBytes(dir, dir === root, layout, safeLabel, upcaseChecksum)
            writer.writeBlocks(layout.clusterToLba(dir.firstCluster), dirBuf)
        }

        // Bước 5: Stream toàn bộ nội dung tệp Windows ISO (kể cả install.wim > 4 GB) sang USB OTG
        var writtenBytes = 0L
        val ioBuf = ByteArray(64 * 1024) // Bội số 2 cluster (64 KB) để truyền USB OTG tốc độ cao
        var lastReportMs = 0L

        for (file in allFiles) {
            if (isCancelled()) throw InterruptedException("Đã hủy ghi Windows ISO.")
            if (file.size == 0L) continue

            var curLba = layout.clusterToLba(file.firstCluster)
            if (file.syntheticBytes != null) {
                val aligned = ((file.syntheticBytes.size + SECTOR_SIZE - 1) / SECTOR_SIZE) * SECTOR_SIZE
                val padded = ByteArray(aligned)
                System.arraycopy(file.syntheticBytes, 0, padded, 0, file.syntheticBytes.size)
                writer.writeBlocks(curLba, padded)
                writtenBytes += file.syntheticBytes.size
                continue
            }

            val entry = file.isoEntry ?: continue
            if (entry.inlineData != null) {
                val aligned = ((entry.inlineData.size + SECTOR_SIZE - 1) / SECTOR_SIZE) * SECTOR_SIZE
                val padded = ByteArray(aligned)
                System.arraycopy(entry.inlineData, 0, padded, 0, entry.inlineData.size)
                writer.writeBlocks(curLba, padded)
                writtenBytes += entry.inlineData.size
                continue
            }

            var remainingFile = file.size
            var extIdx = 0
            var extPos = 0L

            while (remainingFile > 0) {
                if (isCancelled()) throw InterruptedException("Đã hủy ghi Windows ISO.")
                val targetChunk = min(ioBuf.size.toLong(), remainingFile).toInt()
                var filled = 0
                while (filled < targetChunk && extIdx < entry.extents.size) {
                    val ext = entry.extents[extIdx]
                    val avail = ext.byteLength - extPos
                    val take = min((targetChunk - filled).toLong(), avail).toInt()
                    val n = source.readAt(ext.byteOffset + extPos, ioBuf, filled, take)
                    if (n <= 0) throw IOException("Lỗi đọc tệp '${entry.path}' trong ISO.")
                    filled += n
                    extPos += n
                    if (extPos >= ext.byteLength) {
                        extIdx++
                        extPos = 0L
                    }
                }
                val alignedLen = ((filled + SECTOR_SIZE - 1) / SECTOR_SIZE) * SECTOR_SIZE
                if (alignedLen > filled) {
                    java.util.Arrays.fill(ioBuf, filled, alignedLen, 0.toByte())
                }
                writer.writeBlocks(curLba, ioBuf, alignedLen)
                curLba += alignedLen / SECTOR_SIZE
                remainingFile -= filled
                writtenBytes += filled

                val now = System.currentTimeMillis()
                if (now - lastReportMs >= 250 || writtenBytes >= totalPayloadBytes) {
                    val pct = 0.08f + 0.89f * (writtenBytes.toFloat() / maxOf(totalPayloadBytes, 1L).toFloat())
                    onProgress(pct.coerceIn(0f, 0.98f), "Đang chép: ${file.name}", writtenBytes, totalPayloadBytes)
                    lastReportMs = now
                }
            }
        }

        onProgress(0.98f, "Đang đồng bộ bộ đệm USB (SYNCHRONIZE CACHE)...", writtenBytes, totalPayloadBytes)
        writer.syncCache()
        onProgress(1.0f, "Hoàn tất tạo USB cài Windows (exFAT + UEFI:NTFS)!", writtenBytes, totalPayloadBytes)
        return writtenBytes
    }

    private fun writeFatTable(
        writer: BlockWriter,
        layout: ExFatLayout,
        nextCluster: Int,
        allDirs: List<DirNode>
    ) {
        // Ghi theo từng chunk 64 KB (16,384 mục FAT 32-bit mỗi chunk) để không tốn RAM cho USB dung lượng lớn
        val fatLbaStart = layout.partStartLba + layout.fatOffsetSectors
        val entriesPerChunk = 16_384
        val chunkBytes = ByteArray(entriesPerChunk * 4)

        // Chuỗi liên kết cho thư mục nhiều cluster & bitmap nhiều cluster
        val nextMap = hashMapOf<Int, Int>()
        val bitmapClusters = (layout.bitmapLengthBytes + CLUSTER_BYTES - 1) / CLUSTER_BYTES
        for (i in 0 until bitmapClusters) {
            val c = layout.bitmapCluster + i
            nextMap[c] = if (i + 1 < bitmapClusters) c + 1 else -1
        }
        nextMap[layout.upcaseCluster] = -1
        for (dir in allDirs) {
            for (i in 0 until dir.clusterCount) {
                val c = dir.firstCluster + i
                nextMap[c] = if (i + 1 < dir.clusterCount) c + 1 else -1
            }
        }

        val totalFatEntries = layout.fatLengthSectors * (SECTOR_SIZE / 4)
        var baseEntry = 0
        while (baseEntry < totalFatEntries) {
            val count = min(entriesPerChunk, totalFatEntries - baseEntry)
            val byteLen = ((count * 4 + SECTOR_SIZE - 1) / SECTOR_SIZE) * SECTOR_SIZE
            java.util.Arrays.fill(chunkBytes, 0, byteLen, 0.toByte())
            val bb = ByteBuffer.wrap(chunkBytes, 0, byteLen).order(ByteOrder.LITTLE_ENDIAN)

            for (i in 0 until count) {
                val c = baseEntry + i
                val value = when {
                    c == 0 -> 0xFFFFFFF8.toInt()
                    c == 1 -> 0xFFFFFFFF.toInt()
                    nextMap.containsKey(c) -> nextMap[c]!!
                    c < nextCluster -> 0xFFFFFFFF.toInt() // Tệp dùng NoFatChain liên tục vẫn đánh dấu gọn
                    else -> 0
                }
                if (value != 0) bb.putInt(i * 4, value)
            }
            writer.writeBlocks(fatLbaStart + (baseEntry.toLong() * 4L) / SECTOR_SIZE, chunkBytes, byteLen)
            baseEntry += count
        }
    }

    private fun buildDirectoryClusterBytes(
        dir: DirNode,
        isRoot: Boolean,
        layout: ExFatLayout,
        volumeLabel: String,
        upcaseChecksum: Int
    ): ByteArray {
        val out = ByteArray(dir.clusterCount * CLUSTER_BYTES)
        var pos = 0

        if (isRoot) {
            // 1. Volume Label Entry (0x83)
            out[pos] = 0x83.toByte()
            out[pos + 1] = volumeLabel.length.toByte()
            val lblBuf = ByteBuffer.wrap(out, pos + 2, 22).order(ByteOrder.LITTLE_ENDIAN)
            for (ch in volumeLabel) lblBuf.putShort(ch.code.toShort())
            pos += 32

            // 2. Allocation Bitmap Entry (0x81)
            out[pos] = 0x81.toByte()
            val bm = ByteBuffer.wrap(out, pos, 32).order(ByteOrder.LITTLE_ENDIAN)
            bm.putInt(20, layout.bitmapCluster)
            bm.putLong(24, layout.bitmapLengthBytes.toLong())
            pos += 32

            // 3. Up-case Table Entry (0x82)
            out[pos] = 0x82.toByte()
            val uc = ByteBuffer.wrap(out, pos, 32).order(ByteOrder.LITTLE_ENDIAN)
            uc.putInt(4, upcaseChecksum)
            uc.putInt(20, layout.upcaseCluster)
            uc.putLong(24, layout.upcaseLengthBytes.toLong())
            pos += 32
        }

        for (sub in dir.childrenDirs.values) {
            val set = buildEntrySet(
                name = sub.name,
                isDirectory = true,
                size = sub.clusterCount.toLong() * CLUSTER_BYTES,
                firstCluster = sub.firstCluster,
                noFatChain = false
            )
            System.arraycopy(set, 0, out, pos, set.size)
            pos += set.size
        }

        for (file in dir.childrenFiles) {
            val set = buildEntrySet(
                name = file.name,
                isDirectory = false,
                size = file.size,
                firstCluster = file.firstCluster,
                noFatChain = file.size > 0
            )
            System.arraycopy(set, 0, out, pos, set.size)
            pos += set.size
        }
        return out
    }

    private fun buildEntrySet(
        name: String,
        isDirectory: Boolean,
        size: Long,
        firstCluster: Int,
        noFatChain: Boolean
    ): ByteArray {
        val nameEntries = (name.length + 14) / 15
        val secondaryCount = 1 + nameEntries
        val totalBytes = (1 + secondaryCount) * 32
        val buf = ByteArray(totalBytes)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)

        // Entry 0: File Directory Entry (0x85)
        buf[0] = 0x85.toByte()
        buf[1] = secondaryCount.toByte()
        bb.putShort(4, if (isDirectory) 0x0010 else 0x0020) // FileAttributes
        val dosTime = 0x58210000 // Ngày chuẩn hợp lệ (2024-01-01 00:00)
        bb.putInt(8, dosTime)
        bb.putInt(12, dosTime)
        bb.putInt(16, dosTime)

        // Entry 1: Stream Extension Entry (0xC0)
        buf[32] = 0xC0.toByte()
        // Bit 0 = AllocationPossible, Bit 1 = NoFatChain (tệp liên tục không cần duyệt FAT)
        buf[33] = if (noFatChain) 0x03 else 0x01
        buf[35] = name.length.toByte()
        bb.putShort(36, computeNameHash(name).toShort())
        bb.putLong(40, size) // ValidDataLength
        bb.putInt(52, firstCluster)
        bb.putLong(56, size) // DataLength

        // Entry 2..N: File Name Entries (0xC1)
        for (i in 0 until nameEntries) {
            val off = (2 + i) * 32
            buf[off] = 0xC1.toByte()
            buf[off + 1] = 0
            val startIdx = i * 15
            val endIdx = min(name.length, startIdx + 15)
            for (j in startIdx until endIdx) {
                bb.putShort(off + 2 + (j - startIdx) * 2, name[j].code.toShort())
            }
        }

        val checksum = computeEntrySetChecksum(buf)
        bb.putShort(2, checksum.toShort())
        return buf
    }
}
