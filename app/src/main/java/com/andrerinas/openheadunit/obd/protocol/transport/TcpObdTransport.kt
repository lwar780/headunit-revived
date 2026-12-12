package com.andrerinas.openheadunit.obd.protocol.transport

import com.andrerinas.openheadunit.obd.ObdError
import com.andrerinas.openheadunit.obd.ObdError.Code
import com.andrerinas.openheadunit.obd.ObdTransport
import com.andrerinas.openheadunit.obd.TransportResult
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * ELM327 over WiFi: raw TCP socket, default port 35000.
 *
 * Threading: [connect] and [send] block the calling thread (up to ~2 s per [send]). Call them from
 * the poll worker only, never the main thread. [disconnect] and [release] never wait on I/O, so
 * they may be called from any thread to abort a pending [send].
 */
class TcpObdTransport(
    private val host: String,
    private val port: Int = DEFAULT_PORT,
) : ObdTransport {

    override val kind: ObdTransport.Kind
        get() = ObdTransport.Kind.TCP

    override val isConnected: Boolean
        get() = socket?.let { !it.isClosed && it.isConnected } ?: false

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var input: InputStream? = null

    @Volatile
    private var released = false

    private val connectLock = Any()

    override fun connect(): ObdError? {
        synchronized(connectLock) {
            if (released) {
                return ObdError(Code.TRANSPORT_CLOSED, "Adapter link was released", "Restart the OBD service")
            }
            closeSocket()
            val candidate = Socket()
            return try {
                candidate.tcpNoDelay = true
                candidate.soTimeout = READ_SLICE_MS
                candidate.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                input = BufferedInputStream(candidate.getInputStream())
                socket = candidate
                null
            } catch (e: IllegalArgumentException) {
                closeQuietly(candidate)
                ObdError(Code.ADAPTER_NOT_FOUND, "Invalid ELM327 address $host:$port", "Check the adapter address in settings")
            } catch (e: IOException) {
                closeQuietly(candidate)
                ObdError(Code.CONNECTION_LOST, "Cannot reach ELM327 at $host:$port", "Check WiFi adapter power and network")
            } catch (e: RuntimeException) {
                closeQuietly(candidate)
                ObdError(Code.CONNECTION_LOST, "Cannot reach ELM327 at $host:$port", "Check WiFi adapter power and network")
            }
        }
    }

    override fun disconnect() {
        closeSocket()
    }

    /** Writes `command` + CR, then reads until the '>' prompt or the response timeout. Worker thread only. */
    override fun send(command: String): TransportResult {
        val activeSocket = socket
        val reader = input
        if (activeSocket == null || reader == null || activeSocket.isClosed) {
            return TransportResult.Err(linkClosed())
        }
        return try {
            val out = activeSocket.getOutputStream()
            out.write((command + "\r").toByteArray(Charsets.US_ASCII))
            out.flush()
            TransportResult.Ok(readUntilPrompt(reader))
        } catch (e: IOException) {
            TransportResult.Err(linkClosed())
        }
    }

    override fun release() {
        released = true
        closeSocket()
    }

    /**
     * Collects bytes until the '>' prompt, the response deadline, or end of stream.
     * A deadline with partial data returns what arrived; end of stream throws (dead socket).
     */
    private fun readUntilPrompt(reader: InputStream): String? {
        val raw = StringBuilder()
        val deadline = System.nanoTime() + RESPONSE_TIMEOUT_MS * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            val value = try {
                reader.read()
            } catch (e: SocketTimeoutException) {
                continue
            }
            if (value < 0) throw IOException("ELM327 closed the connection")
            if (value == PROMPT_BYTE) break
            raw.append(value.toChar())
        }
        return elmResponseText(raw)
    }

    private fun closeSocket() {
        val old = socket
        socket = null
        input = null
        if (old != null) closeQuietly(old)
    }

    private fun closeQuietly(target: Socket) {
        runCatching { target.close() }
    }

    private fun linkClosed(): ObdError =
        ObdError(Code.TRANSPORT_CLOSED, "Lost the connection to the ELM327 at $host:$port", "Reconnecting automatically")

    companion object {
        const val DEFAULT_PORT = 35000
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_SLICE_MS = 250
        private const val RESPONSE_TIMEOUT_MS = 2_000L
        private const val NANOS_PER_MS = 1_000_000L

        /** ASCII '>' (0x3E), the ELM327 prompt that terminates every response. */
        private const val PROMPT_BYTE = 0x3E
    }
}

/**
 * Normalises raw ELM327 output: trims each line and drops blank lines (including any stray
 * prompt characters). Returns null when nothing is left, which means the command had no reply.
 * Shared by all transports so the protocol sees identical text regardless of link.
 */
internal fun elmResponseText(raw: CharSequence): String? {
    val lines = raw.toString()
        .split('\r', '\n', '>')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    return if (lines.isEmpty()) null else lines.joinToString("\n")
}
