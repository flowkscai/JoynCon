package com.eastonseidel.joyncon.service

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.view.InputDevice
import com.eastonseidel.joyncon.joycon.JoyConIds
import com.eastonseidel.joyncon.model.JoyConRole
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class NativeConnectionState(val leftSeen: Boolean = false, val rightSeen: Boolean = false)

data class JoyConDeviceInfo(
    val name: String = "",
    val vendorId: Int = 0,
    val productId: Int = 0,
    val batteryPercent: Int? = null,
    val batteryStatus: Int = 0,
)

data class JoyConDeviceDetails(
    val left: JoyConDeviceInfo? = null,
    val right: JoyConDeviceInfo? = null,
)

/**
 * Zero-permission, InputManager-only connection signal. Watches Android's InputDeviceListener for
 * the whole process lifetime (from [init]), so the UI reflects Joy-Cons connecting/disconnecting
 * even before [MergeForegroundService] is started; the service reacts to [state] rather than
 * listening itself.
 */
object ConnectionState {
    private val _state = MutableStateFlow(NativeConnectionState())
    val state: StateFlow<NativeConnectionState> = _state

    private val _deviceDetails = MutableStateFlow(JoyConDeviceDetails())
    val deviceDetails: StateFlow<JoyConDeviceDetails> = _deviceDetails

    private lateinit var inputManager: InputManager

    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = rescan()
        override fun onInputDeviceRemoved(deviceId: Int) = rescan()
        override fun onInputDeviceChanged(deviceId: Int) = rescan()
    }

    fun init(context: Context) {
        if (::inputManager.isInitialized) return
        inputManager = context.applicationContext.getSystemService(Context.INPUT_SERVICE) as InputManager
        inputManager.registerInputDeviceListener(deviceListener, null)
        rescan()
    }

    fun rescan() {
        if (!::inputManager.isInitialized) return
        var left = false
        var right = false
        var leftInfo: JoyConDeviceInfo? = null
        var leftIsGamepad = false
        var rightInfo: JoyConDeviceInfo? = null
        var rightIsGamepad = false

        for (id in inputManager.inputDeviceIds) {
            val device = inputManager.getInputDevice(id) ?: continue
            if (device.vendorId != JoyConIds.VENDOR_NINTENDO) continue
            val role = JoyConIds.roleFor(device.productId) ?: continue
            val isGamepad = (device.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            val info = readDeviceInfo(device)

            when (role) {
                JoyConRole.LEFT -> {
                    left = true
                    leftInfo = mergeDeviceInfo(leftInfo, leftIsGamepad, info, isGamepad)
                    leftIsGamepad = leftIsGamepad || isGamepad
                }
                JoyConRole.RIGHT -> {
                    right = true
                    rightInfo = mergeDeviceInfo(rightInfo, rightIsGamepad, info, isGamepad)
                    rightIsGamepad = rightIsGamepad || isGamepad
                }
            }
        }
        _state.value = NativeConnectionState(left, right)
        _deviceDetails.value = JoyConDeviceDetails(leftInfo, rightInfo)
    }

    private fun mergeDeviceInfo(
        existing: JoyConDeviceInfo?,
        existingIsGamepad: Boolean,
        candidate: JoyConDeviceInfo,
        candidateIsGamepad: Boolean,
    ): JoyConDeviceInfo {
        if (existing == null) return candidate
        val preferCandidate = candidateIsGamepad && !existingIsGamepad
        val primary = if (preferCandidate) candidate else existing
        val fallback = if (preferCandidate) existing else candidate
        return if (primary.batteryPercent != null) {
            primary
        } else {
            primary.copy(
                batteryPercent = fallback.batteryPercent,
                batteryStatus = fallback.batteryStatus,
            )
        }
    }

    private fun readDeviceInfo(device: InputDevice): JoyConDeviceInfo {
        var batteryPercent: Int? = null
        var batteryStatus = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val battery = device.batteryState
                if (battery.isPresent && battery.capacity >= 0f) {
                    batteryPercent = (battery.capacity * 100f).roundToInt().coerceIn(0, 100)
                    batteryStatus = battery.status
                }
            }
        }
        return JoyConDeviceInfo(
            name = device.name.orEmpty(),
            vendorId = device.vendorId,
            productId = device.productId,
            batteryPercent = batteryPercent,
            batteryStatus = batteryStatus,
        )
    }
}
