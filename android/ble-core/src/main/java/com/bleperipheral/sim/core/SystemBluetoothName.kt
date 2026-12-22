package com.bleperipheral.sim.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.core.content.edit

/** 临时修改系统蓝牙名称，并持久化恢复信息以覆盖进程被强杀的情况。 */
object SystemBluetoothName {

    private const val PREFERENCES_NAME = "bluetooth_adapter_name"
    private const val KEY_ORIGINAL_NAME = "original_name"
    private const val KEY_TEMPORARY_NAME = "temporary_name"

    @SuppressLint("MissingPermission")
    fun current(context: Context): String? {
        if (!BlePermissions.hasRequiredPermissions(context)) return null
        return runCatching { adapter(context)?.name }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    fun applyTemporary(context: Context, temporaryName: String): Boolean {
        if (!BlePermissions.hasRequiredPermissions(context)) return false
        if (!restorePending(context)) return false

        val bluetoothAdapter = adapter(context) ?: return false
        val currentName = runCatching { bluetoothAdapter.name }.getOrNull() ?: return false
        if (currentName == temporaryName) return true
        if (currentName.isBlank()) return false

        val persisted = preferences(context).edit()
            .putString(KEY_ORIGINAL_NAME, currentName)
            .putString(KEY_TEMPORARY_NAME, temporaryName)
            .commit()
        if (!persisted) return false

        val changed = runCatching {
            @Suppress("DEPRECATION")
            bluetoothAdapter.name = temporaryName
        }.isSuccess
        if (!changed) clearPending(context)
        return changed
    }

    @SuppressLint("MissingPermission")
    fun restorePending(context: Context): Boolean {
        if (!BlePermissions.hasRequiredPermissions(context)) return false
        val preferences = preferences(context)
        val originalName = preferences.getString(KEY_ORIGINAL_NAME, null)
        val temporaryName = preferences.getString(KEY_TEMPORARY_NAME, null)
        if (originalName.isNullOrBlank() || temporaryName.isNullOrBlank()) {
            clearPending(context)
            return true
        }

        val bluetoothAdapter = adapter(context) ?: return false
        val currentName = runCatching { bluetoothAdapter.name }.getOrNull() ?: return false
        if (currentName != temporaryName) {
            // 用户或系统已经改了名称，不再用旧值覆盖。
            clearPending(context)
            return true
        }

        val restored = runCatching {
            @Suppress("DEPRECATION")
            bluetoothAdapter.name = originalName
        }.isSuccess
        if (restored) clearPending(context)
        return restored
    }

    private fun adapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    private fun clearPending(context: Context) {
        preferences(context).edit(commit = true) {
            remove(KEY_ORIGINAL_NAME)
            remove(KEY_TEMPORARY_NAME)
        }
    }
}
