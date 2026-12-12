package com.andrerinas.openheadunit.obd.protocol.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.andrerinas.openheadunit.obd.ObdError
import com.andrerinas.openheadunit.obd.ObdError.Code
import com.andrerinas.openheadunit.obd.ObdTransport
import com.andrerinas.openheadunit.obd.TransportResult
import androidx.annotation.RequiresApi
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private const val BLUETOOTH_CONNECT_PERMISSION = "android.permission.BLUETOOTH_CONNECT"
private const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"
private const val CONNECT_TIMEOUT_MS = 10_000L
private const val SERVICE_TIMEOUT_MS = 10_000L
private const val WRITE_ACK_TIMEOUT_MS = 1_000L
private const val RESPONSE_TIMEOUT_MS = 2_000L
private const val READ_SLICE_MS = 100L
private const val NANOS_PER_MS = 1_000_000L
private const val MAX_WRITE_CHUNK = 20

/** Expands a 16-bit Bluetooth SIG short UUID into its full 128-bit form. */
private fun shortUuid(id: Int): UUID =
    UUID.fromString(String.format("%08X-0000-1000-8000-00805F9B34FB", id))

/** GATT layout of one ELM327 BLE clone family: service, write characteristic, notify/read candidates. */
private class Profile(val service: UUID, val write: UUID, val notify: List<UUID>)

private val PROFILES: List<Profile> = listOf(
    // Primary: service FF00, write FF02, notify (preferred) or read on FF02 / FF01.
    Profile(shortUuid(0xFF00), shortUuid(0xFF02), listOf(shortUuid(0xFF02), shortUuid(0xFF01))),
    // Fallback for common clone layout: service FFF0, write FFF2, notify/read FFF1 / FFF2.
    Profile(shortUuid(0xFFF0), shortUuid(0xFFF2), listOf(shortUuid(0xFFF1), shortUuid(0xFFF2))),
)

/** A resolved, connected GATT channel. [usesNotify] false means we poll by reading [source]. */
@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
private class GattLink(
    val write: BluetoothGattCharacteristic,
    val source: BluetoothGattCharacteristic,
    val usesNotify: Boolean,
) {
    val writeType: Int
        get() = if ((write.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
}

/**
 * Classic ELM327 over Bluetooth Low Energy (GATT).
 *
 * Threading: [connect] and [send] block (connect up to ~20 s, send up to ~2 s). Call them from the
 * poll worker, never the main thread. GATT callbacks arrive on a Binder thread and are handed to
 * blocking callers through two queues: [opResults] for sequential GATT ops (connect, service
 * discovery, descriptor and write acks), and [incoming] for response payload fragments.
 *
 * Android API guards: connect requires SDK 21+; `BLUETOOTH_CONNECT` is checked on SDK 31+; the
 * byte-array GATT overloads (SDK 33+) are used on 33+ and the deprecated `value` setters below it.
 */
@SuppressLint("MissingPermission")
@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
class BleObdTransport(
    context: Context,
    private val address: String,
) : ObdTransport {

    private val appContext: Context = context.applicationContext ?: context
    private val connectLock = Any()

    /** Outcome of the current sequential GATT op (true = success). Drained before each op. */
    private val opResults = LinkedBlockingQueue<Boolean>()

    /** Response fragments from notifications or reads. Drained before each command. */
    private val incoming = LinkedBlockingQueue<ByteArray>()

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var link: GattLink? = null

    @Volatile
    private var linkUp = false

    @Volatile
    private var released = false

    private var stateReceiver: BroadcastReceiver? = null

    override val kind: ObdTransport.Kind
        get() = ObdTransport.Kind.BLE

    override val isConnected: Boolean
        get() = linkUp

    override fun connect(): ObdError? {
        synchronized(connectLock) {
            if (released) {
                return ObdError(Code.TRANSPORT_CLOSED, "Bluetooth link was released", "Restart the OBD service")
            }
            return try {
                connectLocked()
            } catch (e: SecurityException) {
                closeGatt()
                ObdError(Code.PERMISSION_DENIED, "Bluetooth permission was revoked", "Grant nearby devices permission and retry")
            } catch (e: Exception) {
                closeGatt()
                ObdError(Code.CONNECTION_LOST, "Bluetooth connection to the ELM327 failed", "Retrying automatically")
            }
        }
    }

    private fun connectLocked(): ObdError? {
        if (Build.VERSION.SDK_INT < 21) {
            return ObdError(Code.BLE_UNAVAILABLE, "BLE requires Android 5.0+", "Use a WiFi ELM327 adapter instead")
        }
        if (Build.VERSION.SDK_INT >= 31 &&
            appContext.checkPermission(BLUETOOTH_CONNECT_PERMISSION, Process.myPid(), Process.myUid()) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return ObdError(Code.PERMISSION_DENIED, "Bluetooth connect permission is not granted", "Grant nearby devices permission and retry")
        }
        val adapter = bluetoothAdapter()
            ?: return ObdError(Code.BLE_UNAVAILABLE, "This device has no Bluetooth adapter", "Use a WiFi ELM327 adapter instead")
        if (adapter.state != BluetoothAdapter.STATE_ON) {
            return ObdError(Code.BLE_UNAVAILABLE, "Bluetooth is off", "Enable Bluetooth and retry")
        }
        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            return ObdError(Code.ADAPTER_NOT_FOUND, "Invalid Bluetooth address $address", "Select the ELM327 adapter again in settings")
        }

        closeGatt()
        opResults.clear()
        incoming.clear()
        registerStateReceiver()

        val connection = connectGatt(device)
            ?: return ObdError(Code.CONNECTION_LOST, "Could not start the Bluetooth connection to the ELM327", "Retrying automatically")
        gatt = connection

        if (opResults.poll(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS) != true) {
            closeGatt()
            return ObdError(Code.CONNECTION_LOST, "Could not connect to the ELM327 over Bluetooth", "Retrying automatically. Check the adapter is plugged in and in range")
        }

        opResults.clear()
        if (!connection.discoverServices() || opResults.poll(SERVICE_TIMEOUT_MS, TimeUnit.MILLISECONDS) != true) {
            closeGatt()
            return ObdError(Code.CONNECTION_LOST, "Could not read the ELM327 services over Bluetooth", "Retrying automatically")
        }

        val resolved = resolveLink(connection)
        if (resolved == null) {
            closeGatt()
            return ObdError(Code.ADAPTER_NOT_FOUND, "No ELM327 serial service found on this Bluetooth device", "Select the correct ELM327 adapter in settings")
        }
        if (resolved.usesNotify && !enableNotifications(connection, resolved.source)) {
            closeGatt()
            return ObdError(Code.CONNECTION_LOST, "Could not enable notifications from the ELM327", "Retrying automatically")
        }

        link = resolved
        linkUp = true
        return null
    }

    override fun disconnect() {
        closeGatt()
    }

    /**
     * Writes the command (chunked to 20-byte writes), then collects notification or read fragments
     * until the '>' prompt or the response deadline. Worker thread only.
     */
    override fun send(command: String): TransportResult =
        runCatching { sendInternal(command) }.getOrElse { TransportResult.Err(linkClosed()) }

    private fun sendInternal(command: String): TransportResult {
        val g = gatt
        val current = link
        if (!linkUp || g == null || current == null) {
            return TransportResult.Err(linkClosed())
        }
        incoming.clear()
        val payload = (command + "\r").toByteArray(Charsets.US_ASCII)
        var offset = 0
        while (offset < payload.size) {
            val end = minOf(offset + MAX_WRITE_CHUNK, payload.size)
            if (!writeChunk(g, current, payload.copyOfRange(offset, end))) {
                return TransportResult.Err(linkClosed())
            }
            offset = end
        }
        return collectResponse(g, current)
    }

    override fun release() {
        released = true
        closeGatt()
        unregisterStateReceiver()
    }

    private fun collectResponse(g: BluetoothGatt, current: GattLink): TransportResult {
        val raw = StringBuilder()
        val deadline = System.nanoTime() + RESPONSE_TIMEOUT_MS * NANOS_PER_MS
        while (linkUp && raw.indexOf('>') < 0) {
            val remainingNs = deadline - System.nanoTime()
            if (remainingNs <= 0L) break
            if (!current.usesNotify) {
                g.readCharacteristic(current.source)
            }
            val waitMs = minOf(READ_SLICE_MS, remainingNs / NANOS_PER_MS).coerceAtLeast(1L)
            incoming.poll(waitMs, TimeUnit.MILLISECONDS)?.let { raw.append(String(it, Charsets.US_ASCII)) }
        }
        if (!linkUp && raw.indexOf('>') < 0) {
            return TransportResult.Err(linkClosed())
        }
        return TransportResult.Ok(elmResponseText(raw))
    }

    /** Writes one chunk and waits for its ack. Returns false on a failed or refused write. */
    @Suppress("DEPRECATION")
    private fun writeChunk(g: BluetoothGatt, current: GattLink, bytes: ByteArray): Boolean {
        opResults.clear()
        val started = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(current.write, bytes, current.writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            current.write.value = bytes
            current.write.writeType = current.writeType
            g.writeCharacteristic(current.write)
        }
        if (!started) return false
        val ack = opResults.poll(WRITE_ACK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        // Some stacks never call back for write-without-response; a missing ack is not a failure there.
        val noResponse = current.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        return if (noResponse) ack != false else ack == true
    }

    @Suppress("DEPRECATION")
    private fun enableNotifications(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic): Boolean {
        if (!g.setCharacteristicNotification(characteristic, true)) return false
        val cccd = characteristic.getDescriptor(UUID.fromString(CCCD_UUID)) ?: return true
        opResults.clear()
        val started = if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        } else {
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            g.writeDescriptor(cccd)
        }
        return started && opResults.poll(WRITE_ACK_TIMEOUT_MS, TimeUnit.MILLISECONDS) == true
    }

    private fun resolveLink(g: BluetoothGatt): GattLink? {
        for (profile in PROFILES) {
            val service: BluetoothGattService = g.getService(profile.service) ?: continue
            val write = service.getCharacteristic(profile.write) ?: continue
            if ((write.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) == 0) {
                continue
            }
            val candidates = profile.notify.mapNotNull { service.getCharacteristic(it) }
            // Prefer notify; fall back to polling reads when the adapter offers no notify characteristic.
            val notifying = candidates.firstOrNull { (it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 }
            if (notifying != null) return GattLink(write, notifying, usesNotify = true)
            val readable = candidates.firstOrNull { (it.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0 }
            if (readable != null) return GattLink(write, readable, usesNotify = false)
        }
        return null
    }

    private fun connectGatt(device: BluetoothDevice): BluetoothGatt? {
        val callback = GattCallback()
        return if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(appContext, false, callback)
        }
    }

    private fun closeGatt() {
        linkUp = false
        link = null
        val old = gatt
        gatt = null
        if (old != null) {
            runCatching {
                old.disconnect()
                old.close()
            }
        }
    }

    private fun onAdapterOff() {
        closeGatt()
        opResults.offer(false)
    }

    private fun bluetoothAdapter(): BluetoothAdapter? {
        val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    private fun registerStateReceiver() {
        if (stateReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_OFF) {
                    onAdapterOff()
                }
            }
        }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
        stateReceiver = receiver
    }

    private fun unregisterStateReceiver() {
        val receiver = stateReceiver ?: return
        stateReceiver = null
        runCatching { appContext.unregisterReceiver(receiver) }
    }

    private fun deliver(bytes: ByteArray?) {
        if (bytes != null && bytes.isNotEmpty()) incoming.offer(bytes.copyOf())
    }

    private fun linkClosed(): ObdError =
        ObdError(Code.TRANSPORT_CLOSED, "Lost the Bluetooth link to the ELM327", "Reconnecting automatically")

    private inner class GattCallback : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> opResults.offer(status == BluetoothGatt.GATT_SUCCESS)
                BluetoothProfile.STATE_DISCONNECTED -> {
                    linkUp = false
                    opResults.offer(false)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            opResults.offer(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            opResults.offer(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            opResults.offer(status == BluetoothGatt.GATT_SUCCESS)
        }

        // Each payload callback exists in a pre-33 and a 33+ form. Only one of the pair is ever
        // dispatched on a given device, so each pair delivers exactly once.

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) deliver(characteristic.value)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            deliver(value)
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33 && status == BluetoothGatt.GATT_SUCCESS) deliver(characteristic.value)
        }

        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) deliver(value)
        }
    }
}
