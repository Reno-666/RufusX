package com.rufusx.app.ui

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rufusx.app.usb.AndroidFlashMode
import com.rufusx.app.usb.AndroidImageInfo
import com.rufusx.app.usb.Fat32Formatter
import com.rufusx.app.usb.FileChannelSource
import com.rufusx.app.usb.FlashService
import com.rufusx.app.usb.IsoInspector
import com.rufusx.app.usb.IsoInspector.toHex
import com.rufusx.app.usb.ScsiBlockWriter
import com.rufusx.app.usb.ScsiMassStorage
import com.rufusx.app.usb.UsbBlockDeviceInfo
import com.rufusx.app.usb.WindowsExFatFlasher
import com.rufusx.app.usb.WindowsExperienceConfig
import java.io.FileInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import kotlin.math.min

sealed interface UiEvent {
    data class Toast(val message: String) : UiEvent
    data class RequestUsbPermission(val device: UsbDevice) : UiEvent
}

data class UsbCandidate(
    val usbDevice: UsbDevice,
    val hasPermission: Boolean,
    val blockInfo: UsbBlockDeviceInfo? = null
) {
    val title: String
        get() = blockInfo?.displayTitle
            ?: listOfNotNull(usbDevice.manufacturerName, usbDevice.productName)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { "USB Mass Storage (#${usbDevice.deviceId})" }

    val subtitle: String
        get() = if (blockInfo != null) {
            "${IsoInspector.formatBytes(blockInfo.totalBytes)} · Block ${blockInfo.blockSize} B · Đã sẵn sàng OTG"
        } else if (hasPermission) {
            "Đã cấp quyền · Đang đọc dung lượng..."
        } else {
            "Chưa cấp quyền USB OTG · Chạm để cấp quyền"
        }
}

data class RufusXUiState(
    val darkMode: Boolean = true,
    val usbDevices: List<UsbCandidate> = emptyList(),
    val selectedUsbIndex: Int = 0,
    val selectedImage: AndroidImageInfo? = null,
    val flashMode: AndroidFlashMode = AndroidFlashMode.DD_RAW,
    val windowsExperience: WindowsExperienceConfig = WindowsExperienceConfig(),
    val verifyAfterWrite: Boolean = true,
    val formatLabel: String = "RUFUSX_USB",
    val isBusy: Boolean = false,
    val stageText: String = "Cắm USB qua cáp OTG và chọn tệp ISO để bắt đầu.",
    val progress: Float = 0f,
    val isIndeterminate: Boolean = false,
    val speedMbps: Double = 0.0,
    val etaSeconds: Long = -1,
    val writtenBytes: Long = 0L,
    val lastSha256: String? = null,
    val lastMd5: String? = null,
    val logs: List<String> = emptyList()
) {
    val activeUsb: UsbCandidate? get() = usbDevices.getOrNull(selectedUsbIndex)
    val canFlash: Boolean
        get() = !isBusy && activeUsb?.blockInfo != null && selectedImage?.uri != null
}

class RufusXViewModel(app: Application) : AndroidViewModel(app) {
    private val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _state = MutableStateFlow(RufusXUiState())
    val state: StateFlow<RufusXUiState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var activeJob: Job? = null
    private val cancelFlag = AtomicBoolean(false)

    init {
        appendLog("Khởi động RufusX Android (USB OTG SCSI Engine — không cần Root).")
        scanUsbDevices()
    }

    fun toggleTheme() {
        _state.update { it.copy(darkMode = !it.darkMode) }
    }

    fun toggleVerify(enabled: Boolean) {
        _state.update { it.copy(verifyAfterWrite = enabled) }
    }

    fun setFlashMode(mode: AndroidFlashMode) {
        _state.update { it.copy(flashMode = mode) }
    }

    fun updateWindowsExperience(transform: (WindowsExperienceConfig) -> WindowsExperienceConfig) {
        _state.update { it.copy(windowsExperience = transform(it.windowsExperience)) }
    }

    fun updateFormatLabel(label: String) {
        _state.update { it.copy(formatLabel = label.take(11)) }
    }

    fun selectUsb(index: Int) {
        _state.update { it.copy(selectedUsbIndex = index) }
    }

    fun scanUsbDevices() {
        viewModelScope.launch(Dispatchers.IO) {
            val found = usbManager.deviceList.values.filter {
                ScsiMassStorage.findMassStorageInterface(it) != null
            }
            val list = found.map { dev ->
                val granted = usbManager.hasPermission(dev)
                val info = if (granted) {
                    runCatching {
                        ScsiMassStorage.open(usbManager, dev).use { it.info }
                    }.onFailure { err ->
                        appendLog("Không đọc được SCSI trên ${dev.deviceName}: ${err.message}")
                    }.getOrNull()
                } else null
                UsbCandidate(usbDevice = dev, hasPermission = granted, blockInfo = info)
            }
            _state.update { st ->
                st.copy(
                    usbDevices = list,
                    selectedUsbIndex = st.selectedUsbIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0)),
                    stageText = if (!st.isBusy) {
                        when {
                            list.isEmpty() -> "Chưa thấy USB OTG. Hãy cắm USB qua đầu chuyển OTG rồi bấm Làm mới."
                            list.any { it.blockInfo != null } -> "USB OTG đã sẵn sàng ghi tệp ISO."
                            else -> "Đã phát hiện USB OTG — chạm 'Cấp quyền USB OTG' để đọc dung lượng."
                        }
                    } else st.stageText
                )
            }
            appendLog("Quét USB OTG: tìm thấy ${list.size} thiết bị Mass Storage.")
        }
    }

    fun requestPermissionForActiveUsb() {
        val candidate = _state.value.activeUsb ?: return
        viewModelScope.launch {
            _events.send(UiEvent.RequestUsbPermission(candidate.usbDevice))
        }
    }

    fun onUsbPermissionResult(granted: Boolean) {
        appendLog(if (granted) "Người dùng đã cấp quyền USB OTG." else "Quyền USB OTG bị từ chối.")
        if (granted) {
            scanUsbDevices()
        } else {
            emitToast("Cần cấp quyền USB OTG để RufusX giao tiếp trực tiếp với USB.")
        }
    }

    fun onImagePicked(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(stageText = "Đang phân tích cấu trúc tệp ISO...") }
            runCatching {
                IsoInspector.inspectUri(getApplication(), uri)
            }.onSuccess { info ->
                _state.update {
                    it.copy(
                        selectedImage = info,
                        flashMode = info.recommendedMode,
                        lastSha256 = null,
                        lastMd5 = null,
                        stageText = "Đã nạp ${info.filename} (${IsoInspector.formatBytes(info.sizeBytes)}). Sẵn sàng ghi."
                    )
                }
                appendLog("Đã chọn tệp: ${info.filename} (${IsoInspector.formatBytes(info.sizeBytes)}, mode=${info.recommendedMode}, win=${info.isWindowsIso}).")
            }.onFailure { err ->
                emitToast("Không đọc được tệp: ${err.message}")
                appendLog("[LỖI] Đọc tệp ISO thất bại: ${err.message}")
            }
        }
    }

    fun computeImageChecksum() {
        val img = _state.value.selectedImage ?: return
        val uri = img.uri ?: return
        if (_state.value.isBusy) return

        cancelFlag.set(false)
        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _state.update {
                it.copy(isBusy = true, isIndeterminate = false, progress = 0f, stageText = "Đang tính SHA-256 & MD5...")
            }
            try {
                val (sha, md5) = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { stream ->
                    IsoInspector.computeChecksums(
                        input = stream,
                        totalBytes = img.sizeBytes,
                        onProgress = { done, total ->
                            val frac = if (total > 0) done.toFloat() / total else 0f
                            _state.update { it.copy(progress = frac, writtenBytes = done) }
                        },
                        isCancelled = { cancelFlag.get() }
                    )
                }
                _state.update {
                    it.copy(
                        isBusy = false,
                        progress = 1f,
                        lastSha256 = sha,
                        lastMd5 = md5,
                        stageText = "Đã tính xong SHA-256 & MD5 cho ${img.filename}."
                    )
                }
                appendLog("SHA-256: $sha")
                appendLog("MD5    : $md5")
                emitToast("Đã tính xong mã kiểm tra SHA-256 & MD5.")
            } catch (e: Exception) {
                finishWithError(e)
            }
        }
    }

    fun startFlash() {
        val usb = _state.value.activeUsb ?: return
        val blockInfo = usb.blockInfo ?: return
        val img = _state.value.selectedImage ?: return
        val uri = img.uri ?: return
        if (_state.value.isBusy) return

        if (!img.isGzip && img.sizeBytes > blockInfo.totalBytes) {
            emitToast("Tệp ISO (${IsoInspector.formatBytes(img.sizeBytes)}) lớn hơn dung lượng USB (${IsoInspector.formatBytes(blockInfo.totalBytes)})!")
            return
        }

        val verify = _state.value.verifyAfterWrite
        val mode = _state.value.flashMode
        val wueCfg = _state.value.windowsExperience
        cancelFlag.set(false)
        val ctx = getApplication<Application>()
        FlashService.start(ctx, "Đang ghi ${img.filename}")

        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _state.update {
                it.copy(
                    isBusy = true,
                    progress = 0f,
                    isIndeterminate = mode == AndroidFlashMode.DD_RAW && img.isGzip,
                    speedMbps = 0.0,
                    etaSeconds = -1,
                    writtenBytes = 0L,
                    stageText = "Đang mở kết nối USB OTG SCSI..."
                )
            }
            try {
                ScsiMassStorage.open(usbManager, usb.usbDevice).use { storage ->
                    if (mode == AndroidFlashMode.WINDOWS_UEFI_EXFAT) {
                        val uefiBytes = ctx.assets.open("uefi-ntfs.img").use { it.readBytes() }
                        val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
                            ?: throw IllegalStateException("Không thể mở quyền truy cập ngẫu nhiên tới tệp ISO.")
                        val startedMs = System.currentTimeMillis()
                        appendLog("Bắt đầu tạo USB Windows UEFI:NTFS (exFAT + uefi-ntfs.img) cho ${img.filename} trên ${usb.title}.")
                        val written = pfd.use { fd ->
                            val fis = FileInputStream(fd.fileDescriptor)
                            FileChannelSource(fis.channel, fis).use { source ->
                                WindowsExFatFlasher.flashWindowsIso(
                                    source = source,
                                    writer = ScsiBlockWriter(storage),
                                    uefiNtfsImg = uefiBytes,
                                    volumeLabel = img.volumeLabel.ifBlank { "RUFUSX_WIN" },
                                    unattendConfig = wueCfg,
                                    onProgress = { pct, msg, doneBytes, totalBytes ->
                                        val elapsedSec = maxOf((System.currentTimeMillis() - startedMs) / 1000.0, 0.001)
                                        val bps = doneBytes / elapsedSec
                                        val speedMb = bps / (1024.0 * 1024.0)
                                        val eta = if (totalBytes > doneBytes && bps > 0) ((totalBytes - doneBytes) / bps).toLong() else -1L
                                        _state.update {
                                            it.copy(
                                                progress = pct,
                                                isIndeterminate = false,
                                                speedMbps = speedMb,
                                                etaSeconds = eta,
                                                writtenBytes = doneBytes,
                                                stageText = msg
                                            )
                                        }
                                        FlashService.update(
                                            ctx,
                                            "Đang tạo USB Windows: ${img.filename}",
                                            String.format(Locale.US, "%.1f MB/s · %d%%", speedMb, (pct * 100).toInt()),
                                            (pct * 100).toInt()
                                        )
                                    },
                                    isCancelled = { cancelFlag.get() }
                                )
                            }
                        }
                        _state.update {
                            it.copy(
                                isBusy = false,
                                isIndeterminate = false,
                                progress = 1f,
                                writtenBytes = written,
                                etaSeconds = 0,
                                stageText = "Hoàn tất tạo USB cài Windows (${IsoInspector.formatBytes(written)}) chuẩn UEFI:NTFS! Cắm vào PC là boot ngay."
                            )
                        }
                        appendLog("[OK] Đã tạo xong USB Windows UEFI:NTFS (${IsoInspector.formatBytes(written)}) trên ${usb.title}.")
                        emitToast("Tạo USB cài Windows thành công! Sẵn sàng cắm vào PC.")
                        return@launch
                    }

                    val blockSize = storage.info.blockSize
                    val chunkBytes = 64 * 1024 // 64 KB mỗi lần truyền ổn định cho OTG
                    val buffer = ByteArray(chunkBytes)
                    val sha256 = MessageDigest.getInstance("SHA-256")
                    val rawStream = ctx.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Không thể mở tệp nguồn.")
                    val input = if (img.isGzip) {
                        GZIPInputStream(BufferedInputStream(rawStream, chunkBytes), chunkBytes)
                    } else {
                        BufferedInputStream(rawStream, chunkBytes)
                    }

                    var lba = 0L
                    var written = 0L
                    val startedMs = System.currentTimeMillis()
                    var lastUiMs = 0L
                    appendLog("Bắt đầu ghi ${img.filename} vào ${usb.title} (blockSize=$blockSize, gzip=${img.isGzip}, verify=$verify).")

                    input.use { stream ->
                        while (true) {
                            if (cancelFlag.get()) throw CancellationException("Người dùng đã hủy quá trình ghi.")
                            var filled = 0
                            while (filled < chunkBytes) {
                                val n = stream.read(buffer, filled, chunkBytes - filled)
                                if (n < 0) break
                                filled += n
                            }
                            if (filled == 0) break

                            if (verify) sha256.update(buffer, 0, filled)
                            val blocksInChunk = (filled + blockSize - 1) / blockSize
                            val alignedLen = blocksInChunk * blockSize
                            if (alignedLen > filled) {
                                java.util.Arrays.fill(buffer, filled, alignedLen, 0.toByte())
                            }
                            storage.writeBlocks(lba, buffer, alignedLen)
                            lba += blocksInChunk
                            written += filled

                            val now = System.currentTimeMillis()
                            if (now - lastUiMs >= 300) {
                                val elapsedSec = maxOf((now - startedMs) / 1000.0, 0.001)
                                val bps = written / elapsedSec
                                val speedMb = bps / (1024.0 * 1024.0)
                                val frac = if (!img.isGzip && img.sizeBytes > 0) {
                                    (written.toFloat() / img.sizeBytes).coerceIn(0f, 1f)
                                } else 0f
                                val eta = if (!img.isGzip && bps > 0) ((img.sizeBytes - written) / bps).toLong() else -1L
                                _state.update {
                                    it.copy(
                                        progress = frac,
                                        isIndeterminate = img.isGzip,
                                        speedMbps = speedMb,
                                        etaSeconds = eta,
                                        writtenBytes = written,
                                        stageText = "Đang ghi USB OTG (${IsoInspector.formatBytes(written)})..."
                                    )
                                }
                                FlashService.update(
                                    ctx,
                                    "Đang ghi ${img.filename}",
                                    String.format(Locale.US, "%.1f MB/s · %s", speedMb, IsoInspector.formatBytes(written)),
                                    if (img.isGzip) -1 else (frac * 100).toInt()
                                )
                                lastUiMs = now
                            }
                        }
                    }

                    _state.update { it.copy(stageText = "Đang xả bộ đệm phần cứng USB (SYNCHRONIZE CACHE)...") }
                    storage.syncCache()

                    val sourceHash = sha256.digest().toHex()
                    if (verify) {
                        verifyWrittenData(ctx, storage, written, sourceHash)
                    }

                    _state.update {
                        it.copy(
                            isBusy = false,
                            isIndeterminate = false,
                            progress = 1f,
                            writtenBytes = written,
                            etaSeconds = 0,
                            lastSha256 = if (verify) sourceHash else it.lastSha256,
                            stageText = "Hoàn tất ghi ${IsoInspector.formatBytes(written)}! Bạn có thể rút USB cắm vào PC."
                        )
                    }
                    appendLog("[OK] Hoàn tất ghi ${IsoInspector.formatBytes(written)} vào ${usb.title}.")
                    emitToast("Ghi USB thành công! Sẵn sàng khởi động máy tính.")
                }
            } catch (e: Exception) {
                finishWithError(e)
            } finally {
                FlashService.stop(ctx)
            }
        }
    }

    private fun verifyWrittenData(
        ctx: Context,
        storage: ScsiMassStorage,
        totalBytes: Long,
        expectedSha256: String
    ) {
        appendLog("Bắt đầu xác minh SHA-256 ngược từ USB ($totalBytes byte)...")
        _state.update {
            it.copy(isIndeterminate = false, progress = 0f, stageText = "Đang đọc lại USB để xác minh SHA-256...")
        }
        val blockSize = storage.info.blockSize
        val blocksPerChunk = maxOf(1, (64 * 1024) / blockSize)
        val chunkBuf = ByteArray(blocksPerChunk * blockSize)
        val verifier = MessageDigest.getInstance("SHA-256")

        var verified = 0L
        var lba = 0L
        val startedMs = System.currentTimeMillis()
        var lastUiMs = 0L

        while (verified < totalBytes) {
            if (cancelFlag.get()) throw CancellationException("Đã hủy bước xác minh SHA-256.")
            val remBytes = totalBytes - verified
            val needBlocks = min(blocksPerChunk.toLong(), (remBytes + blockSize - 1) / blockSize).toInt()
            storage.readBlocks(lba, needBlocks, chunkBuf)
            val take = min(remBytes, needBlocks.toLong() * blockSize).toInt()
            verifier.update(chunkBuf, 0, take)
            verified += take
            lba += needBlocks

            val now = System.currentTimeMillis()
            if (now - lastUiMs >= 300 || verified >= totalBytes) {
                val frac = (verified.toFloat() / maxOf(totalBytes, 1L)).coerceIn(0f, 1f)
                val speedMb = (verified / maxOf((now - startedMs) / 1000.0, 0.001)) / (1024.0 * 1024.0)
                _state.update {
                    it.copy(
                        progress = frac,
                        speedMbps = speedMb,
                        writtenBytes = verified,
                        stageText = "Đang xác minh SHA-256 (${(frac * 100).toInt()}%)..."
                    )
                }
                FlashService.update(
                    ctx,
                    "Đang xác minh USB OTG",
                    String.format(Locale.US, "%.1f MB/s · %d%%", speedMb, (frac * 100).toInt()),
                    (frac * 100).toInt()
                )
                lastUiMs = now
            }
        }

        val actual = verifier.digest().toHex()
        appendLog("SHA-256 nguồn: $expectedSha256")
        appendLog("SHA-256 USB  : $actual")
        if (actual != expectedSha256) {
            throw IllegalStateException("XÁC MINH THẤT BẠI: Dữ liệu trên USB không khớp SHA-256 nguồn! USB có thể lỗi hoặc lỏng cáp OTG.")
        }
        appendLog("Xác minh SHA-256 khớp 100%!")
    }

    fun formatQuickFat32() {
        val usb = _state.value.activeUsb ?: return
        if (usb.blockInfo == null || _state.value.isBusy) return
        val label = _state.value.formatLabel.ifBlank { "RUFUSX_USB" }
        val ctx = getApplication<Application>()
        FlashService.start(ctx, "Đang định dạng FAT32")

        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(isBusy = true, isIndeterminate = false, progress = 0f, stageText = "Đang định dạng FAT32...") }
            try {
                ScsiMassStorage.open(usbManager, usb.usbDevice).use { storage ->
                    Fat32Formatter.formatQuickFat32(storage, label) { pct, msg ->
                        _state.update { it.copy(progress = pct, stageText = msg) }
                    }
                }
                _state.update { it.copy(isBusy = false, progress = 1f, stageText = "Đã khôi phục và định dạng nhanh FAT32 thành công!") }
                appendLog("[OK] Đã định dạng nhanh FAT32 ($label) cho ${usb.title}.")
                emitToast("Định dạng nhanh FAT32 thành công!")
            } catch (e: Exception) {
                finishWithError(e)
            } finally {
                FlashService.stop(ctx)
            }
        }
    }

    fun wipePartitionTable() {
        val usb = _state.value.activeUsb ?: return
        if (usb.blockInfo == null || _state.value.isBusy) return
        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(isBusy = true, isIndeterminate = false, progress = 0f, stageText = "Đang xóa sạch MBR/GPT...") }
            try {
                ScsiMassStorage.open(usbManager, usb.usbDevice).use { storage ->
                    Fat32Formatter.wipePartitionTable(storage) { pct, msg ->
                        _state.update { it.copy(progress = pct, stageText = msg) }
                    }
                }
                _state.update { it.copy(isBusy = false, progress = 1f, stageText = "Đã xóa sạch bảng phân vùng đầu USB.") }
                appendLog("[OK] Đã Wipe 2 MiB đầu đĩa của ${usb.title}.")
                emitToast("Đã xóa sạch MBR/GPT của USB.")
            } catch (e: Exception) {
                finishWithError(e)
            }
        }
    }

    fun scanBadBlocks(maxScanMb: Int = 256) {
        val usb = _state.value.activeUsb ?: return
        if (usb.blockInfo == null || _state.value.isBusy) return
        cancelFlag.set(false)
        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _state.update {
                it.copy(isBusy = true, isIndeterminate = false, progress = 0f, stageText = "Đang quét kiểm tra khối đọc USB...")
            }
            try {
                ScsiMassStorage.open(usbManager, usb.usbDevice).use { storage ->
                    val blockSize = storage.info.blockSize
                    val limitBlocks = min(storage.info.totalBlocks, (maxScanMb.toLong() * 1024 * 1024) / blockSize)
                    val stepBlocks = maxOf(1, (64 * 1024) / blockSize)
                    val buf = ByteArray(stepBlocks * blockSize)
                    var lba = 0L
                    var bad = 0
                    while (lba < limitBlocks) {
                        if (cancelFlag.get()) throw CancellationException("Đã hủy quét lỗi khối.")
                        val count = min(stepBlocks.toLong(), limitBlocks - lba).toInt()
                        try {
                            storage.readBlocks(lba, count, buf)
                        } catch (e: Exception) {
                            bad++
                            appendLog("Khối lỗi đọc tại LBA $lba: ${e.message}")
                        }
                        lba += count
                        _state.update {
                            it.copy(
                                progress = (lba.toFloat() / maxOf(limitBlocks, 1L)).coerceIn(0f, 1f),
                                stageText = "Đang quét Bad Blocks (${(lba * blockSize) / (1024 * 1024)} / $maxScanMb MB) · Lỗi: $bad"
                            )
                        }
                    }
                    _state.update {
                        it.copy(
                            isBusy = false,
                            progress = 1f,
                            stageText = "Quét xong $maxScanMb MB đầu USB: phát hiện $bad khối lỗi."
                        )
                    }
                    appendLog("[OK] Quét Bad Blocks ($maxScanMb MB): $bad khối lỗi.")
                    emitToast("Hoàn tất quét Bad Blocks: $bad khối lỗi.")
                }
            } catch (e: Exception) {
                finishWithError(e)
            }
        }
    }

    fun cancelActiveTask() {
        cancelFlag.set(true)
        activeJob?.cancel()
        appendLog("Đã gửi yêu cầu dừng tác vụ.")
    }

    private fun finishWithError(err: Exception) {
        val msg = err.message ?: "Tác vụ bị dừng đột ngột."
        _state.update { it.copy(isBusy = false, isIndeterminate = false, stageText = msg) }
        appendLog("[LỖI] $msg")
        emitToast(msg)
    }

    private fun emitToast(msg: String) {
        viewModelScope.launch { _events.send(UiEvent.Toast(msg)) }
    }

    private fun appendLog(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { st -> st.copy(logs = (st.logs + "[$ts] $line").takeLast(200)) }
    }
}
