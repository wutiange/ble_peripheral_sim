package com.bleperipheral.sim.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.Build
import android.util.Log
import com.bleperipheral.sim.core.gatt.GattCharacteristicSpec
import com.bleperipheral.sim.core.gatt.GattDescriptorSpec
import com.bleperipheral.sim.core.gatt.GattProfileSpec
import com.bleperipheral.sim.core.gatt.GattProfileValidator
import com.bleperipheral.sim.core.gatt.GattUuids
import com.bleperipheral.sim.core.advertising.AdvertisingSetSession
import com.bleperipheral.sim.core.advertising.applyAdvertisingPolicyRequest
import com.bleperipheral.sim.core.advertising.beginAdvertising
import com.bleperipheral.sim.core.advertising.restartAdvertisingAfterDisconnect
import com.bleperipheral.sim.core.advertising.startAdvertisingRequest
import com.bleperipheral.sim.core.advertising.stopAdvertisingInternal
import com.bleperipheral.sim.core.advertising.stopAdvertisingRequest
import com.bleperipheral.sim.core.advertising.suspendAdvertising
import com.bleperipheral.sim.core.notification.cancelNotificationTimeout
import com.bleperipheral.sim.core.notification.drainNotifications
import com.bleperipheral.sim.core.notification.enqueueNotification
import com.bleperipheral.sim.core.notification.notificationsClear
import com.bleperipheral.sim.core.gatt.indexProfile
import com.bleperipheral.sim.core.gatt.prepareGattTable
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Public facade for the Android BLE peripheral runtime.
 *
 * Lifecycle and public operations live here; GATT registration, callbacks, advertising,
 * notifications and diagnostics are delegated to their focused packages.
 */
class BlePeripheralServer(
    internal val context: Context,
    internal val onGattEvent: (JSONObject) -> Unit,
    private val onState: (PeripheralState) -> Unit,
    private val onLog: (String) -> Unit,
) {

    internal val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    internal val adapter: BluetoothAdapter? get() = manager?.adapter
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    internal var gattServer: BluetoothGattServer? = null
    internal var advertiser: BluetoothLeAdvertiser? = null
    internal var activeAdvertiseCallback: AdvertiseCallback? = null
    internal var advertisingSetSession: AdvertisingSetSession? = null

    @Volatile
    internal var connectedDevice: BluetoothDevice? = null
    @Volatile
    internal var negotiatedMtu = 23
    @Volatile
    internal var activeDefinition: RemotePeripheralDefinition? = null
    internal var advertisingPolicy = AdvertisingPolicySpec()
    internal var advertisingRequested = false
    internal var advertisingExplicitlyRequested = false

    @Volatile
    internal var running = false
    @Volatile
    internal var gattTableReady = false
    internal var forceGattTableRebuild = true
    internal var builtProfileHash: String? = null
    internal var pendingProfileHash: String? = null
    internal var requestedProfileHash: String? = null
    internal var tableVersion = 0L
    internal var serviceAddPending = false
    internal var advertisingStartPending = false
    internal val pendingServices = ArrayDeque<BluetoothGattService>()

    @Volatile
    internal var activeSessionId = 0L
    private var sessionIdSequence = 0L
    @Volatile
    internal var gattServerGeneration = 0L
    private var gattServerGenerationSequence = 0L

    internal var activeProfile: GattProfileSpec? = null

    @Volatile
    internal var characteristicSpecs: Map<UUID, GattCharacteristicSpec> = emptyMap()
    @Volatile
    internal var descriptorSpecs: Map<DescriptorKey, GattDescriptorSpec> = emptyMap()
    internal val characteristicObjects = mutableMapOf<UUID, BluetoothGattCharacteristic>()
    internal val characteristicValues = ConcurrentHashMap<UUID, ByteArray>()
    internal val descriptorValues = ConcurrentHashMap<DescriptorKey, ByteArray>()
    internal val subscriptions = mutableMapOf<UUID, AtomicBoolean>()

    internal val preparedWriteBuffers = mutableMapOf<PreparedWriteKey, PreparedWriteBuffer>()
    internal val notificationQueue = NotificationFrameQueue(MAX_QUEUED_NOTIFICATION_PACKETS)
    internal var notificationInFlight = false
    internal var notificationBlocked = false

    internal var serviceRegistrationTimeoutJob: Job? = null
    internal var advertisingStartTimeoutJob: Job? = null
    internal var advertisingRestartJob: Job? = null
    private var disconnectFallbackJob: Job? = null
    internal var notificationTimeoutJob: Job? = null

    internal var state = PeripheralState()

    fun hasPermissions(): Boolean = BlePermissions.hasRequiredPermissions(context)

    @SuppressLint("MissingPermission")
    fun start(definition: RemotePeripheralDefinition): Boolean {
        if (running) {
            reportError("外设已在运行")
            return false
        }
        val normalized = RemotePeripheralDefinitionValidator.normalized(definition)
        val definitionErrors = RemotePeripheralDefinitionValidator.validate(normalized)
        if (definitionErrors.isNotEmpty()) {
            reportError(definitionErrors.first())
            return false
        }
        if (!hasPermissions()) {
            reportError("缺少蓝牙权限")
            return false
        }
        val adapter = adapter
        if (adapter == null) {
            reportError("设备不支持蓝牙")
            return false
        }
        if (!adapter.isEnabled) {
            reportError(BluetoothDisabledError.ACTIVATION_BLOCKED)
            return false
        }

        val profile = normalized.profile
        disconnectFallbackJob?.cancel()
        disconnectFallbackJob = null
        stopRuntime()
        if (hasConnectedGattServerClients()) {
            releaseGattServer()
            log("检测到旧 central 连接，已释放旧 GATT server")
        }
        activeDefinition = normalized
        advertisingPolicy = normalized.advertisingPolicy
        advertisingRequested = advertisingPolicy.startOnActivate
        advertisingExplicitlyRequested = false
        if (!applyAdapterName(normalized.deviceName)) {
            reportError("无法设置系统蓝牙名称")
            return false
        }

        activeProfile = profile
        requestedProfileHash = GattProfileValidator.tableHash(normalized.id, profile)
        indexProfile(profile)

        running = true
        val sessionId = nextSessionId()
        activeSessionId = sessionId

        state = PeripheralState(
            running = true,
            adapterName = readAdapterName(),
            gattTableReady = gattTableReady,
            peripheralId = normalized.id,
            peripheralName = normalized.name,
            peripheralVersion = normalized.version,
        )
        publishState()

        when (prepareGattTable()) {
            GattTablePreparation.READY -> if (advertisingRequested) beginAdvertising(sessionId)
            GattTablePreparation.REGISTERING -> log("外设 GATT 表注册中")
            GattTablePreparation.FAILED -> {
                abortSession("GATT server 初始化失败")
                return false
            }
        }
        log("外设激活中：id=${normalized.id} name=${normalized.deviceName}")
        return true
    }

    fun stop() {
        val deviceAtStop = connectedDevice
        val serverAtStop = gattServer
        running = false
        stopRuntime()
        if (deviceAtStop != null && serverAtStop != null) {
            scheduleDisconnectFallback(serverAtStop, deviceAtStop)
        }
        val definition = activeDefinition
        state = PeripheralState(
            adapterName = readAdapterName(),
            gattTableReady = gattTableReady,
            peripheralId = definition?.id.orEmpty(),
            peripheralName = definition?.name.orEmpty(),
            peripheralVersion = definition?.version.orEmpty(),
        )
        publishState()
        log(
            if (gattTableReady) "外设已停用（GATT 表保留，句柄不变）"
            else "外设已停用（GATT 表尚未就绪）",
        )
    }

    /** Stops the active profile and waits until the current central is disconnected. */
    @SuppressLint("MissingPermission")
    suspend fun stopForProfileRestart(): Boolean {
        val deviceAtStop = connectedDevice
        val serverAtStop = gattServer
        running = false
        stopRuntime()

        if (deviceAtStop != null && serverAtStop != null) {
            onGattEvent(
                gattEvent("disconnected", deviceAtStop)
                    .put("status", BluetoothGatt.GATT_SUCCESS)
                    .put("reason", "profile-restart"),
            )
            if (!disconnectAndWait(serverAtStop, deviceAtStop)) {
                val message = "无法断开当前 central，动态 Profile 未启动"
                log("❌ $message")
                publishStoppedState(message)
                return false
            }
        }

        releaseGattServer()
        publishStoppedState()
        log("外设已停止，并释放旧 GATT server")
        return true
    }

    fun release() {
        stop()
        releaseGattServer()
        activeDefinition = null
        activeProfile = null
        requestedProfileHash = null
        state = PeripheralState(adapterName = readAdapterName())
        publishState()
        log("GATT 表已释放，下次启动将重建属性句柄")
        scope.cancel()
    }

    fun recoverAdapterNameIfPossible() {
        SystemBluetoothName.restorePending(context)
    }

    fun stopBecauseBluetoothDisabled() {
        when {
            running -> abortSession(BluetoothDisabledError.PERIPHERAL_STOPPED)
            gattServer != null || gattTableReady -> {
                releaseGattServer()
                log("蓝牙已关闭，保留的 GATT 表已释放")
                update {
                    it.copy(
                        gattTableReady = false,
                        lastError = BluetoothDisabledError.GATT_TABLE_RELEASED,
                    )
                }
            }
        }
    }

    fun onBluetoothEnabled() {
        val updatedState = state.withoutBluetoothDisabledError()
        if (updatedState == state) return
        state = updatedState
        publishState()
    }

    /** Queues packets supplied by the control client for notification/indication. */
    fun notify(
        characteristicUuid: UUID,
        packets: List<ByteArray>,
        confirm: Boolean,
    ): Boolean {
        if (!running || connectedDevice == null || packets.any { it.isEmpty() }) return false
        if (characteristicSpecs[characteristicUuid] == null) return false
        if (subscriptions[characteristicUuid]?.get() != true) {
            log("忽略通知：$characteristicUuid 尚未被订阅")
            return false
        }
        return enqueueNotification(
            characteristicUuid = characteristicUuid,
            packets = packets,
            confirm = confirm,
            logMessage = "← NOTIFY $characteristicUuid ${packets.sumOf { it.size }}B",
        )
    }

    /** Updates a characteristic value used by subsequent static reads. */
    fun setCharacteristicValue(characteristicUuid: UUID, value: ByteArray): Boolean {
        if (!running || characteristicSpecs[characteristicUuid] == null) return false
        characteristicValues[characteristicUuid] = value.copyOf()
        return true
    }

    @SuppressLint("MissingPermission")
    fun disconnectCurrent(): Boolean {
        val device = connectedDevice ?: return false
        cancelConnection(device)
        return true
    }

    // ---------------- Connection ----------------

    internal fun handleConnected(device: BluetoothDevice, status: Int) {
        val address = deviceAddressOrNull(device) ?: return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            log("❌ central 连接失败：$address status=$status")
            cancelConnection(device)
            return
        }
        if (serviceAddPending || !gattTableReady) {
            log("⚠️ GATT 表尚未就绪，拒绝 bonded central 提前连接：$address")
            cancelConnection(device)
            return
        }
        val current = connectedDevice
        if (current != null && deviceAddressOrNull(current) != address) {
            log("⚠️ 模拟器只支持一个 central，拒绝 $address")
            cancelConnection(device)
            return
        }

        connectedDevice = device
        negotiatedMtu = MIN_ATT_MTU
        subscriptions.values.forEach { it.set(false) }
        notificationsClear()
        clearPreparedWrites()
        val bonded = bondState(device) == BluetoothDevice.BOND_BONDED
        update {
            it.copy(
                connectedAddress = address,
                connectedBonded = bonded,
                subscribedCharacteristics = 0,
                mtu = MIN_ATT_MTU,
                lastError = null,
            )
        }
        log("central 已连接：$address（bonded=$bonded）")
        onGattEvent(
            gattEvent("connected", device).put("bonded", bonded),
        )
        refreshSubscriptionState()
        if (advertisingPolicy.stopOnConnect) {
            log("advertisingPolicy.stopOnConnect=true → 停止广播")
            suspendAdvertising()
        }
    }

    internal fun handleDisconnected(device: BluetoothDevice, status: Int) {
        if (!isCurrentDevice(device)) return
        log("central 已断开：${deviceAddressOrUnknown(device)}（status=$status）")
        onGattEvent(
            gattEvent("disconnected", device).put("status", status),
        )
        connectedDevice = null
        negotiatedMtu = MIN_ATT_MTU
        subscriptions.values.forEach { it.set(false) }
        notificationsClear()
        clearPreparedWrites()
        update {
            it.copy(
                connectedAddress = null,
                connectedBonded = false,
                subscribedCharacteristics = 0,
                mtu = MIN_ATT_MTU,
            )
        }
        refreshSubscriptionState()
        restartAdvertisingAfterDisconnect()
    }

    // ---------------- Advertising ----------------

    /** Start advertising for the currently activated plugin. */
    fun startAdvertising(): Boolean = startAdvertisingRequest()

    /** Stop advertising without deactivating the plugin. */
    fun stopAdvertising(): Boolean = stopAdvertisingRequest()

    fun applyAdvertisingPolicy(policy: AdvertisingPolicySpec): Boolean =
        applyAdvertisingPolicyRequest(policy)

    // ---------------- prepared write ----------------

    internal fun appendPreparedWrite(
        device: BluetoothDevice,
        characteristicUuid: UUID,
        offset: Int,
        value: ByteArray,
    ): Boolean = synchronized(preparedWriteBuffers) {
        val address = deviceAddressOrNull(device) ?: return@synchronized false
        preparedWriteBuffers
            .getOrPut(PreparedWriteKey(address, characteristicUuid), ::PreparedWriteBuffer)
            .append(offset, value)
    }

    internal fun takePreparedWrites(
        device: BluetoothDevice,
        execute: Boolean,
    ): Map<UUID, ByteArray>? = synchronized(preparedWriteBuffers) {
        val address = deviceAddressOrNull(device) ?: return@synchronized null
        val keys = preparedWriteBuffers.keys.filter { it.address == address }
        val values = buildMap {
            keys.forEach { key ->
                val buffer = preparedWriteBuffers.remove(key) ?: return@forEach
                if (execute) {
                    put(key.characteristicUuid, buffer.assemble() ?: return@synchronized null)
                }
            }
        }
        if (execute) values else emptyMap()
    }

    internal fun clearPreparedWrite(device: BluetoothDevice, characteristicUuid: UUID) {
        synchronized(preparedWriteBuffers) {
            val address = deviceAddressOrNull(device) ?: return@synchronized
            preparedWriteBuffers.remove(PreparedWriteKey(address, characteristicUuid))?.clear()
        }
    }

    private fun clearPreparedWrites() {
        synchronized(preparedWriteBuffers) {
            preparedWriteBuffers.values.forEach(PreparedWriteBuffer::clear)
            preparedWriteBuffers.clear()
        }
    }

    // ---------------- Remote state and events ----------------

    internal fun refreshSubscriptionState() {
        val subscriptionCount = subscriptions.values.count { it.get() }
        if (state.subscribedCharacteristics == subscriptionCount) return
        update { it.copy(subscribedCharacteristics = subscriptionCount) }
    }

    internal fun acceptWrite(
        device: BluetoothDevice,
        characteristicUuid: UUID,
        value: ByteArray,
    ): Boolean {
        if (characteristicSpecs[characteristicUuid] == null) return false
        characteristicValues[characteristicUuid] = value.copyOf()
        update { it.copy(framesReceived = it.framesReceived + 1) }
        log("→ WRITE $characteristicUuid ${value.size}B")
        onGattEvent(
            gattEvent("write", device)
                .put("characteristicUuid", characteristicUuid.toString())
                .put("valueHex", value.toHexString()),
        )
        return true
    }

    internal fun sendCharacteristicValue(
        device: BluetoothDevice,
        requestId: Int,
        offset: Int,
        characteristicUuid: UUID,
        value: ByteArray,
    ) {
        if (offset < 0 || offset > value.size) {
            sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset)
            return
        }
        val responseValue = value.copyOfRange(offset, value.size)
        sendResponse(
            device,
            requestId,
            BluetoothGatt.GATT_SUCCESS,
            offset,
            responseValue,
        )
        log("← READ $characteristicUuid offset=$offset ${responseValue.size}B")
        onGattEvent(
            gattEvent("read", device)
                .put("characteristicUuid", characteristicUuid.toString())
                .put("offset", offset)
                .put("valueHex", responseValue.toHexString()),
        )
    }

    internal fun gattEvent(event: String, device: BluetoothDevice): JSONObject =
        JSONObject()
            .put("type", "event")
            .put("event", event)
            .put("device", deviceAddressOrUnknown(device))

    // ---------------- Internal cleanup ----------------

    internal fun abortSession(message: String) {
        running = false
        stopRuntime()
        releaseGattServer()
        log("❌ $message")
        val definition = activeDefinition
        update {
            it.copy(
                running = false,
                advertising = false,
                connectedAddress = null,
                connectedBonded = false,
                subscribedCharacteristics = 0,
                gattTableReady = false,
                mtu = MIN_ATT_MTU,
                lastError = message,
                peripheralId = definition?.id ?: it.peripheralId,
                peripheralName = definition?.name ?: it.peripheralName,
                peripheralVersion = definition?.version ?: it.peripheralVersion,
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopRuntime() {
        activeSessionId = nextSessionId()
        if (!serviceAddPending) {
            serviceRegistrationTimeoutJob?.cancel()
            serviceRegistrationTimeoutJob = null
        }
        advertisingStartTimeoutJob?.cancel()
        advertisingRestartJob?.cancel()
        cancelNotificationTimeout()
        advertisingStartTimeoutJob = null
        advertisingRestartJob = null
        disconnectFallbackJob?.cancel()
        disconnectFallbackJob = null
        advertisingRequested = false
        advertisingExplicitlyRequested = false
        stopAdvertisingInternal()

        connectedDevice?.let(::cancelConnection)
        connectedDevice = null
        subscriptions.values.forEach { it.set(false) }
        negotiatedMtu = MIN_ATT_MTU
        notificationsClear()
        clearPreparedWrites()
        restoreAdapterName()
    }

    @SuppressLint("MissingPermission")
    internal fun releaseGattServer() {
        serviceRegistrationTimeoutJob?.cancel()
        serviceRegistrationTimeoutJob = null
        val old = gattServer
        gattServer = null
        if (old != null) {
            runCatching { old.clearServices() }
                .onFailure { log("❌ clearServices 异常：${it.message}") }
            runCatching { old.close() }
                .onFailure { log("❌ close GATT server 异常：${it.message}") }
        }
        gattTableReady = false
        forceGattTableRebuild = true
        builtProfileHash = null
        pendingProfileHash = null
        serviceAddPending = false
        pendingServices.clear()
        characteristicSpecs = emptyMap()
        descriptorSpecs = emptyMap()
        characteristicObjects.clear()
        characteristicValues.clear()
        descriptorValues.clear()
        subscriptions.clear()
        clearPreparedWrites()
        notificationsClear()
    }

    @SuppressLint("MissingPermission")
    internal fun cancelConnection(device: BluetoothDevice) {
        val current = currentGattServerDevice(device)
        runCatching { gattServer?.cancelConnection(current) }
            .onFailure { log("❌ cancelConnection 异常：${it.message}") }
    }

    @SuppressLint("MissingPermission")
    private fun currentGattServerDevice(device: BluetoothDevice): BluetoothDevice =
        runCatching {
            val gattServer = manager?.getConnectedDevices(BluetoothProfile.GATT_SERVER).orEmpty()
            val gattClient = manager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty()
            (gattServer + gattClient).firstOrNull { it.address == device.address }
        }.getOrNull() ?: device

    @SuppressLint("MissingPermission")
    private fun hasConnectedGattServerClients(): Boolean =
        runCatching {
            manager?.getConnectedDevices(BluetoothProfile.GATT_SERVER).orEmpty().isNotEmpty() ||
                manager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty().isNotEmpty()
        }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun isGattServerConnected(device: BluetoothDevice): Boolean =
        runCatching {
            manager?.getConnectedDevices(BluetoothProfile.GATT_SERVER)
                .orEmpty()
                .any { it.address == device.address } ||
                manager?.getConnectedDevices(BluetoothProfile.GATT)
                    .orEmpty()
                    .any { it.address == device.address }
        }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun scheduleDisconnectFallback(
        server: BluetoothGattServer,
        device: BluetoothDevice,
    ) {
        disconnectFallbackJob?.cancel()
        disconnectFallbackJob = scope.launch {
            delay(DISCONNECT_RETRY_DELAY_MS)
            if (gattServer !== server) return@launch
            log("重试断开 central：${deviceAddressOrUnknown(device)}")
            runCatching { server.cancelConnection(currentGattServerDevice(device)) }

            delay(DISCONNECT_RELEASE_DELAY_MS)
            if (gattServer !== server) return@launch
            val stillConnected = isGattServerConnected(device)
            if (stillConnected) {
                log("cancelConnection 未生效，释放 GATT server")
            } else {
                log("central 状态已清除，释放 GATT server 确保链路关闭")
            }
            releaseGattServer()
            update { it.copy(gattTableReady = false) }
            if (stillConnected) {
                for (waitMs in POST_RELEASE_CONNECTION_CHECKS_MS) {
                    delay(waitMs)
                    val connected = isGattServerConnected(device)
                    if (!connected) break
                }
            }
            disconnectFallbackJob = null
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun disconnectAndWait(
        server: BluetoothGattServer,
        device: BluetoothDevice,
    ): Boolean {
        cancelConnection(device)
        delay(DISCONNECT_RETRY_DELAY_MS)
        if (gattServer === server) cancelConnection(device)
        delay(DISCONNECT_RELEASE_DELAY_MS)

        if (isGattServerConnected(device) && gattServer === server) {
            log("cancelConnection 未生效，释放 GATT server 以关闭连接")
            releaseGattServer()
        }
        for (waitMs in POST_RELEASE_CONNECTION_CHECKS_MS) {
            if (!isGattServerConnected(device)) return true
            delay(waitMs)
        }
        return !isGattServerConnected(device)
    }

    private fun publishStoppedState(lastError: String? = null) {
        val definition = activeDefinition
        state = PeripheralState(
            adapterName = readAdapterName(),
            gattTableReady = gattTableReady,
            peripheralId = definition?.id.orEmpty(),
            peripheralName = definition?.name.orEmpty(),
            peripheralVersion = definition?.version.orEmpty(),
            lastError = lastError,
        )
        publishState()
    }

    @SuppressLint("MissingPermission")
    internal fun sendResponse(
        device: BluetoothDevice,
        requestId: Int,
        status: Int,
        offset: Int,
        value: ByteArray? = null,
    ) {
        val server = gattServer
        runCatching { server?.sendResponse(device, requestId, status, offset, value) }
            .onFailure { error ->
                log("❌ sendResponse 失败 requestId=$requestId: ${error.message}")
            }
    }

    private fun applyAdapterName(name: String): Boolean {
        val applied = SystemBluetoothName.applyTemporary(context, name)
        if (!applied) log("⚠️ 无法安全地临时修改系统蓝牙名称")
        return applied
    }

    private fun restoreAdapterName() {
        SystemBluetoothName.restorePending(context)
    }

    private fun readAdapterName(): String? = SystemBluetoothName.current(context)

    @SuppressLint("MissingPermission")
    private fun bondState(device: BluetoothDevice): Int =
        runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)

    internal fun isCurrentDevice(device: BluetoothDevice): Boolean {
        val deviceAddress = deviceAddressOrNull(device) ?: return false
        val connectedAddress = connectedDevice?.let(::deviceAddressOrNull) ?: return false
        return deviceAddress == connectedAddress
    }

    private fun deviceAddressOrNull(device: BluetoothDevice): String? =
        runCatching { device.address }.getOrNull()

    internal fun deviceAddressOrUnknown(device: BluetoothDevice): String =
        deviceAddressOrNull(device) ?: "unknown"

    internal fun isActiveSession(sessionId: Long): Boolean =
        running && sessionId == activeSessionId

    internal fun isCurrentGattServer(serverGeneration: Long): Boolean =
        gattServer != null && serverGeneration == gattServerGeneration

    internal fun isActiveGattRequest(serverGeneration: Long): Boolean =
        running && gattTableReady && isCurrentGattServer(serverGeneration)

    private fun nextSessionId(): Long {
        sessionIdSequence += 1
        return sessionIdSequence
    }

    internal fun nextGattServerGeneration(): Long {
        gattServerGenerationSequence += 1
        return gattServerGenerationSequence
    }

    internal fun update(transform: (PeripheralState) -> PeripheralState) {
        state = transform(state)
        publishState()
    }

    private fun publishState() {
        onState(state)
    }

    internal fun reportError(message: String) {
        log("❌ $message")
        update { it.copy(lastError = message) }
    }

    internal fun log(message: String) {
        Log.i(TAG, message)
        onLog(message)
    }

    internal data class DescriptorKey(
        val characteristicUuid: UUID,
        val descriptorUuid: UUID,
    )

    internal data class PreparedWriteKey(
        val address: String,
        val characteristicUuid: UUID,
    )

    internal enum class GattTablePreparation {
        READY,
        REGISTERING,
        FAILED,
    }

    internal companion object {
        const val TAG = "BlePeripheral"
        const val MIN_ATT_MTU = 23
        const val CCCD_LENGTH = 2
        const val CCCD_NOTIFY_BIT = 0x01
        const val CCCD_INDICATE_BIT = 0x02
        const val CCCD_ENABLE_MASK = CCCD_NOTIFY_BIT or CCCD_INDICATE_BIT
        const val SERVICE_REGISTRATION_TIMEOUT_MS = 5_000L
        const val DISCONNECT_RETRY_DELAY_MS = 400L
        const val DISCONNECT_RELEASE_DELAY_MS = 700L
        val POST_RELEASE_CONNECTION_CHECKS_MS = longArrayOf(250L, 500L, 1_000L, 2_000L)
        const val ADVERTISING_START_TIMEOUT_MS = 5_000L
        const val POST_REGISTRATION_ADVERTISING_DELAY_MS = 500L
        const val ADVERTISING_RESTART_DELAY_MS = 500L
        const val NOTIFICATION_ACK_TIMEOUT_MS = 5_000L
        const val MAX_QUEUED_NOTIFICATION_PACKETS = 256
        const val NOTIFY_OR_INDICATE_MASK = BluetoothGattCharacteristic.PROPERTY_NOTIFY or
            BluetoothGattCharacteristic.PROPERTY_INDICATE
    }
}
