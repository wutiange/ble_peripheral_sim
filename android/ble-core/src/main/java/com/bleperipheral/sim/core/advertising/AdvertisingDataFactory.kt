package com.bleperipheral.sim.core.advertising

import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import com.bleperipheral.sim.core.AdvertisingPolicySpec
import com.bleperipheral.sim.core.gatt.GattProfileSpec
import android.os.ParcelUuid

/** Builds Android advertising objects from the transport-neutral profile model. */
internal object AdvertisingDataFactory {

    fun settings(policy: AdvertisingPolicySpec): AdvertiseSettings {
        val mode = when (policy.mode) {
            "lowPower" -> AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
            "lowLatency" -> AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
            else -> AdvertiseSettings.ADVERTISE_MODE_BALANCED
        }
        val txPower = when (policy.txPower) {
            "ultraLow" -> AdvertiseSettings.ADVERTISE_TX_POWER_ULTRA_LOW
            "low" -> AdvertiseSettings.ADVERTISE_TX_POWER_LOW
            "medium" -> AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
            else -> AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
        }
        return AdvertiseSettings.Builder()
            .setAdvertiseMode(mode)
            .setTxPowerLevel(txPower)
            .setConnectable(policy.connectable)
            .setTimeout(policy.timeoutMs)
            .build()
    }

    fun data(profile: GattProfileSpec): AdvertiseData {
        val builder = AdvertiseData.Builder().setIncludeDeviceName(false)
        profile.advertisement.serviceUuids.forEach { builder.addServiceUuid(ParcelUuid(it)) }
        val manufacturerId = profile.advertisement.manufacturerId
        val manufacturerData = profile.advertisement.manufacturerData
        if (manufacturerId != null && manufacturerData.isNotEmpty()) {
            builder.addManufacturerData(manufacturerId, manufacturerData)
        }
        return builder.build()
    }

    fun scanResponse(): AdvertiseData = AdvertiseData.Builder()
        .setIncludeDeviceName(true)
        .build()

    fun failureReason(errorCode: Int): String = when (errorCode) {
        AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> "广播数据超 31 字节"
        AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "广播实例过多"
        AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "广播已启动"
        AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR -> "内部错误"
        AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "机型不支持外设广播"
        else -> "未知错误($errorCode)"
    }
}
