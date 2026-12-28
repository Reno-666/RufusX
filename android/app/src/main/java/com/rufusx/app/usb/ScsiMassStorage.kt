package com.rufusx.app.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Các hàm thuần đóng gói / giải mã chuẩn USB Mass Storage Bulk-Only (CBW/CSW) & SCSI CDB.
 * Được tách riêng để có thể chạy unit test JVM không phụ thuộc phần cứng thật.
 */
object ScsiProtocol {
    const val CBW_SIGNATURE = 0x43425355 // 'USBC'
    const val CSW_SIGNATURE = 0x53425355 // 'USBS'
    const val CBW_SIZE = 31
    const val CSW_SIZE = 13

    const val DIR_OUT: Byte = 0x00
    const val DIR_IN: Byte = 0x80.toByte()

    const val CSW_STATUS_OK = 0
    const val CSW_STATUS_FAILED = 1
    const val CSW_STATUS_PHASE_ERROR = 2

    fun buildCbw(
        tag: Int,
        transferLength: Int,
        direction: Byte,
        lun: Byte,
        cdb: ByteArray
    ): ByteArray {
        require(cdb.size in 1..16) { "Độ dài lệnh SCSI CDB phải từ 1 đến 16 byte." }
        val buf = ByteBuffer.allocate(CBW_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(CBW_SIGNATURE)
        buf.putInt(tag)
        buf.putInt(transferLength)
        buf.put(direction)
        buf.put((lun.toInt() and 0x0F).toByte())
        buf.put(cdb.size.toByte())
        buf.put(cdb)
        return buf.array()
    }

    data class CswResult(
        val signature: Int,
        val tag: Int,
        val dataResidue: Int,
        val status: Int
    ) {
        val isValidSignature: Boolean get() = signature == CSW_SIGNATURE
    }

    fun parseCsw(raw: ByteArray): CswResult {
        require(raw.size >= CSW_SIZE) { "Gói CSW ngắn hơn 13 byte." }
        val buf = ByteBuffer.wrap(raw, 0, CSW_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        return CswResult(
            signature = buf.int,
            tag = buf.int,
            dataResidue = buf.int,
            status = buf.get().toInt() and 0xFF
        )
    }

    fun cdbTestUnitReady(): ByteArray = ByteArray(6)

    fun cdbRequestSense(allocLen: Int = 18): ByteArray = byteArrayOf(
        0x03, 0x00, 0x00, 0x00, allocLen.toByte(), 0x00
    )

    fun cdbInquiry(allocLen: Int = 36): ByteArray = byteArrayOf(
        0x12, 0x00, 0x00, 0x00, allocLen.toByte(), 0x00
    )

    fun cdbReadCapacity10(): ByteArray = ByteArray(10).also { it[0] = 0x25 }

    fun cdbReadCapacity16(): ByteArray = ByteArray(16).also {
        it[0] = 0x9E.toByte()
        it[1] = 0x10
        it[13] = 32
    }

    fun cdbRead10(lba: Long, blockCount: Int): ByteArray {
        require(lba in 0..0xFFFFFFFFL) { "LBA vượt giới hạn READ(10)." }
        require(blockCount in 1..0xFFFF) { "Số block vượt giới hạn READ(10)." }
        val buf = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
        buf.put(0x28)
        buf.put(0x00)
        buf.putInt(lba.toInt())
        buf.put(0x00)
        buf.putShort(blockCount.toShort())
        buf.put(0x00)
        return buf.array()
    }

    fun cdbWrite10(lba: Long, blockCount: Int): ByteArray {
        require(lba in 0..0xFFFFFFFFL) { "LBA vượt giới hạn WRITE(10)." }
        require(blockCount in 1..0xFFFF) { "Số block vượt giới hạn WRITE(10)." }
        val buf = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
        buf.put(0x2A)
        buf.put(0x00)
        buf.putInt(lba.toInt())
        buf.put(0x00)
        buf.putShort(blockCount.toShort())
        buf.put(0x00)
        return buf.array()
    }

    fun cdbSyncCache10(): ByteArray = ByteArray(10).also { it[0] = 0x35 }

    data class CapacityInfo(val totalBlocks: Long, val blockSize: Int) {
        val totalBytes: Long get() = totalBlocks * blockSize.toLong()
    }

    fun parseReadCapacity10(raw: ByteArray): CapacityInfo {
        require(raw.size >= 8)
        val buf = ByteBuffer.wrap(raw, 0, 8).order(ByteOrder.BIG_ENDIAN)
        val lastLba = buf.int.toLong() and 0xFFFFFFFFL
        val blockSize = buf.int
        return CapacityInfo(totalBlocks = lastLba + 1L, blockSize = if (blockSize > 0) blockSize else 512)
    }

    fun parseReadCapacity16(raw: ByteArray): CapacityInfo {
        require(raw.size >= 12)
        val buf = ByteBuffer.wrap(raw, 0, 12).order(ByteOrder.BIG_ENDIAN)
        val lastLba = buf.long
        val blockSize = buf.int
        return CapacityInfo(totalBlocks = lastLba + 1L, blockSize = if (blockSize > 0) blockSize else 512)
    }
}

data class UsbBlockDeviceInfo(
    val deviceId: Int,
    val vendor: String,
    val product: String,
    val revision: String,
    val totalBlocks: Long,
    val blockSize: Int,
    val usbDevice: UsbDevice
) {
    val totalBytes: Long get() = totalBlocks * blockSize.toLong()
    val displayTitle: String
        get() = listOf(vendor, product).filter { it.isNotBlank() }.joinToString(" ").ifBlank {
            usbDevice.productName ?: "USB Mass Storage"
        }
}

/**
 * Trình điều khiển USB Mass Storage Bulk-Only (SCSI) chạy hoàn toàn ở user-space qua USB Host OTG,
 * KHÔNG yêu cầu Root trên điện thoại Android.
 */
class ScsiMassStorage private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
    private val lun: Byte = 0
) : Closeable {

    private var tagCounter = 1
    private val timeoutMs = 15_000
    // Giới hạn 64 KB mỗi gói SCSI WRITE(10) để tương thích tốt mọi cầu USB-OTG & chip controller USB
    private val maxTransferBytes = 64 * 1024

    lateinit var info: UsbBlockDeviceInfo
        private set

    companion object {
        private const val SUBCLASS_SCSI = 6
        private const val SUBCLASS_SFF8070I = 5
        private const val SUBCLASS_ATAPI = 2
        private const val PROTOCOL_BOT = 0x50

        fun findMassStorageInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE &&
                    iface.interfaceProtocol == PROTOCOL_BOT &&
                    (iface.interfaceSubclass == SUBCLASS_SCSI ||
                        iface.interfaceSubclass == SUBCLASS_SFF8070I ||
                        iface.interfaceSubclass == SUBCLASS_ATAPI)
                ) {
                    return iface
                }
            }
            return null
        }

        fun open(usbManager: UsbManager, device: UsbDevice): ScsiMassStorage {
            val iface = findMassStorageInterface(device)
                ?: throw IOException("Thiết bị không hỗ trợ giao thức USB Mass Storage Bulk-Only (SCSI).")
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep else epOut = ep
                }
            }
            if (epIn == null || epOut == null) {
                throw IOException("Không tìm thấy Bulk IN/OUT endpoint trên thiết bị USB.")
            }

            val conn = usbManager.openDevice(device)
                ?: throw IOException("Chưa được cấp quyền truy cập USB OTG. Hãy nhấn 'Cấp quyền USB'.")
            if (!conn.claimInterface(iface, true)) {
                conn.close()
                throw IOException("Không thể chiếm quyền điều khiển giao diện USB (có thể hệ thống đang giữ).")
            }

            val storage = ScsiMassStorage(conn, iface, epIn, epOut)
            try {
                storage.initialize(device)
                return storage
            } catch (e: Exception) {
                storage.close()
                throw e
            }
        }
    }

    private fun initialize(device: UsbDevice) {
        // Thử tối đa 5 lần để vượt trạng thái UNIT ATTENTION ngay sau khi cắm USB
        var ready = false
        for (attempt in 0 until 5) {
            try {
                executeCommand(ScsiProtocol.cdbTestUnitReady(), null, 0, ScsiProtocol.DIR_OUT)
                ready = true
                break
            } catch (_: IOException) {
                runCatching { requestSense() }
                Thread.sleep(200)
            }
        }
        if (!ready) {
            // Tiếp tục hỏi INQUIRY/CAPACITY vì một số USB flash báo ready sau INQUIRY
            runCatching { requestSense() }
        }

        val inqBuf = ByteArray(36)
        executeCommand(ScsiProtocol.cdbInquiry(36), inqBuf, 36, ScsiProtocol.DIR_IN)
        val vendor = String(inqBuf, 8, 8, Charsets.US_ASCII).trim()
        val product = String(inqBuf, 16, 16, Charsets.US_ASCII).trim()
        val rev = String(inqBuf, 32, 4, Charsets.US_ASCII).trim()

        val capBuf = ByteArray(8)
        executeCommand(ScsiProtocol.cdbReadCapacity10(), capBuf, 8, ScsiProtocol.DIR_IN)
        var cap = ScsiProtocol.parseReadCapacity10(capBuf)
        if (cap.totalBlocks == 0x100000000L) {
            val cap16 = ByteArray(32)
            executeCommand(ScsiProtocol.cdbReadCapacity16(), cap16, 32, ScsiProtocol.DIR_IN)
            cap = ScsiProtocol.parseReadCapacity16(cap16)
        }

        info = UsbBlockDeviceInfo(
            deviceId = device.deviceId,
            vendor = vendor.ifBlank { device.manufacturerName.orEmpty() },
            product = product.ifBlank { device.productName.orEmpty() },
            revision = rev,
            totalBlocks = cap.totalBlocks,
            blockSize = cap.blockSize,
            usbDevice = device
        )
    }

    fun readBlocks(startLba: Long, blockCount: Int, dest: ByteArray, destOffset: Int = 0) {
        val blockSize = info.blockSize
        val maxBlocksPerOp = maxOf(1, maxTransferBytes / blockSize)
        var remaining = blockCount
        var curLba = startLba
        var curOff = destOffset

        while (remaining > 0) {
            val count = min(remaining, maxBlocksPerOp)
            val byteLen = count * blockSize
            val chunk = if (curOff == 0 && byteLen == dest.size) dest else ByteArray(byteLen)
            executeCommand(ScsiProtocol.cdbRead10(curLba, count), chunk, byteLen, ScsiProtocol.DIR_IN)
            if (chunk !== dest) {
                System.arraycopy(chunk, 0, dest, curOff, byteLen)
            }
            remaining -= count
            curLba += count
            curOff += byteLen
        }
    }

    fun writeBlocks(startLba: Long, data: ByteArray, length: Int = data.size) {
        val blockSize = info.blockSize
        val totalBlocks = (length + blockSize - 1) / blockSize
        if (startLba + totalBlocks > info.totalBlocks) {
            throw IOException("Dữ liệu vượt quá dung lượng USB đích.")
        }
        val maxBlocksPerOp = maxOf(1, maxTransferBytes / blockSize)
        var writtenBlocks = 0

        while (writtenBlocks < totalBlocks) {
            val count = min(totalBlocks - writtenBlocks, maxBlocksPerOp)
            val byteLen = count * blockSize
            val srcOff = writtenBlocks * blockSize
            val chunk = ByteArray(byteLen)
            val copyLen = min(byteLen, length - srcOff)
            if (copyLen > 0) {
                System.arraycopy(data, srcOff, chunk, 0, copyLen)
            }
            executeCommand(ScsiProtocol.cdbWrite10(startLba + writtenBlocks, count), chunk, byteLen, ScsiProtocol.DIR_OUT)
            writtenBlocks += count
        }
    }

    fun syncCache() {
        // Một số USB giá rẻ bỏ qua SYNC CACHE (10) bằng CHECK CONDITION — bỏ qua an toàn nếu không hỗ trợ
        runCatching {
            executeCommand(ScsiProtocol.cdbSyncCache10(), null, 0, ScsiProtocol.DIR_OUT)
        }
    }

    private fun requestSense(): ByteArray {
        val sense = ByteArray(18)
        executeCommand(ScsiProtocol.cdbRequestSense(18), sense, 18, ScsiProtocol.DIR_IN, retryOnFail = false)
        return sense
    }

    private fun resetRecovery() {
        // Class-specific Bulk-Only Mass Storage Reset (bRequest = 0xFF)
        connection.controlTransfer(0x21, 0xFF, 0, usbInterface.id, null, 0, 3000)
        // CLEAR_FEATURE ENDPOINT_HALT cho cả IN & OUT
        connection.controlTransfer(0x02, 0x01, 0, epIn.address, null, 0, 3000)
        connection.controlTransfer(0x02, 0x01, 0, epOut.address, null, 0, 3000)
    }

    private fun bulkTransferFully(endpoint: UsbEndpoint, buffer: ByteArray, length: Int): Int {
        var transferred = 0
        while (transferred < length) {
            // Android kernel giới hạn từng lời gọi bulkTransfer nên chia an toàn 16KB
            val slice = min(16 * 1024, length - transferred)
            val n = connection.bulkTransfer(endpoint, buffer, transferred, slice, timeoutMs)
            if (n < 0) {
                throw IOException("Lỗi truyền tải USB Bulk (${if (endpoint == epIn) "IN" else "OUT"}): mã $n")
            }
            if (n == 0) break
            transferred += n
        }
        return transferred
    }

    private fun executeCommand(
        cdb: ByteArray,
        data: ByteArray?,
        length: Int,
        direction: Byte,
        retryOnFail: Boolean = true
    ) {
        val tag = tagCounter++
        val cbw = ScsiProtocol.buildCbw(tag, length, direction, lun, cdb)
        val sent = connection.bulkTransfer(epOut, cbw, cbw.size, timeoutMs)
        if (sent != cbw.size) {
            resetRecovery()
            throw IOException("Gửi gói lệnh USB CBW thất bại (đã gửi $sent/${cbw.size} byte).")
        }

        if (data != null && length > 0) {
            try {
                if (direction == ScsiProtocol.DIR_IN) {
                    bulkTransferFully(epIn, data, length)
                } else {
                    bulkTransferFully(epOut, data, length)
                }
            } catch (e: IOException) {
                // Giải phóng stall trên endpoint trước khi đọc CSW theo chuẩn USB BOT
                connection.controlTransfer(
                    0x02, 0x01, 0,
                    if (direction == ScsiProtocol.DIR_IN) epIn.address else epOut.address,
                    null, 0, 3000
                )
                throw e
            }
        }

        val cswRaw = ByteArray(ScsiProtocol.CSW_SIZE)
        var cswRead = connection.bulkTransfer(epIn, cswRaw, cswRaw.size, timeoutMs)
        if (cswRead < 0) {
            connection.controlTransfer(0x02, 0x01, 0, epIn.address, null, 0, 3000)
            cswRead = connection.bulkTransfer(epIn, cswRaw, cswRaw.size, timeoutMs)
        }
        if (cswRead != ScsiProtocol.CSW_SIZE) {
            resetRecovery()
            throw IOException("Không đọc được trạng thái phản hồi USB CSW ($cswRead byte).")
        }

        val csw = ScsiProtocol.parseCsw(cswRaw)
        if (!csw.isValidSignature || csw.tag != tag) {
            resetRecovery()
            throw IOException("Phản hồi USB CSW không hợp lệ (tag khớp=${csw.tag == tag}).")
        }
        if (csw.status == ScsiProtocol.CSW_STATUS_PHASE_ERROR) {
            resetRecovery()
            throw IOException("USB báo lỗi pha truyền tải (Phase Error).")
        }
        if (csw.status != ScsiProtocol.CSW_STATUS_OK) {
            if (retryOnFail) {
                val sense = runCatching { requestSense() }.getOrNull()
                val senseKey = sense?.getOrNull(2)?.toInt()?.and(0x0F) ?: -1
                if (senseKey == 0x06) { // UNIT ATTENTION — thử lại 1 lần
                    executeCommand(cdb, data, length, direction, retryOnFail = false)
                    return
                }
                throw IOException("Lệnh SCSI thất bại (status=${csw.status}, senseKey=0x${senseKey.toString(16)}).")
            }
            throw IOException("Lệnh SCSI thất bại (status=${csw.status}).")
        }
    }

    override fun close() {
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }
}
