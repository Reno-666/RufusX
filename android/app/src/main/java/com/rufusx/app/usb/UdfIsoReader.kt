package com.rufusx.app.usb

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.min

/** Giao diện đọc ngẫu nhiên O(1) từ FileChannel (Android ParcelFileDescriptor) hoặc ByteArray (JUnit). */
interface RandomAccessSource : Closeable {
    val size: Long
    fun readAt(offset: Long, dest: ByteArray, destOffset: Int = 0, length: Int = dest.size): Int
}

class FileChannelSource(
    private val channel: FileChannel,
    private val owner: Closeable
) : RandomAccessSource {
    override val size: Long = channel.size()

    override fun readAt(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        val bb = ByteBuffer.wrap(dest, destOffset, length)
        var total = 0
        var pos = offset
        while (total < length && pos < size) {
            val n = channel.read(bb, pos)
            if (n <= 0) break
            total += n
            pos += n
        }
        return total
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { owner.close() }
    }
}

class ByteArraySource(private val data: ByteArray) : RandomAccessSource {
    override val size: Long = data.size.toLong()

    override fun readAt(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        if (offset >= size || offset < 0) return 0
        val count = min(length.toLong(), size - offset).toInt()
        System.arraycopy(data, offset.toInt(), dest, destOffset, count)
        return count
    }

    override fun close() = Unit
}

data class IsoExtent(val byteOffset: Long, val byteLength: Long)

data class IsoEntry(
    val path: String, // Đường dẫn chuẩn tách bằng '/', không bắt đầu bằng '/'
    val isDirectory: Boolean,
    val size: Long,
    val extents: List<IsoExtent> = emptyList(),
    val inlineData: ByteArray? = null
)

/**
 * Đọc cây tệp & thư mục từ ảnh Windows 7/8/10/11 ISO (UDF 1.02 / ECMA-167) và ISO-9660/Joliet
 * theo kiểu truy cập ngẫu nhiên O(1) mà không nạp cả tệp ISO lớn vào RAM.
 */
object UdfIsoReader {
    private const val SECTOR_SIZE = 2048

    private fun u16(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(buf: ByteArray, off: Int): Long =
        (buf[off].toLong() and 0xFF) or
            ((buf[off + 1].toLong() and 0xFF) shl 8) or
            ((buf[off + 2].toLong() and 0xFF) shl 16) or
            ((buf[off + 3].toLong() and 0xFF) shl 24)

    private fun u64(buf: ByteArray, off: Int): Long =
        ByteBuffer.wrap(buf, off, 8).order(ByteOrder.LITTLE_ENDIAN).long

    private fun decodeDstring(raw: ByteArray, off: Int, len: Int): String {
        if (len <= 0) return ""
        return when (raw[off].toInt() and 0xFF) {
            8 -> String(raw, off + 1, len - 1, Charsets.ISO_8859_1)
            16 -> String(raw, off + 1, len - 1, Charsets.UTF_16BE)
            else -> String(raw, off, len, Charsets.US_ASCII)
        }.trimEnd('\u0000')
    }

    fun listEntries(source: RandomAccessSource): List<IsoEntry> {
        val udf = runCatching { readUdf(source) }.getOrNull()
        if (!udf.isNullOrEmpty()) return udf
        val iso9660 = runCatching { readIso9660(source) }.getOrNull()
        if (!iso9660.isNullOrEmpty()) return iso9660
        throw IOException("Không thể đọc cấu trúc UDF hoặc ISO-9660 trong tệp ISO này.")
    }

    fun readEntryBytes(source: RandomAccessSource, entry: IsoEntry, maxBytes: Int = 8 * 1024 * 1024): ByteArray {
        if (entry.inlineData != null) return entry.inlineData.copyOf()
        val len = min(entry.size, maxBytes.toLong()).toInt()
        val out = ByteArray(len)
        var written = 0
        for (ext in entry.extents) {
            if (written >= len) break
            val take = min(ext.byteLength, (len - written).toLong()).toInt()
            source.readAt(ext.byteOffset, out, written, take)
            written += take
        }
        return out
    }

    private fun readUdf(source: RandomAccessSource): List<IsoEntry> {
        val avdp = ByteArray(SECTOR_SIZE)
        if (source.readAt(256L * SECTOR_SIZE, avdp) < SECTOR_SIZE) return emptyList()
        if (u16(avdp, 0) != 2) return emptyList() // Anchor Volume Descriptor Pointer (Tag 2)

        val mvdsLen = u32(avdp, 16)
        val mvdsLoc = u32(avdp, 20)
        val mvdsSectors = ((mvdsLen + SECTOR_SIZE - 1) / SECTOR_SIZE).toInt().coerceIn(1, 64)

        var partStartLba = -1L
        var blockSize = SECTOR_SIZE
        var fsdLoc = -1L

        val sec = ByteArray(SECTOR_SIZE)
        for (i in 0 until mvdsSectors) {
            if (source.readAt((mvdsLoc + i) * SECTOR_SIZE, sec) < SECTOR_SIZE) break
            when (u16(sec, 0)) {
                5 -> { // Partition Descriptor
                    partStartLba = u32(sec, 188)
                }
                6 -> { // Logical Volume Descriptor
                    val lbs = u32(sec, 212).toInt()
                    if (lbs >= 512) blockSize = lbs
                    // LogicalVolumeContentsUse tại offset 248 là LongAD (length:4, blockNum:4, partRef:2)
                    fsdLoc = u32(sec, 252)
                }
                8 -> break // Terminating Descriptor
            }
        }
        if (partStartLba < 0 || fsdLoc < 0) return emptyList()

        // Đọc File Set Descriptor (Tag 256)
        val fsdBuf = ByteArray(blockSize)
        if (source.readAt((partStartLba + fsdLoc) * blockSize, fsdBuf) < blockSize) return emptyList()
        if (u16(fsdBuf, 0) != 256) return emptyList()
        // RootDirectoryICB (LongAD tại offset 400 -> blockNum tại offset 404)
        val rootIcbBlock = u32(fsdBuf, 404)

        val result = mutableListOf<IsoEntry>()
        walkUdfDirectory(source, partStartLba, blockSize, rootIcbBlock, "", result, depth = 0)
        return result
    }

    private data class ParsedFileEntry(
        val isDir: Boolean,
        val infoLength: Long,
        val extents: List<IsoExtent>,
        val inlineData: ByteArray?
    )

    private fun parseFileEntry(
        source: RandomAccessSource,
        partStartLba: Long,
        blockSize: Int,
        icbBlock: Long
    ): ParsedFileEntry? {
        val buf = ByteArray(blockSize)
        if (source.readAt((partStartLba + icbBlock) * blockSize, buf) < 176) return null
        val tag = u16(buf, 0)
        if (tag != 261 && tag != 266) return null

        val fileType = buf[27].toInt() and 0xFF // icbTag.fileType: 4 = Dir, 5 = Regular File
        val icbFlags = u16(buf, 34)
        val adType = icbFlags and 0x07
        val infoLength = u64(buf, 56)

        val lEa: Int
        val lAd: Int
        val adStart: Int
        if (tag == 261) {
            lEa = u32(buf, 168).toInt()
            lAd = u32(buf, 172).toInt()
            adStart = 176 + lEa
        } else {
            lEa = u32(buf, 208).toInt()
            lAd = u32(buf, 212).toInt()
            adStart = 216 + lEa
        }
        if (adStart < 0 || adStart + lAd > buf.size) return null

        if (adType == 3) {
            val inline = buf.copyOfRange(adStart, min(adStart + infoLength.toInt(), adStart + lAd))
            return ParsedFileEntry(fileType == 4, infoLength, emptyList(), inline)
        }

        val extents = mutableListOf<IsoExtent>()
        var pos = adStart
        val end = adStart + lAd
        if (adType == 0) { // Short Allocation Descriptors (8 bytes)
            while (pos + 8 <= end) {
                val rawLen = u32(buf, pos)
                val extLen = rawLen and 0x3FFFFFFFL
                val extType = (rawLen ushr 30).toInt()
                val extBlock = u32(buf, pos + 4)
                pos += 8
                if (extLen == 0L) break
                if (extType == 0) {
                    extents.add(IsoExtent((partStartLba + extBlock) * blockSize, extLen))
                } else if (extType == 3) {
                    // Next extent of allocation descriptors (AED)
                    readAllocationExtent(source, partStartLba, blockSize, extBlock, adType, extents)
                }
            }
        } else if (adType == 1) { // Long Allocation Descriptors (16 bytes)
            while (pos + 16 <= end) {
                val rawLen = u32(buf, pos)
                val extLen = rawLen and 0x3FFFFFFFL
                val extType = (rawLen ushr 30).toInt()
                val extBlock = u32(buf, pos + 4)
                pos += 16
                if (extLen == 0L) break
                if (extType == 0) {
                    extents.add(IsoExtent((partStartLba + extBlock) * blockSize, extLen))
                } else if (extType == 3) {
                    readAllocationExtent(source, partStartLba, blockSize, extBlock, adType, extents)
                }
            }
        }
        return ParsedFileEntry(fileType == 4, infoLength, extents, null)
    }

    private fun readAllocationExtent(
        source: RandomAccessSource,
        partStartLba: Long,
        blockSize: Int,
        aedBlock: Long,
        adType: Int,
        out: MutableList<IsoExtent>
    ) {
        val buf = ByteArray(blockSize)
        if (source.readAt((partStartLba + aedBlock) * blockSize, buf) < 24) return
        if (u16(buf, 0) != 258) return // Allocation Extent Descriptor (Tag 258)
        val lAd = u32(buf, 20).toInt()
        var pos = 24
        val end = min(24 + lAd, buf.size)
        val stride = if (adType == 0) 8 else 16
        while (pos + stride <= end) {
            val rawLen = u32(buf, pos)
            val extLen = rawLen and 0x3FFFFFFFL
            val extType = (rawLen ushr 30).toInt()
            val extBlock = u32(buf, pos + 4)
            pos += stride
            if (extLen == 0L) break
            if (extType == 0) {
                out.add(IsoExtent((partStartLba + extBlock) * blockSize, extLen))
            } else if (extType == 3) {
                readAllocationExtent(source, partStartLba, blockSize, extBlock, adType, out)
            }
        }
    }

    private fun walkUdfDirectory(
        source: RandomAccessSource,
        partStartLba: Long,
        blockSize: Int,
        dirIcbBlock: Long,
        prefix: String,
        out: MutableList<IsoEntry>,
        depth: Int
    ) {
        if (depth > 24) return
        val dirFe = parseFileEntry(source, partStartLba, blockSize, dirIcbBlock) ?: return
        if (!dirFe.isDir) return

        val dirBytes = if (dirFe.inlineData != null) {
            dirFe.inlineData
        } else {
            val total = dirFe.infoLength.toInt().coerceAtMost(4 * 1024 * 1024)
            val tmp = ByteArray(total)
            var off = 0
            for (ext in dirFe.extents) {
                if (off >= total) break
                val take = min(ext.byteLength, (total - off).toLong()).toInt()
                source.readAt(ext.byteOffset, tmp, off, take)
                off += take
            }
            tmp
        }

        var pos = 0
        while (pos + 38 <= dirBytes.size) {
            val tag = u16(dirBytes, pos)
            if (tag != 257) break // File Identifier Descriptor (Tag 257)
            val characteristics = dirBytes[pos + 18].toInt() and 0xFF
            val lFi = dirBytes[pos + 19].toInt() and 0xFF
            val icbBlock = u32(dirBytes, pos + 24)
            val lIu = u16(dirBytes, pos + 36)
            val nameStart = pos + 38 + lIu
            val paddedLen = ((38 + lIu + lFi + 3) / 4) * 4
            if (pos + paddedLen > dirBytes.size || paddedLen <= 0) break

            val isParent = (characteristics and 0x08) != 0
            val isDeleted = (characteristics and 0x04) != 0
            val isDir = (characteristics and 0x02) != 0

            if (!isParent && !isDeleted && lFi > 0 && nameStart + lFi <= dirBytes.size) {
                val name = decodeDstring(dirBytes, nameStart, lFi)
                if (name.isNotBlank() && name != "." && name != "..") {
                    val fullPath = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (isDir) {
                        out.add(IsoEntry(path = fullPath, isDirectory = true, size = 0))
                        walkUdfDirectory(source, partStartLba, blockSize, icbBlock, fullPath, out, depth + 1)
                    } else {
                        val fe = parseFileEntry(source, partStartLba, blockSize, icbBlock)
                        if (fe != null) {
                            out.add(
                                IsoEntry(
                                    path = fullPath,
                                    isDirectory = false,
                                    size = fe.infoLength,
                                    extents = fe.extents,
                                    inlineData = fe.inlineData
                                )
                            )
                        }
                    }
                }
            }
            pos += paddedLen
        }
    }

    /** Fallback đọc ISO-9660 (ưu tiên Joliet Supplementary Volume Descriptor nếu có). */
    private fun readIso9660(source: RandomAccessSource): List<IsoEntry> {
        var rootLba = -1L
        var rootLen = 0
        var isJoliet = false
        val sec = ByteArray(SECTOR_SIZE)

        for (lba in 16..31) {
            if (source.readAt(lba.toLong() * SECTOR_SIZE, sec) < SECTOR_SIZE) break
            if (String(sec, 1, 5, Charsets.US_ASCII) != "CD001") break
            val type = sec[0].toInt() and 0xFF
            if (type == 255) break
            if (type == 1 && rootLba < 0) {
                rootLba = u32(sec, 156 + 2)
                rootLen = u32(sec, 156 + 10).toInt()
            } else if (type == 2) {
                // Kiểm tra chuỗi escape Joliet (%/@, %/C, %/E) ở offset 88
                if (sec[88] == 0x25.toByte() && sec[89] == 0x2F.toByte() &&
                    (sec[90] == 0x40.toByte() || sec[90] == 0x43.toByte() || sec[90] == 0x45.toByte())
                ) {
                    rootLba = u32(sec, 156 + 2)
                    rootLen = u32(sec, 156 + 10).toInt()
                    isJoliet = true
                }
            }
        }
        if (rootLba < 0 || rootLen <= 0) return emptyList()

        val out = mutableListOf<IsoEntry>()
        walkIso9660Dir(source, rootLba, rootLen, isJoliet, "", out, 0)
        return out
    }

    private fun walkIso9660Dir(
        source: RandomAccessSource,
        dirLba: Long,
        dirLen: Int,
        isJoliet: Boolean,
        prefix: String,
        out: MutableList<IsoEntry>,
        depth: Int
    ) {
        if (depth > 24) return
        val buf = ByteArray(dirLen.coerceAtMost(4 * 1024 * 1024))
        source.readAt(dirLba * SECTOR_SIZE, buf)
        var pos = 0
        while (pos < buf.size) {
            val recLen = buf[pos].toInt() and 0xFF
            if (recLen == 0) {
                // Bỏ qua đệm đến ranh giới sector 2048 kế tiếp
                pos = ((pos / SECTOR_SIZE) + 1) * SECTOR_SIZE
                continue
            }
            if (pos + recLen > buf.size) break
            val extLba = u32(buf, pos + 2)
            val dataLen = u32(buf, pos + 10)
            val flags = buf[pos + 25].toInt() and 0xFF
            val nameLen = buf[pos + 32].toInt() and 0xFF
            val isDir = (flags and 0x02) != 0

            val skipSpecial = nameLen == 1 && (buf[pos + 33] == 0.toByte() || buf[pos + 33] == 1.toByte())
            if (!skipSpecial && nameLen > 0 && pos + 33 + nameLen <= buf.size) {
                val rawName = if (isJoliet) {
                    String(buf, pos + 33, nameLen, Charsets.UTF_16BE)
                } else {
                    String(buf, pos + 33, nameLen, Charsets.US_ASCII)
                }
                val cleanName = rawName.substringBefore(';').trimEnd('.')
                if (cleanName.isNotBlank()) {
                    val fullPath = if (prefix.isEmpty()) cleanName else "$prefix/$cleanName"
                    if (isDir) {
                        out.add(IsoEntry(fullPath, true, 0))
                        walkIso9660Dir(source, extLba, dataLen.toInt(), isJoliet, fullPath, out, depth + 1)
                    } else {
                        out.add(
                            IsoEntry(
                                path = fullPath,
                                isDirectory = false,
                                size = dataLen,
                                extents = listOf(IsoExtent(extLba * SECTOR_SIZE, dataLen))
                            )
                        )
                    }
                }
            }
            pos += recLen
        }
    }
}
