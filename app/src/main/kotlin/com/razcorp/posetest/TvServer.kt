package com.razcorp.posetest

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.io.BufferedInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.OutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.Collections
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** TV side: listens for a phone over Wi-Fi (TCP, auto-discoverable) and Bluetooth (RFCOMM). */
class TvServer(
    private val ctx: Context,
    private val onPose: (List<FloatArray>) -> Unit,
    private val onCommand: (Int) -> Unit,
    private val onUpdateFile: (File) -> Unit,
    private val onModuleFile: (File, Int) -> Boolean,
    private val onStatus: (String) -> Unit
) {
    companion object {
        const val PORT = 47800
        val BT_UUID: UUID = UUID.fromString("8f4c1a52-7b6e-4d0a-9d52-3b0c7a1e5a10")
    }

    @Volatile private var running = false
    @Volatile private var fails = 0
    @Volatile private var lockUntil = 0L
    private var tcp: ServerSocket? = null
    private var btServer: android.bluetooth.BluetoothServerSocket? = null
    private var nsd: NsdManager? = null
    private var regListener: NsdManager.RegistrationListener? = null

    private fun localIp(): String = try {
        Collections.list(NetworkInterface.getNetworkInterfaces())
            .flatMap { Collections.list(it.inetAddresses) }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }?.hostAddress ?: "no network"
    } catch (e: Exception) { "?" }

    private fun btName(): String = try { BluetoothAdapter.getDefaultAdapter()?.name ?: "no Bluetooth" } catch (e: Exception) { "?" }

    private fun waiting() = "Waiting for phone... Wi-Fi ${localIp()}"

    fun start() {
        running = true
        onStatus(waiting())
        startTcp(); startBt(); registerNsd()
    }

    private fun startTcp() = thread(isDaemon = true) {
        try {
            val ss = ServerSocket(PORT); tcp = ss
            while (running) {
                val s = ss.accept(); s.tcpNoDelay = true
                thread(isDaemon = true) { serve("Wi-Fi", s.getInputStream(), s.getOutputStream()); try { s.close() } catch (_: Exception) {} }
            }
        } catch (e: Exception) { if (running) onStatus("Wi-Fi server error: ${e.message}") }
    }

    private fun startBt() = thread(isDaemon = true) {
        try {
            val ad = BluetoothAdapter.getDefaultAdapter() ?: return@thread
            if (!ad.isEnabled) return@thread
            val ss = ad.listenUsingRfcommWithServiceRecord("RazPose", BT_UUID); btServer = ss
            while (running) {
                val s = ss.accept()
                thread(isDaemon = true) { serve("Bluetooth", s.inputStream, s.outputStream); try { s.close() } catch (_: Exception) {} }
            }
        } catch (e: Exception) { if (running) onStatus("Bluetooth server error: ${e.message}") }
    }

    private fun registerNsd() {
        try {
            val m = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager; nsd = m
            val info = NsdServiceInfo().apply { serviceName = "RazPose"; serviceType = "_razpose._tcp."; port = PORT }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: NsdServiceInfo) {}
                override fun onRegistrationFailed(i: NsdServiceInfo, c: Int) {}
                override fun onServiceUnregistered(i: NsdServiceInfo) {}
                override fun onUnregistrationFailed(i: NsdServiceInfo, c: Int) {}
            }
            regListener = l
            m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) {}
    }

    private fun serve(name: String, ins: InputStream, outs: OutputStream) {
        onStatus("Phone connected via $name")
        val dout = DataOutputStream(outs)
        try { dout.writeByte(0x5A); dout.writeInt(Updater.installedCode(ctx)); dout.writeInt(ModuleManager.activeVersion()); dout.writeInt(ModuleManager.CORE_API); dout.flush() } catch (_: Exception) {}
        try {
            val d = DataInputStream(BufferedInputStream(ins))
            while (running) {
                val magic = d.readByte().toInt()
                if (magic == 0x52) {            // v1: one person
                    d.readLong()
                    val n = d.readUnsignedByte()
                    onPose(if (n == 0) emptyList() else listOf(FloatArray(n * 2) { d.readShort() / 10000f }))
                } else if (magic == 0x53) {     // v2: up to 4 people
                    d.readLong()
                    val cnt = d.readUnsignedByte()
                    val list = ArrayList<FloatArray>()
                    repeat(cnt) {
                        val n = d.readUnsignedByte()
                        list.add(FloatArray(n * 2) { d.readShort() / 10000f })
                    }
                    onPose(list)
                } else if (magic == 0x43) {     // command from phone (1 = pause/resume)
                    onCommand(d.readUnsignedByte())
                } else if (magic == 0x55) {     // update file pushed by the phone
                    val ver = d.readInt(); val size = d.readLong()
                    val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
                    val f = File(dir, "pushed-$ver.apk")
                    var left = size; var got = 0L; var lastPct = -1
                    f.outputStream().use { fo ->
                        val buf = ByteArray(32 * 1024)
                        while (left > 0) {
                            val n = d.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) throw EOFException()
                            fo.write(buf, 0, n); left -= n; got += n
                            val pct = (got * 100 / size).toInt()
                            if (pct != lastPct && pct % 5 == 0) { lastPct = pct; onStatus("Receiving update from phone... $pct%") }
                        }
                    }
                    onUpdateFile(f)
                } else if (magic == 0x59) {     // game module pushed by the phone (PIN-authenticated)
                    val ver = d.readInt(); val api = d.readInt(); val size = d.readLong()
                    if (size <= 0L || size > 20L * 1024L * 1024L) break
                    val f = File(File(ctx.cacheDir, "updates").apply { mkdirs() }, "module-$ver.jar")
                    val mac = Mac.getInstance("HmacSHA256"); mac.init(SecretKeySpec(Pairing.key(Pairing.pin(ctx)), "HmacSHA256"))
                    var left = size; var got = 0L; var lastPct = -1
                    f.outputStream().use { fo ->
                        val buf = ByteArray(32 * 1024)
                        while (left > 0) {
                            val n = d.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) throw EOFException()
                            fo.write(buf, 0, n); mac.update(buf, 0, n); left -= n; got += n
                            val pct = (got * 100 / size).toInt()
                            if (pct != lastPct && pct % 10 == 0) { lastPct = pct; onStatus("Receiving modules from phone... $pct%") }
                        }
                    }
                    val theirs = ByteArray(32); d.readFully(theirs)
                    val now = System.currentTimeMillis()
                    val status = when {
                        now < lockUntil -> 3
                        !MessageDigest.isEqual(mac.doFinal(), theirs) -> { fails++; if (fails >= 3) { lockUntil = now + 60000L; fails = 0 }; 0 }
                        api != ModuleManager.CORE_API -> 2
                        ver <= ModuleManager.activeVersion() -> 5
                        else -> { fails = 0; if (onModuleFile(f, ver)) 1 else 6 }
                    }
                    try { dout.writeByte(0x5B); dout.writeByte(status); dout.flush() } catch (_: Exception) {}
                    try { f.delete() } catch (_: Exception) {}
                } else break
            }
        } catch (_: Exception) {}
        onStatus(waiting())
    }

    fun stop() {
        running = false
        try { tcp?.close() } catch (_: Exception) {}
        try { btServer?.close() } catch (_: Exception) {}
        try { regListener?.let { nsd?.unregisterService(it) } } catch (_: Exception) {}
    }
}
