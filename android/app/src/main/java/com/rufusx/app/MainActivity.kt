package com.rufusx.app

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rufusx.app.ui.RufusXScreen
import com.rufusx.app.ui.RufusXViewModel
import com.rufusx.app.ui.UiEvent
import com.rufusx.app.ui.theme.RufusXTheme

class MainActivity : ComponentActivity() {
    companion object {
        private const val ACTION_USB_PERMISSION = "com.rufusx.app.USB_PERMISSION"
    }

    private val viewModel: RufusXViewModel by viewModels()

    private val pickIsoLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            viewModel.onImagePicked(uri)
        }
    }

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Tùy chọn hiển thị tiến độ ở thanh thông báo Android 13+ */ }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    viewModel.onUsbPermissionResult(granted)
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    viewModel.scanUsbDevices()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(Unit) {
                viewModel.events.collect { event ->
                    when (event) {
                        is UiEvent.Toast -> snackbarHostState.showSnackbar(event.message)
                        is UiEvent.RequestUsbPermission -> askUsbPermission(event.device)
                    }
                }
            }

            RufusXTheme(darkTheme = state.darkMode) {
                RufusXScreen(
                    state = state,
                    snackbarHostState = snackbarHostState,
                    onRefreshUsb = viewModel::scanUsbDevices,
                    onRequestUsbPermission = viewModel::requestPermissionForActiveUsb,
                    onSelectUsb = viewModel::selectUsb,
                    onPickIso = { pickIsoLauncher.launch(arrayOf("*/*")) },
                    onSelectFlashMode = viewModel::setFlashMode,
                    onUpdateWue = viewModel::updateWindowsExperience,
                    onToggleVerify = viewModel::toggleVerify,
                    onComputeChecksum = viewModel::computeImageChecksum,
                    onStartFlash = viewModel::startFlash,
                    onCancelTask = viewModel::cancelActiveTask,
                    onFormatLabelChange = viewModel::updateFormatLabel,
                    onFormatFat32 = viewModel::formatQuickFat32,
                    onWipeMbr = viewModel::wipePartitionTable,
                    onScanBadBlocks = { viewModel.scanBadBlocks(256) },
                    onToggleTheme = viewModel::toggleTheme,
                    onOpenUrl = { url ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            viewModel.scanUsbDevices()
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        super.onDestroy()
    }

    private fun askUsbPermission(device: UsbDevice) {
        val usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else 0
        val pi = PendingIntent.getBroadcast(this, 0, intent, flags)
        usbManager.requestPermission(device, pi)
    }
}
