package com.andrerinas.openheadunit.obd.protocol.transport

import android.content.Context
import android.os.Build
import com.andrerinas.openheadunit.obd.ObdError
import com.andrerinas.openheadunit.obd.ObdError.Code
import com.andrerinas.openheadunit.obd.ObdTransport
import com.andrerinas.openheadunit.obd.TransportResult

/**
 * Pure constructors for [ObdTransport] implementations. No validation happens here; address and
 * permission problems surface as [ObdError] from `connect()`.
 *
 * Below Android 5.0 the BLE transport is never constructed: the caller gets a stub whose
 * `connect()` reports BLE_UNAVAILABLE. That keeps every `android.bluetooth` class out of the
 * pre-Lollipop code path (minSdk is 16, and the GATT API is not present on all of those releases).
 */
object ObdTransportFactory {

    fun createBle(context: Context, address: String): ObdTransport {
        // Early return, not a ternary: both branches returning different types would make the
        // verifier merge them, which can load BleObdTransport even on API 16-17.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return UnavailableBleTransport()
        return BleObdTransport(context, address)
    }

    fun createTcp(host: String, port: Int = TcpObdTransport.DEFAULT_PORT): ObdTransport = TcpObdTransport(host, port)
}

/** Stand-in BLE transport for devices without GATT support. Never touches `android.bluetooth`. */
private class UnavailableBleTransport : ObdTransport {

    private val unavailable = ObdError(
        Code.BLE_UNAVAILABLE,
        "BLE requires Android 5.0+",
        "Use a WiFi ELM327 adapter instead",
    )

    override val kind: ObdTransport.Kind = ObdTransport.Kind.BLE

    override val isConnected: Boolean = false

    override fun connect(): ObdError? = unavailable

    override fun disconnect() {
        // Nothing is ever connected.
    }

    override fun send(command: String): TransportResult = TransportResult.Err(unavailable)

    override fun release() {
        // Nothing to release.
    }
}
