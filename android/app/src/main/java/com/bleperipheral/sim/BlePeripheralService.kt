package com.bleperipheral.sim

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.BlePermissions
import com.bleperipheral.sim.core.PeripheralState
import com.bleperipheral.sim.plugin.PluginPackageInstaller
import com.bleperipheral.sim.webui.WebUiServer
import java.io.File
import java.util.UUID

/** Owns the foreground lifecycle and wires the web, plugin and BLE modules together. */
class BlePeripheralService : Service() {

    private lateinit var server: BlePeripheralServer
    private lateinit var webUiServer: WebUiServer
    private lateinit var coordinator: ControlCoordinator
    private var foregroundStarted = false
    private var stopping = false
    private var destroying = false
    private var serverReleased = false
    private var lastNotificationSnapshot: NotificationSnapshot? = null

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF,
                BluetoothAdapter.STATE_OFF,
                -> server.stopBecauseBluetoothDisabled()
                BluetoothAdapter.STATE_ON -> server.onBluetoothEnabled()
            }
        }
    }

    private data class NotificationSnapshot(
        val running: Boolean,
        val advertising: Boolean,
        val connectedAddress: String?,
        val lastError: String?,
        val webUiUrl: String?,
    )

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createNotificationChannel()
        }

        server = BlePeripheralServer(
            context = applicationContext,
            onGattEvent = { event ->
                if (!destroying && ::webUiServer.isInitialized) webUiServer.broadcast(event)
            },
            onState = { state ->
                if (::coordinator.isInitialized) coordinator.onBleState(state)
            },
            onLog = BlePeripheralRuntime::addLog,
        )
        val pluginsRoot = File(filesDir, "plugins")
        coordinator = ControlCoordinator(
            context = applicationContext,
            server = server,
            installer = PluginPackageInstaller(pluginsRoot),
            webUiVersion = BuildConfig.VERSION_NAME,
            pluginCoreVersion = BuildConfig.PLUGIN_CORE_VERSION,
            minimumPluginCoreVersion = BuildConfig.MINIMUM_PLUGIN_CORE_VERSION,
            onStateChanged = ::onCoordinatorState,
            log = BlePeripheralRuntime::addLog,
        )
        webUiServer = WebUiServer(
            context = applicationContext,
            token = UUID.randomUUID().toString().replace("-", "").take(12),
            pluginsRoot = pluginsRoot,
            onTextMessage = coordinator::handleTextMessage,
            onBinaryMessage = coordinator::handleBinaryMessage,
            log = BlePeripheralRuntime::addLog,
        )
        coordinator.attachWebServer(webUiServer)
        server.recoverAdapterNameIfPossible()

        runCatching {
            ContextCompat.registerReceiver(
                this,
                bluetoothStateReceiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED,
            )
        }.onFailure { error ->
            BlePeripheralRuntime.addLog("无法监听蓝牙开关状态：${error.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENSURE_CONTROL -> ensureControlRunning()
            ACTION_STOP -> server.stop()
            ACTION_RELEASE -> handleRelease()
            else -> stopSelfSafely()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        BlePeripheralRuntime.addLog("[WS] BlePeripheralService onDestroy")
        destroying = true
        runCatching { unregisterReceiver(bluetoothStateReceiver) }
        webUiServer.stop()
        releaseServerOnce()
        publishStoppedState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
        super.onDestroy()
    }

    private fun ensureControlRunning() {
        BlePeripheralRuntime.addLog("[WS] BlePeripheralService ensureControlRunning")
        if (!BlePermissions.hasRequiredPermissions(this)) {
            BlePeripheralRuntime.addLog("缺少蓝牙权限，控制服务未启动")
            stopSelfSafely()
            return
        }
        ensureForegroundStarted()
        if (!webUiServer.start()) {
            BlePeripheralRuntime.addLog("❌ Web UI 启动失败")
            return
        }
        coordinator.publishState()
    }

    private fun ensureForegroundStarted() {
        if (foregroundStarted) return
        val initialState = BlePeripheralRuntime.currentState()
        startForeground(NOTIFICATION_ID, buildNotification(initialState))
        lastNotificationSnapshot = initialState.toNotificationSnapshot()
        foregroundStarted = true
    }

    private fun handleRelease() {
        releaseServerOnce()
        stopSelfSafely()
    }

    private fun onCoordinatorState(state: PeripheralState) {
        BlePeripheralRuntime.publishState(state)
        if (!destroying && foregroundStarted) {
            updateNotification(state)
        }
    }

    private fun stopSelfSafely() {
        if (stopping) return
        stopping = true
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        stopSelf()
    }

    private fun releaseServerOnce() {
        if (serverReleased) return
        serverReleased = true
        server.release()
    }

    private fun updateNotification(state: PeripheralState) {
        val snapshot = state.toNotificationSnapshot()
        if (snapshot == lastNotificationSnapshot) return
        lastNotificationSnapshot = snapshot
        startForeground(NOTIFICATION_ID, buildNotification(state))
    }

    private fun publishStoppedState() {
        val previous = BlePeripheralRuntime.currentState()
        BlePeripheralRuntime.publishState(
            PeripheralState(
                adapterName = previous.adapterName,
                lastError = previous.lastError,
            ),
        )
    }

    private fun buildNotification(state: PeripheralState): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            CONTENT_INTENT_REQUEST_CODE,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val actionIntent = if (state.running) stopIntent(this) else releaseIntent(this)
        val actionLabel = if (state.running) {
            getString(R.string.ble_service_stop_action)
        } else {
            getString(R.string.ble_service_release_action)
        }
        val actionPendingIntent = PendingIntent.getService(
            this,
            STOP_INTENT_REQUEST_CODE,
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val statusText = when {
            state.lastError != null -> "错误：${state.lastError}"
            state.connectedAddress != null -> "已连接 ${state.connectedAddress}"
            state.advertising -> "广播中，Web UI 可控制"
            state.running -> "正在注册 GATT 服务"
            state.webUiUrl != null -> "Web UI 已就绪"
            else -> "等待启动"
        }

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ble)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setContentIntent(contentIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(0, actionLabel, actionPendingIntent)
            .build()
    }

    private fun PeripheralState.toNotificationSnapshot(): NotificationSnapshot =
        NotificationSnapshot(
            running = running,
            advertising = advertising,
            connectedAddress = connectedAddress,
            lastError = lastError,
            webUiUrl = webUiUrl,
        )

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.ble_service_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.ble_service_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val ACTION_ENSURE_CONTROL = "com.bleperipheral.sim.action.ENSURE_CONTROL"
        private const val ACTION_STOP = "com.bleperipheral.sim.action.STOP"
        private const val ACTION_RELEASE = "com.bleperipheral.sim.action.RELEASE"

        private const val NOTIFICATION_CHANNEL_ID = "ble_peripheral_session"
        private const val NOTIFICATION_ID = 1001
        private const val CONTENT_INTENT_REQUEST_CODE = 10
        private const val STOP_INTENT_REQUEST_CODE = 11

        fun ensureControlIntent(context: Context): Intent =
            Intent(context, BlePeripheralService::class.java).setAction(ACTION_ENSURE_CONTROL)

        private fun stopIntent(context: Context): Intent =
            Intent(context, BlePeripheralService::class.java).setAction(ACTION_STOP)

        private fun releaseIntent(context: Context): Intent =
            Intent(context, BlePeripheralService::class.java).setAction(ACTION_RELEASE)
    }
}
