package com.bleperipheral.sim.core

import com.bleperipheral.sim.core.gatt.AdvertisementSpec
import com.bleperipheral.sim.core.gatt.GattCharacteristicSpec
import com.bleperipheral.sim.core.gatt.GattDescriptorSpec
import com.bleperipheral.sim.core.gatt.GattProfileSpec
import com.bleperipheral.sim.core.gatt.GattServiceSpec
import com.bleperipheral.sim.core.gatt.GattUuids
import java.util.UUID

object TestProfiles {
    val SERVICE_UUID: UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef0")
    val READ_UUID: UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef1")
    val WRITE_UUID: UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef2")
    val NOTIFY_UUID: UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef3")

    fun profile(): GattProfileSpec = GattProfileSpec(
        services = listOf(
            GattServiceSpec(
                uuid = SERVICE_UUID,
                type = 0,
                characteristics = listOf(
                    GattCharacteristicSpec(
                        uuid = READ_UUID,
                        properties = 0x02,
                        permissions = 0x01,
                        initialValue = "hello".toByteArray(),
                    ),
                    GattCharacteristicSpec(
                        uuid = WRITE_UUID,
                        properties = 0x08 or 0x04,
                        permissions = 0x10,
                    ),
                    GattCharacteristicSpec(
                        uuid = NOTIFY_UUID,
                        properties = 0x10,
                        permissions = 0x01,
                        descriptors = listOf(
                            GattDescriptorSpec(
                                uuid = GattUuids.CCCD,
                                permissions = 0x01 or 0x10,
                                initialValue = byteArrayOf(0, 0),
                            ),
                        ),
                    ),
                ),
            ),
        ),
        advertisement = AdvertisementSpec(
            serviceUuids = listOf(SERVICE_UUID),
            manufacturerId = 0x1234,
            manufacturerData = byteArrayOf(1, 2, 3),
        ),
    )

    fun definition(
        id: String = "test.peripheral",
        deviceName: String = "TestPeripheral",
        profile: GattProfileSpec = profile(),
    ): RemotePeripheralDefinition = RemotePeripheralDefinition(
        id = id,
        name = "Test Peripheral",
        version = "1.0.0",
        deviceName = deviceName,
        stopAdvertisingOnConnect = false,
        advertisingPolicy = AdvertisingPolicySpec(),
        profile = profile,
    )
}
