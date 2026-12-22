package com.bleperipheral.sim.core.gatt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.advertising.beginAdvertising
import com.bleperipheral.sim.core.BlePeripheralServer.GattTablePreparation
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.NOTIFY_OR_INDICATE_MASK
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.POST_REGISTRATION_ADVERTISING_DELAY_MS
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.SERVICE_REGISTRATION_TIMEOUT_MS
import com.bleperipheral.sim.core.BlePeripheralServer.DescriptorKey
import com.bleperipheral.sim.core.GattTablePolicy
import com.bleperipheral.sim.core.gatt.GattProfileSpec
import com.bleperipheral.sim.core.gatt.GattServiceSpec
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun BlePeripheralServer.prepareGattTable(): GattTablePreparation {
    val bluetoothManager = manager ?: return GattTablePreparation.FAILED
    val profile = activeProfile ?: return GattTablePreparation.FAILED
    val hash = requestedProfileHash ?: return GattTablePreparation.FAILED
    val server = gattServer
    val servicesPresent = server != null && profile.services.all { spec ->
        server.getService(spec.uuid) != null
    }
    val canReuse = GattTablePolicy.shouldReuse(
        serverAvailable = server != null,
        tableReady = gattTableReady,
        registrationPending = serviceAddPending,
        forceRebuild = forceGattTableRebuild,
        builtProfileHash = builtProfileHash,
        requestedProfileHash = hash,
        servicesPresent = servicesPresent,
    )
    if (canReuse) {
        indexRegisteredCharacteristics(server!!, profile)
        log("复用现有外设 GATT 表 version=$tableVersion，属性句柄保持不变")
        return GattTablePreparation.READY
    }

    if (serviceAddPending) {
        if (pendingProfileHash == hash) {
            log("外设 GATT 表仍在注册，沿用当前注册流程")
            return GattTablePreparation.REGISTERING
        }
        releaseGattServer()
    }

    val targetServer = gattServer ?: openGattServer(bluetoothManager)
        ?: return GattTablePreparation.FAILED
    return if (rebuildGattTable(targetServer, profile, hash)) {
        GattTablePreparation.REGISTERING
    } else {
        GattTablePreparation.FAILED
    }
}

@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.openGattServer(bluetoothManager: BluetoothManager): BluetoothGattServer? {
    val generation = nextGattServerGeneration()
    val server = bluetoothManager.openGattServer(context, createGattServerCallback(generation))
    if (server == null) {
        return null
    }
    gattServer = server
    gattServerGeneration = generation
    forceGattTableRebuild = true
    return server
}

@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.rebuildGattTable(
    server: BluetoothGattServer,
    profile: GattProfileSpec,
    profileHash: String,
): Boolean {
    gattTableReady = false
    builtProfileHash = null
    pendingProfileHash = profileHash
    forceGattTableRebuild = true
    serviceAddPending = true
    pendingServices.clear()
    characteristicObjects.clear()

    val oldServices = server.services.toList()
    for (service in oldServices) {
        if (!server.removeService(service)) {
            serviceAddPending = false
            return false
        }
    }

    val newServices = profile.services.map { buildAndroidService(it) }
    pendingServices.addAll(newServices)
    update { it.copy(gattTableReady = false) }
    log(
        "外设 GATT 表重建 nextVersion=${tableVersion + 1} " +
            "services=${profile.services.joinToString { it.uuid.toString() }}",
    )
    if (!addNextPendingService(server)) {
        serviceAddPending = false
        return false
    }
    scheduleServiceRegistrationTimeout()
    return true
}

@Suppress("DEPRECATION")
internal fun BlePeripheralServer.buildAndroidService(spec: GattServiceSpec): BluetoothGattService {
    val service = BluetoothGattService(spec.uuid, spec.type)
    spec.characteristics.forEach { characteristicSpec ->
        val characteristic = BluetoothGattCharacteristic(
            characteristicSpec.uuid,
            characteristicSpec.properties,
            characteristicSpec.permissions,
        )
        characteristicSpec.descriptors.forEach { descriptorSpec ->
            val descriptor = BluetoothGattDescriptor(
                descriptorSpec.uuid,
                descriptorSpec.permissions,
            )
            descriptor.value = descriptorSpec.initialValue.copyOf()
            characteristic.addDescriptor(descriptor)
        }
        service.addCharacteristic(characteristic)
        characteristicObjects[characteristicSpec.uuid] = characteristic
    }
    return service
}

@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.addNextPendingService(server: BluetoothGattServer): Boolean {
    val service = pendingServices.pollFirst() ?: return false
    val accepted = runCatching { server.addService(service) }
        .onFailure { error -> log("❌ addService ${service.uuid} 异常：${error.message}") }
        .getOrDefault(false)
    return accepted
}

internal fun BlePeripheralServer.scheduleServiceRegistrationTimeout() {
    serviceRegistrationTimeoutJob?.cancel()
    val serverGeneration = gattServerGeneration
    serviceRegistrationTimeoutJob = scope.launch {
        delay(SERVICE_REGISTRATION_TIMEOUT_MS)
        if (isCurrentGattServer(serverGeneration) && serviceAddPending) {
            abortSession("外设 GATT 服务注册超时")
        }
    }
}

@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.completeGattTableRegistration(server: BluetoothGattServer, serverGeneration: Long) {
    if (!isCurrentGattServer(serverGeneration)) return
    serviceAddPending = false
    serviceRegistrationTimeoutJob?.cancel()
    serviceRegistrationTimeoutJob = null

    val profile = activeProfile ?: run {
        abortSession("外设 Profile 丢失")
        return
    }
    if (profile.services.any { server.getService(it.uuid) == null }) {
        forceGattTableRebuild = true
        abortSession("外设 GATT 表自检失败")
        return
    }
    indexRegisteredCharacteristics(server, profile)
    gattTableReady = true
    builtProfileHash = pendingProfileHash
    forceGattTableRebuild = false
    tableVersion += 1
    update { it.copy(gattTableReady = true) }
    log("外设 GATT 表就绪 version=$tableVersion")
    refreshSubscriptionState()
    if (running && advertisingRequested) scheduleAdvertisingAfterRegistration(activeSessionId)
}

internal fun BlePeripheralServer.scheduleAdvertisingAfterRegistration(sessionId: Long) {
    advertisingRestartJob?.cancel()
    advertisingRestartJob = scope.launch {
        delay(POST_REGISTRATION_ADVERTISING_DELAY_MS)
        if (isActiveSession(sessionId) &&
            gattTableReady &&
            connectedDevice == null
        ) {
            log("GATT 表已稳定，开始广播")
            beginAdvertising(sessionId)
        }
    }
}

internal fun BlePeripheralServer.indexProfile(profile: GattProfileSpec) {
    characteristicSpecs = profile.services
        .flatMap { it.characteristics }
        .associateBy { it.uuid }
    descriptorSpecs = buildMap {
        profile.services.forEach { service ->
            service.characteristics.forEach { characteristic ->
                characteristic.descriptors.forEach { descriptor ->
                    put(DescriptorKey(characteristic.uuid, descriptor.uuid), descriptor)
                }
            }
        }
    }
    descriptorValues.clear()
    descriptorSpecs.forEach { (key, descriptor) ->
        if (descriptor.initialValue.isNotEmpty()) {
            descriptorValues[key] = descriptor.initialValue.copyOf()
        }
    }
    characteristicValues.clear()
    profile.services
        .flatMap { it.characteristics }
        .forEach { characteristic ->
            characteristic.initialValue?.let {
                characteristicValues[characteristic.uuid] = it.copyOf()
            }
        }
    subscriptions.clear()
    profile.services
        .flatMap { it.characteristics }
        .filter { it.properties and NOTIFY_OR_INDICATE_MASK != 0 }
        .forEach { subscriptions[it.uuid] = AtomicBoolean(false) }
    characteristicObjects.clear()
}

@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.indexRegisteredCharacteristics(server: BluetoothGattServer, profile: GattProfileSpec) {
    characteristicObjects.clear()
    profile.services.forEach { serviceSpec ->
        val service = server.getService(serviceSpec.uuid) ?: return
        serviceSpec.characteristics.forEach { characteristicSpec ->
            service.getCharacteristic(characteristicSpec.uuid)?.let { characteristic ->
                characteristicObjects[characteristicSpec.uuid] = characteristic
            }
        }
    }
    subscriptions.values.forEach { it.set(false) }
}

