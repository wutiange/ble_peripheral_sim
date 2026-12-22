package com.bleperipheral.sim

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import com.bleperipheral.sim.core.BlePermissions
import com.bleperipheral.sim.core.PeripheralState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Activity、前台 Service 和 BLE 层之间共享的运行状态。 */
object BlePeripheralRuntime {

    private const val LOG_TAG = "BleSimulator"

    private val _state = MutableStateFlow(PeripheralState())
    val state: StateFlow<PeripheralState> = _state.asStateFlow()

    fun ensureControlService(context: Context) {
        if (!BlePermissions.hasRequiredPermissions(context)) return
        runCatching {
            ContextCompat.startForegroundService(context, BlePeripheralService.ensureControlIntent(context))
        }.onFailure { error ->
            val message = "调用 BLE 服务失败：${error.message ?: error.javaClass.simpleName}"
            Log.w(LOG_TAG, message, error)
            _state.update { it.copy(lastError = message) }
        }
    }

    fun addLog(message: String) {
        Log.d(LOG_TAG, message)
    }

    internal fun publishState(state: PeripheralState) {
        _state.value = state
    }

    internal fun currentState(): PeripheralState = _state.value
}
