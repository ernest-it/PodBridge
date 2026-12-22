package io.github.ernestit.podbridge.aap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothSocketSettings
import android.os.Build
import android.os.ParcelUuid
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.IOException
import java.lang.reflect.Constructor

/**
 * The control channel to the AirPods: a classic Bluetooth L2CAP socket on the AAP PSM.
 *
 * Android has no public API for a classic L2CAP socket on a fixed PSM, so the socket is
 * built through the platform's non-public BluetoothSocket constructor. Whether the
 * connection then succeeds depends on the phone's Bluetooth stack: older stacks fail to
 * negotiate the channel with AirPods at all.
 */
class AapConnection(
    private val device: BluetoothDevice,
    private val adapter: BluetoothAdapter?,
    private val log: (String) -> Unit,
) {

    @Volatile private var socket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    @Throws(IOException::class)
    fun open() {
        val s = createSocket()
        socket = s
        s.connect()
    }

    @Throws(IOException::class)
    fun send(packet: ByteArray) {
        val s = socket ?: throw IOException("not connected")
        s.outputStream.write(packet)
        s.outputStream.flush()
    }

    /** Blocks, handing over one packet at a time, until the socket closes. */
    @Throws(IOException::class)
    fun readLoop(onPacket: (ByteArray) -> Unit) {
        val input = (socket ?: throw IOException("not connected")).inputStream
        val buffer = ByteArray(2048)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return
            if (n > 0) onPacket(buffer.copyOf(n))
        }
    }

    fun close() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        socket = null
    }

    private fun createSocket(): BluetoothSocket {
        val notes = ArrayList<String>()

        val exempted = try {
            HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/")
        } catch (t: Throwable) {
            notes.add("exemption threw " + t)
            false
        }
        notes.add("exempted=" + exempted)

        // Two ways of listing the constructors: plain reflection (works once the
        // exemption is in place) and the bypass library's own lookup.
        val candidates = LinkedHashMap<String, Constructor<*>>()
        try {
            for (c in BluetoothSocket::class.java.declaredConstructors) candidates[signature(c)] = c
        } catch (t: Throwable) {
            notes.add("reflection threw " + t)
        }
        try {
            for (m in HiddenApiBypass.getDeclaredMethods(BluetoothSocket::class.java)) {
                if (m is Constructor<*>) candidates.putIfAbsent(signature(m), m)
            }
        } catch (t: Throwable) {
            notes.add("bypass lookup threw " + t)
        }
        notes.add("constructors=" + candidates.keys.joinToString(" ") { "(" + it + ")" })

        for (c in candidates.values.sortedBy { it.parameterTypes.size }) {
            val args = argumentsFor(c) ?: continue
            try {
                c.isAccessible = true
                val s = c.newInstance(*args) as BluetoothSocket
                log("Socket made with (" + signature(c) + ")")
                return s
            } catch (t: Throwable) {
                notes.add("(" + signature(c) + ") failed: " + (t.cause ?: t))
            }
        }

        // Last resort: the public socket settings API. It is documented for RFCOMM and
        // LE sockets, but some stacks accept a classic L2CAP type as well.
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                val settings = BluetoothSocketSettings.Builder()
                    .setSocketType(BluetoothSocket.TYPE_L2CAP)
                    .setL2capPsm(Aap.PSM)
                    .setEncryptionRequired(true)
                    .setAuthenticationRequired(true)
                    .build()
                @SuppressLint("MissingPermission")
                val s = device.createUsingSocketSettings(settings)
                log("Socket made with the public socket settings API")
                return s
            } catch (t: Throwable) {
                notes.add("socket settings failed: " + t)
            }
        }
        throw IOException("Could not create the socket. " + notes.joinToString("; "))
    }

    private fun signature(c: Constructor<*>): String = c.parameterTypes.joinToString(",") { it.simpleName }

    /**
     * The constructor's shape has changed between Android versions, so arguments are filled
     * in by parameter type: the integers are (type, port) or (type, file descriptor, port),
     * the first two booleans are authenticate and encrypt, and Android 17 and later also
     * want the Bluetooth adapter.
     */
    private fun argumentsFor(c: Constructor<*>): Array<Any?>? {
        val types = c.parameterTypes
        val intCount = types.count { it == Int::class.javaPrimitiveType }
        if (types.none { it == BluetoothDevice::class.java }) return null
        val ints = when (intCount) {
            2 -> intArrayOf(TYPE_L2CAP, Aap.PSM)
            3 -> intArrayOf(TYPE_L2CAP, -1, Aap.PSM)
            else -> return null
        }
        var intIndex = 0
        var boolIndex = 0
        val args = arrayOfNulls<Any?>(types.size)
        for (i in types.indices) {
            val t = types[i]
            args[i] = when {
                t == Int::class.javaPrimitiveType -> ints[intIndex++]
                t == Boolean::class.javaPrimitiveType -> boolIndex++ < 2
                t == BluetoothDevice::class.java -> device
                // Android 17 added the adapter as a leading parameter.
                t == BluetoothAdapter::class.java -> adapter ?: return null
                t == ParcelUuid::class.java -> AAP_UUID
                else -> return null
            }
        }
        return args
    }

    companion object {
        /** BluetoothSocket's internal socket type for classic L2CAP. */
        private const val TYPE_L2CAP = 3
        val AAP_UUID: ParcelUuid = ParcelUuid.fromString("74ec2172-0bad-4d01-8f77-997b2be0722a")
    }
}
