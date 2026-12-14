package id.smartwimbox

import org.junit.Assert.assertEquals
import org.junit.Test
import tik.foundation.winbox.WinboxFrame
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Ukur biaya membaca frame WinBox di sisi klien, TANPA router: byte frame dibuat dengan encoder Wimb0x
 * lalu dikirim lewat soket loopback. Membandingkan:
 *   A) Wimb0x apa adanya: DataInputStream(socket) tanpa buffer + WinboxFrame.decodeFrame
 *      (menyalin seluruh payload rakitan di setiap chunk 255 byte → kuadratik).
 *   B) Usulan LIB-REQUESTS: BufferedInputStream 64 KB + perakitan linear.
 * Angka di docs/PERF-ROUTER.md. Ini mengukur kode klien saja, bukan router atau jaringan.
 */
class FrameDecodeBenchTest {
    private fun encryptedFrame(inner: Int): ByteArray {
        val payload = ByteArray(2 + 16 + inner) { (it * 31).toByte() }
        payload[0] = (inner shr 8).toByte(); payload[1] = inner.toByte()
        return WinboxFrame.encodeData(payload, WinboxFrame.TAG_ENCRYPTED)
    }

    /** B: perakitan linear (panjang total diketahui dari 2 byte pertama). */
    private fun decodeLinear(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream(70_000)
        var total = -1
        val buf = ByteArray(255)
        while (true) {
            val len = input.read(); val t = input.read()
            if (len < 0 || t < 0) throw EOFException()
            var o = 0
            while (o < len) { val r = input.read(buf, o, len - o); if (r < 0) throw EOFException(); o += r }
            out.write(buf, 0, len)
            if (total < 0 && out.size() >= 2) { val a = out.toByteArray(); total = 2 + 16 + (((a[0].toInt() and 0xFF) shl 8) or (a[1].toInt() and 0xFF)) }
            if (len < 255 || (total in 1..out.size())) return out.toByteArray()
        }
    }

    private fun run(frames: Int, inner: Int, decode: (InputStream) -> Int, wrap: (InputStream) -> InputStream): Double {
        val bytes = encryptedFrame(inner)
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val writer = thread { server.accept().use { s -> val o = s.getOutputStream(); repeat(frames) { o.write(bytes) }; o.flush() } }
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { s ->
                s.tcpNoDelay = true
                val inp = wrap(s.getInputStream())
                val t0 = System.nanoTime()
                repeat(frames) { assertEquals(2 + 16 + inner, decode(inp)) }
                val ms = (System.nanoTime() - t0) / 1e6
                writer.join()
                return ms / frames
            }
        }
    }

    @Test fun measure() {
        val inner = 65_000 // frame terenkripsi terbesar (panjang dalam 2 byte)
        // pemanasan JIT
        repeat(3) {
            run(20, inner, { WinboxFrame.decodeFrame(it).second.size }) { DataInputStream(it) }
            run(20, inner, { decodeLinear(it).size }) { BufferedInputStream(it, 64 * 1024) }
        }
        val sb = StringBuilder("| frame | Wimb0x (tanpa buffer, kuadratik) ms/frame | buffer 64 KB + linear ms/frame |\n|---|---|---|\n")
        for (size in listOf(4_000, 16_000, 65_000)) {
            val a = run(100, size, { WinboxFrame.decodeFrame(it).second.size }) { DataInputStream(it) }
            val b = run(100, size, { decodeLinear(it).size }) { BufferedInputStream(it, 64 * 1024) }
            sb.append(String.format(Locale.ROOT, "| %d B | %.3f | %.3f |\n", size, a, b))
        }
        println(sb)
        java.io.File("build/reports/frame-decode-bench.md").apply { parentFile.mkdirs() }.writeText(sb.toString())
    }
}
