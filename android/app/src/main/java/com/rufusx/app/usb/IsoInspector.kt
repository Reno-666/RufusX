package com.rufusx.app.usb

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.min

data class AndroidImageInfo(
    val uri: Uri?,
    val filename: String,
    val sizeBytes: Long,
    val isGzip: Boolean,
    val isIso9660: Boolean,
    val isHybridMbr: Boolean,
    val isGpt: Boolean,
    val isElTorito: Boolean,
    val volumeLabel: String,
    val warnings: List<String>
) {
    val isBootableDirectly: Boolean get() = isHybridMbr || isGpt || isGzip
}

object IsoInspector {
    fun formatBytes(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var idx = 0
        while (v >= 1024.0 && idx < units.lastIndex) {
            v /= 1024.0
            idx++
        }
        return if (idx == 0) "$bytes B" else String.format("%.1f %s", v, units[idx])
    }

    fun inspectStream(
        input: InputStream,
        filename: String,
        sizeBytes: Long,
        uri: Uri? = null
    ): AndroidImageInfo {
        val head = ByteArray(0x9000)
        var totalRead = 0
        while (totalRead < head.size) {
            val n = input.read(head, totalRead, head.size - totalRead)
            if (n <= 0) break
            totalRead += n
        }

        val isGzip = totalRead >= 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()
        if (isGzip) {
            return AndroidImageInfo(
                uri = uri,
                filename = filename,
                sizeBytes = sizeBytes,
                isGzip = true,
                isIso9660 = false,
                isHybridMbr = false,
                isGpt = false,
                isElTorito = false,
                volumeLabel = "",
                warnings = listOf("Tệp nén GZIP: RufusX sẽ tự động giải nén trực tiếp trong khi ghi xuống USB OTG.")
            )
        }

        val hasMbrSig = totalRead >= 512 && head[510] == 0x55.toByte() && head[511] == 0xAA.toByte()
        val hasPartitionEntry = hasMbrSig && (446 until 510).any { head[it] != 0.toByte() }
        val isGpt = totalRead >= 520 && String(head, 512, 8, Charsets.US_ASCII) == "EFI PART"
        val isIso9660 = totalRead >= 0x8050 &&
            head[0x8000] == 0x01.toByte() &&
            String(head, 0x8001, 5, Charsets.US_ASCII) == "CD001"
        val volumeLabel = if (isIso9660) {
            String(head, 0x8028, 32, Charsets.US_ASCII).replace("\u0000", "").trim()
        } else ""
        val isElTorito = totalRead >= 0x8828 &&
            head[0x8800] == 0x00.toByte() &&
            String(head, 0x8801, 5, Charsets.US_ASCII) == "CD001" &&
            String(head, 0x8807, 23, Charsets.US_ASCII).contains("EL TORITO")

        val warnings = mutableListOf<String>()
        val lowerName = filename.lowercase()
        if (isIso9660 && !hasPartitionEntry && !isGpt) {
            if (lowerName.contains("win10") || lowerName.contains("win11") || volumeLabel.startsWith("CCCOMA") || volumeLabel.startsWith("ESD-ISO")) {
                warnings.add(
                    "Phát hiện Windows ISO không có Hybrid MBR: ghi trực tiếp DD từ Android OTG có thể không boot được trên BIOS/UEFI. " +
                        "Khuyên dùng RufusX Linux (chế độ ISO UEFI) hoặc ghi Ventoy ISO từ Android trước rồi chép Windows ISO vào USB."
                )
            } else {
                warnings.add("ISO không có bảng phân vùng Hybrid MBR/GPT — hãy chắc chắn đây là ảnh đĩa hỗ trợ khởi động từ USB.")
            }
        } else if (!hasPartitionEntry && !isGpt && !isElTorito) {
            warnings.add("Không thấy chữ ký khởi động chuẩn (MBR/GPT/El Torito) trong phần đầu tệp.")
        }

        return AndroidImageInfo(
            uri = uri,
            filename = filename,
            sizeBytes = sizeBytes,
            isGzip = false,
            isIso9660 = isIso9660,
            isHybridMbr = hasPartitionEntry,
            isGpt = isGpt,
            isElTorito = isElTorito,
            volumeLabel = volumeLabel,
            warnings = warnings
        )
    }

    fun inspectUri(context: Context, uri: Uri): AndroidImageInfo {
        var name = "image.iso"
        var size = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !c.isNull(nIdx)) name = c.getString(nIdx)
                if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
            }
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            inspectStream(stream, name, size, uri)
        } ?: throw IllegalStateException("Không thể mở luồng đọc tệp từ bộ nhớ điện thoại.")
    }

    fun computeChecksums(
        input: InputStream,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean
    ): Pair<String, String> {
        val sha = MessageDigest.getInstance("SHA-256")
        val md5 = MessageDigest.getInstance("MD5")
        val buf = ByteArray(256 * 1024)
        var readSoFar = 0L
        while (true) {
            if (isCancelled()) throw InterruptedException("Đã hủy tính mã kiểm tra.")
            val n = input.read(buf)
            if (n <= 0) break
            sha.update(buf, 0, n)
            md5.update(buf, 0, n)
            readSoFar += n
            onProgress(readSoFar, totalBytes)
        }
        return sha.digest().toHex() to md5.digest().toHex()
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
