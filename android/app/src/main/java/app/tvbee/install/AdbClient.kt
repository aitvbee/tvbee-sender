package app.tvbee.install

import android.util.Base64
import app.tvbee.TVBeeApp
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Minimal ADB client that talks to this device's own adbd over 127.0.0.1 (network ADB).
 * Only what installing needs: connect, RSA auth, exec a command and stream stdin.
 * The first connection shows the system "Allow debugging?" dialog once; after "always allow" installs are silent.
 */
class AdbClient private constructor(private val sock: Socket) : AutoCloseable {
    private val input = DataInputStream(sock.getInputStream())
    private val output: OutputStream = sock.getOutputStream()
    private var maxData = 4096
    private var nextLocalId = 1

    class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    companion object {
        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val CLSE = 0x45534c43
        private const val WRTE = 0x45545257
        private const val VERSION = 0x01000000
        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3
        private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

        val port: Int get() = 5555

        fun reachable(): Boolean = try { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 600); true } } catch (_: Exception) { false }

        /**
         * Connects and authenticates. [onNeedsApproval] is called when the TV is showing the
         * system approval dialog; we then wait up to [approvalWaitMs] for the person to accept.
         */
        fun connect(onNeedsApproval: () -> Unit = {}, approvalWaitMs: Int = 60000): AdbClient {
            val s = Socket()
            s.connect(InetSocketAddress("127.0.0.1", port), 1500)
            s.soTimeout = 8000
            s.tcpNoDelay = true
            val c = AdbClient(s)
            try { c.handshake(onNeedsApproval, approvalWaitMs) } catch (e: Exception) { c.close(); throw e }
            return c
        }

        private fun keys(): KeyPair {
            val dir = File(TVBeeApp.instance.filesDir, "adbkey").apply { mkdirs() }
            val priv = File(dir, "key"); val pub = File(dir, "key.pub")
            val kf = KeyFactory.getInstance("RSA")
            if (priv.exists() && pub.exists()) {
                return KeyPair(kf.generatePublic(X509EncodedKeySpec(pub.readBytes())), kf.generatePrivate(PKCS8EncodedKeySpec(priv.readBytes())))
            }
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
            priv.writeBytes(kp.private.encoded); pub.writeBytes(kp.public.encoded)
            return kp
        }

        /** adb's custom public key format: struct of n0inv, modulus and R^2 in little endian, base64'd. */
        private fun adbPublicKey(key: RSAPublicKey): ByteArray {
            val words = 2048 / 32
            val n = key.modulus
            val r32 = BigInteger.ZERO.setBit(32)
            val n0inv = n.mod(r32).modInverse(r32).negate().mod(r32)
            val rr = BigInteger.ZERO.setBit(2048 * 2).mod(n)
            val bb = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(words)
            bb.putInt(n0inv.toInt())
            bb.put(le(n, 256))
            bb.put(le(rr, 256))
            bb.putInt(key.publicExponent.toInt())
            val b64 = Base64.encodeToString(bb.array(), Base64.NO_WRAP)
            return ("$b64 tvbee@tv\u0000").toByteArray()
        }

        private fun le(v: BigInteger, len: Int): ByteArray {
            val be = v.toByteArray()
            val out = ByteArray(len)
            for (i in 0 until len) { val j = be.size - 1 - i; out[i] = if (j >= 0) be[j] else 0 }
            return out
        }
    }

    private fun send(cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
        var sum = 0
        for (b in data) sum += (b.toInt() and 0xff)
        val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt(cmd).putInt(a0).putInt(a1).putInt(data.size).putInt(sum).putInt(cmd.inv())
        output.write(h.array()); if (data.isNotEmpty()) output.write(data); output.flush()
    }

    private fun recv(): Msg {
        val h = ByteArray(24); input.readFully(h)
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int; val a0 = bb.int; val a1 = bb.int; val len = bb.int
        val data = ByteArray(len); if (len > 0) input.readFully(data)
        return Msg(cmd, a0, a1, data)
    }

    private fun handshake(onNeedsApproval: () -> Unit, approvalWaitMs: Int) {
        send(CNXN, VERSION, 256 * 1024, "host::\u0000".toByteArray())
        val kp = keys()
        var sentSignature = false
        while (true) {
            val m = recv()
            android.util.Log.i("TVBee", "adb handshake <- " + Integer.toHexString(m.cmd) + " arg0=" + m.arg0)
            when (m.cmd) {
                CNXN -> { maxData = m.arg1.coerceIn(4096, 256 * 1024); sock.soTimeout = 30000; return }
                AUTH -> {
                    if (m.arg0 != AUTH_TOKEN) throw IllegalStateException("adb auth: unexpected")
                    if (!sentSignature) {
                        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                        c.init(Cipher.ENCRYPT_MODE, kp.private)
                        send(AUTH, AUTH_SIGNATURE, 0, c.doFinal(SHA1_PREFIX + m.data))
                        sentSignature = true
                    } else {
                        send(AUTH, AUTH_RSAPUBLICKEY, 0, adbPublicKey(kp.public as RSAPublicKey))
                        onNeedsApproval()
                        sock.soTimeout = approvalWaitMs
                    }
                }
                else -> {}
            }
        }
    }

    /**
     * Runs a command and returns its output. exec: (raw, no PTY) exists from Android 5.0; older adbd only
     * has shell:, which behaves the same for commands that don't read stdin.
     */
    fun run(command: String): String =
        if (android.os.Build.VERSION.SDK_INT >= 21) exec(command) else exec(command, service = "shell:")

    /**
     * Copies [file] to [remote] on the device with adb's sync protocol (what `adb push` does).
     * Used on Android 6 and older, where package installs can't stream from stdin.
     */
    fun push(file: File, remote: String, onWritten: (Long) -> Unit = {}) {
        val local = nextLocalId++
        send(OPEN, local, 0, "sync:\u0000".toByteArray())
        var remoteId = 0
        while (true) {
            val m = recv()
            if (m.arg1 != local) continue // a late packet for an earlier stream on this connection
            if (m.cmd == OKAY) { remoteId = m.arg0; break }
            if (m.cmd == CLSE) throw IllegalStateException("adb 不支持文件传输")
        }
        val wire = java.io.ByteArrayOutputStream()
        fun req(id: String, len: Int) { wire.write(id.toByteArray()); wire.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(len).array()) }
        // flush whatever is buffered as WRTE packets no bigger than the device's max payload
        fun flush() {
            val bytes = wire.toByteArray(); wire.reset()
            var off = 0
            while (off < bytes.size) {
                val n = minOf(maxData, bytes.size - off)
                send(WRTE, local, remoteId, bytes.copyOfRange(off, off + n))
                off += n
                while (true) {
                    val m = recv()
                    if (m.arg1 != local) continue // a late packet for an earlier stream on this connection
                    if (m.cmd == OKAY) break
                    if (m.cmd == WRTE) { send(OKAY, local, remoteId); val s = String(m.data); if (s.startsWith("FAIL")) throw IllegalStateException(s.drop(8)) }
                    if (m.cmd == CLSE) throw IllegalStateException("传输被设备中断")
                }
            }
        }
        val header = "$remote,${"33188"}".toByteArray() // 0100644
        req("SEND", header.size); wire.write(header); flush()
        val buf = ByteArray(64 * 1024)
        var written = 0L
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf); if (n < 0) break
                req("DATA", n); wire.write(buf, 0, n); flush()
                written += n; onWritten(written)
            }
        }
        req("DONE", (System.currentTimeMillis() / 1000).toInt()); flush()
        // the device answers OKAY (or FAIL + reason) for the whole transfer
        while (true) {
            val m = recv()
            if (m.arg1 != local) continue // a late packet for an earlier stream on this connection
            if (m.cmd == WRTE) {
                send(OKAY, local, remoteId)
                val s = String(m.data)
                if (s.startsWith("FAIL")) throw IllegalStateException("传输失败：" + s.drop(8))
                if (s.startsWith("OKAY")) break
            }
            if (m.cmd == CLSE) break
        }
        req("QUIT", 0); runCatching { flush() }
        send(CLSE, local, remoteId)
    }

    /** Runs [command] through the exec: service, writes [stdin] to it, and returns everything it printed. */
    fun exec(command: String, stdin: InputStream? = null, stdinSize: Long = 0, onWritten: (Long) -> Unit = {}, service: String = "exec:"): String {
        val local = nextLocalId++
        send(OPEN, local, 0, "$service$command\u0000".toByteArray())
        var remote = 0
        val out = StringBuilder()
        // wait for OKAY
        while (true) {
            val m = recv()
            if (m.arg1 != local) continue // a late packet for an earlier stream on this connection
            if (m.cmd == OKAY) { remote = m.arg0; break }
            if (m.cmd == CLSE) throw IllegalStateException("adb 拒绝执行命令")
        }
        if (stdin != null) {
            val chunk = maxData.coerceAtMost(64 * 1024)
            val buf = ByteArray(chunk)
            var written = 0L
            while (written < stdinSize) {
                val n = stdin.read(buf, 0, minOf(chunk.toLong(), stdinSize - written).toInt())
                if (n < 0) break
                send(WRTE, local, remote, buf.copyOf(n))
                written += n
                onWritten(written)
                // flow control: wait for OKAY of this write, collecting any output meanwhile
                while (true) {
                    val m = recv()
                    if (m.arg1 != local) continue // a late packet for an earlier stream on this connection
                    if (m.cmd == OKAY) break
                    if (m.cmd == WRTE) { out.append(String(m.data)); send(OKAY, local, remote) }
                    if (m.cmd == CLSE) return out.toString()
                }
            }
        }
        while (true) {
            val m = recv()
            if (m.arg1 != local) continue // a late packet for an earlier stream on this connection
            when (m.cmd) {
                WRTE -> { out.append(String(m.data)); send(OKAY, local, remote) }
                CLSE -> { send(CLSE, local, remote); return out.toString() }
            }
        }
    }

    override fun close() { try { sock.close() } catch (_: Exception) {} }
}
