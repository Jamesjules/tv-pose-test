package com.razcorp.posetest

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.os.SystemClock
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** Phone side: sends the skeleton to the TV over Wi-Fi or Bluetooth, reconnects automatically, can push updates. */
class PhoneLink(private val onStatus: (String) -> Unit) {
    sealed class Target {
        data class Wifi(val host: String, val port: Int) : Target()
        data class Bt(val dev: BluetoothDevice) : Target()
    }

    @Volatile private var target: Target? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var closer: Closeable? = null
    @Volatile private var running = false
    @Volatile var tvVersion = 0      // TV app build
    @Volatile var tvModule = 0       // TV game-module version
    @Volatile var tvApi = 0          // TV core API
    @Volatile private var transferring = false
    var onHello: (() -> Unit)? = null
    var onPushResult: ((Int) -> Unit)? = null

    fun start() {
        running = true
        thread(isDaemon = true) {
            while (running) {
                val t = target
                if (t == null || out != null) { Thread.sleep(500); continue }
                try { connect(t) }
                catch (e: Exception) { onStatus("Link: cannot reach TV (${e.message}) - retrying"); drop(); Thread.sleep(2000) }
            }
        }
    }

    private fun connect(t: Target) {
        when (t) {
            is Target.Wifi -> {
                onStatus("Connecting Wi-Fi to ${t.host}...")
                val s = Socket(); s.connect(InetSocketAddress(t.host, t.port), 4000); s.tcpNoDelay = true
                closer = s; out = s.getOutputStream(); startReader(s.getInputStream())
                onStatus("Connected via Wi-Fi to ${t.host}")
            }
            is Target.Bt -> {
                onStatus("Connecting Bluetooth...")
                BluetoothAdapter.getDefaultAdapter()?.cancelDiscovery()
                val s = t.dev.createRfcommSocketToServiceRecord(TvServer.BT_UUID)
                s.connect(); closer = s; out = s.outputStream; startReader(s.inputStream)
                onStatus("Connected via Bluetooth")
            }
        }
    }

    fun connectWifi(host: String, port: Int = TvServer.PORT) { drop(); target = Target.Wifi(host, port) }
    fun connectBt(dev: BluetoothDevice) { drop(); target = Target.Bt(dev) }

    private fun startReader(ins: InputStream) = thread(isDaemon = true) {
        try {
            val d = DataInputStream(ins)
            while (running) {
                val m = d.readByte().toInt()
                if (m == 0x56) { tvVersion = d.readInt() }
                else if (m == 0x5A) { tvVersion = d.readInt(); tvModule = d.readInt(); tvApi = d.readInt(); onHello?.invoke() }
                else if (m == 0x5B) { onPushResult?.invoke(d.readUnsignedByte()) }
                else break
            }
        } catch (_: Exception) {}
    }

    private fun drop() {
        try { closer?.close() } catch (_: Exception) {}
        out = null; closer = null; tvVersion = 0; tvModule = 0; tvApi = 0
    }

    /** Streams an APK to the TV (the TV then asks to install it). Pose frames pause while it is sending. */
    fun sendFile(file: File, version: Int, onProgress: (Int) -> Unit): Boolean {
        val o = out ?: return false
        transferring = true
        try {
            synchronized(this) {
                val d = DataOutputStream(o)
                d.writeByte(0x55); d.writeInt(version); d.writeLong(file.length())
                file.inputStream().use { ins ->
                    val buf = ByteArray(32 * 1024); var sent = 0L; var last = -1
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        d.write(buf, 0, n); sent += n
                        val p = (sent * 100 / file.length()).toInt(); if (p != last) { last = p; onProgress(p) }
                    }
                }
                d.flush()
            }
            return true
        } catch (e: Exception) { drop(); return false }
        finally { transferring = false }
    }

    /** Streams a game module to the TV, authenticated with a PIN-derived key. The TV loads it without restarting. */
    fun sendModule(file: File, version: Int, api: Int, key: ByteArray, onProgress: (Int) -> Unit): Boolean {
        val o = out ?: return false
        transferring = true
        try {
            synchronized(this) {
                val d = DataOutputStream(o)
                val mac = Mac.getInstance("HmacSHA256"); mac.init(SecretKeySpec(key, "HmacSHA256"))
                d.writeByte(0x59); d.writeInt(version); d.writeInt(api); d.writeLong(file.length())
                file.inputStream().use { ins ->
                    val buf = ByteArray(32 * 1024); var sent = 0L; var last = -1
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        d.write(buf, 0, n); mac.update(buf, 0, n); sent += n
                        val p = (sent * 100 / file.length()).toInt(); if (p != last) { last = p; onProgress(p) }
                    }
                }
                d.write(mac.doFinal()); d.flush()
            }
            return true
        } catch (e: Exception) { drop(); return false }
        finally { transferring = false }
    }

    fun send(poses: List<FloatArray>) {
        if (transferring) return
        val o = out ?: return
        var size = 10
        for (p in poses) size += 1 + p.size * 2
        val bb = ByteBuffer.allocate(size)
        bb.put(0x53.toByte()); bb.putLong(SystemClock.elapsedRealtime()); bb.put(poses.size.toByte())
        for (p in poses) {
            bb.put((p.size / 2).toByte())
            for (v in p) bb.putShort((v * 10000f).toInt().coerceIn(-32767, 32767).toShort())
        }
        try { synchronized(this) { o.write(bb.array()); o.flush() } }
        catch (e: Exception) { drop(); onStatus("Link lost - reconnecting...") }
    }

    fun sendCmd(cmd: Int) {
        if (transferring) return
        val o = out ?: return
        try { synchronized(this) { o.write(byteArrayOf(0x43, cmd.toByte())); o.flush() } }
        catch (e: Exception) { drop(); onStatus("Link lost - reconnecting...") }
    }

    fun stop() { running = false; drop() }
}
