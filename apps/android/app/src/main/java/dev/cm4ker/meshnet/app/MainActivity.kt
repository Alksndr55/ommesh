package dev.cm4ker.meshnet.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.session.OmmeshController
import dev.cm4ker.meshnet.app.ui.screens.ConnectScreen
import dev.cm4ker.meshnet.app.ui.screens.WorkspaceScreen
import dev.cm4ker.meshnet.app.ui.theme.OmmeshTheme

class MainActivity : ComponentActivity() {
    private lateinit var controller: OmmeshController

    private val blePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            controller.startBleScan()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        preferFastestRefresh()

        controller = (application as OmmeshApp).controller

        setContent {
            var darkTheme by rememberSaveable { mutableStateOf(true) }
            val snapshot by controller.snapshot.collectAsState()
            val transportLabel by controller.transportLabel.collectAsState()
            val connecting by controller.connecting.collectAsState()
            val bleDevices by controller.bleDevices.collectAsState()
            val scanning by controller.scanning.collectAsState()
            val bleError by controller.bleError.collectAsState()

            OmmeshTheme(darkTheme = darkTheme) {
                val connected = snapshot.status == SessionStatus.READY ||
                    (snapshot.status == SessionStatus.SYNCING && snapshot.selfInfo != null)

                if (!connected) {
                    val effectiveStatus = if (connecting && snapshot.status == SessionStatus.DISCONNECTED) {
                        SessionStatus.CONNECTING
                    } else {
                        snapshot.status
                    }
                    ConnectScreen(
                        status = effectiveStatus,
                        error = snapshot.error,
                        bleDevices = bleDevices,
                        scanning = scanning,
                        bleError = bleError,
                        darkTheme = darkTheme,
                        onToggleTheme = { darkTheme = !darkTheme },
                        onStartBleScan = { requestBleAndScan() },
                        onStopBleScan = { controller.stopBleScan() },
                        onConnectBle = { controller.connectBle(it) },
                        onConnectTcp = { host, port -> controller.connectTcp(host, port) },
                        onConnectDemo = { controller.connectDemo() }
                    )
                } else {
                    WorkspaceScreen(
                        snapshot = snapshot,
                        transportLabel = transportLabel,
                        darkTheme = darkTheme,
                        onToggleTheme = { darkTheme = !darkTheme },
                        onFocusConversation = { controller.focus(it) },
                        onSendDirect = { key, text -> controller.sendDirect(key, text) },
                        onSendChannel = { idx, text -> controller.sendChannel(idx, text) },
                        onSendAdvert = { flood -> controller.sendAdvert(flood) },
                        onRefreshBattery = { controller.refreshBattery() },
                        onDisconnect = { controller.disconnect(null) }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            controller.stopBleScan()
        }
        super.onDestroy()
    }

    private fun requestBleAndScan() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            controller.startBleScan()
        } else {
            blePermissionLauncher.launch(missing.toTypedArray())
        }
    }

    @Suppress("DEPRECATION")
    private fun preferFastestRefresh() {
        val display: Display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display ?: return
        } else {
            windowManager.defaultDisplay
        }
        val current = display.mode
        var best = current
        for (mode in display.supportedModes) {
            if (mode.physicalWidth == current.physicalWidth &&
                mode.physicalHeight == current.physicalHeight &&
                mode.refreshRate > best.refreshRate
            ) {
                best = mode
            }
        }
        val params = window.attributes
        params.preferredDisplayModeId = best.modeId
        window.attributes = params
    }
}
