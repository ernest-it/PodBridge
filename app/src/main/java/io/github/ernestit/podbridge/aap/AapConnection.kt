package io.github.ernestit.podbridge.aap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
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
class AapConnection(private val device: BluetoothDevice, private val log: (String) -> Unit) {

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
        try {
            HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/")
        } catch (t: Throwable) {
            log("Could not lift the hidden API restriction: " + t)
        }
        val failures = ArrayList<String>()
        val constructors = BluetoothSocket::class.java.declaredConstructors.sortedBy { it.parameterTypes.size }
        for (c in constructors) {
            val args = argumentsFor(c) ?: continue
            try {
                c.isAccessible = true
                return c.newInstance(*args) as BluetoothSocket
            } catch (t: Throwable) {
                failures.add(c.parameterTypes.joinToString(",") { it.simpleName } + " -> " + (t.cause ?: t))
            }
        }
        throw IOException("No usable BluetoothSocket constructor. " + failures.joinToString("; "))
    }

    /**
     * The constructor's shape has changed between Android versions, so arguments are filled
     * in by parameter type: the integers are (type, port) or (type, file descriptor, port),
     * and the first two booleans are authenticate and encrypt.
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
