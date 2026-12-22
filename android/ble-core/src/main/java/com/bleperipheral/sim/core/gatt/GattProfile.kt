package com.bleperipheral.sim.core.gatt

import java.util.UUID

/** Descriptor definition received from the control client. */
data class GattDescriptorSpec(
    val uuid: UUID,
    val permissions: Int,
    val initialValue: ByteArray = ByteArray(0),
)

/** Characteristic definition received from the control client. */
data class GattCharacteristicSpec(
    val uuid: UUID,
    val properties: Int,
    val permissions: Int,
    val descriptors: List<GattDescriptorSpec> = emptyList(),
    val initialValue: ByteArray? = null,
)

/** Service definition received from the control client. */
data class GattServiceSpec(
    val uuid: UUID,
    val type: Int,
    val characteristics: List<GattCharacteristicSpec>,
)

/** Advertisement definition received from the control client. */
data class AdvertisementSpec(
    val serviceUuids: List<UUID> = emptyList(),
    val manufacturerId: Int? = null,
    val manufacturerData: ByteArray = ByteArray(0),
)

/** Complete GATT profile executed by the Android peripheral shell. */
data class GattProfileSpec(
    val services: List<GattServiceSpec>,
    val advertisement: AdvertisementSpec,
)
