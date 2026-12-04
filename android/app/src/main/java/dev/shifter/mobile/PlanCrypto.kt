package dev.shifter.mobile

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Cifrado del plan (.shifter), igual que web/plan_crypto.py:
 * {"format": "shifter-plan", "enc": 1, "nonce", "data", "tag"} en base64;
 * data = zlib(JSON) XOR flujo HMAC-SHA256(kEnc, nonce || contador), tag = HMAC-SHA256(kMac, nonce || data).
 * La clave va en la app y en la web: el archivo no se lee con un editor ni en un chat, pero quien tenga el
 * código fuente podría descifrarlo.
 */
object PlanCrypto {
    private val MASTER = "0aeb5224dc4e57abbdfbbeab408a2ad00654964e53f5b03812551850c3dc7ed8".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val K_ENC = hmac(MASTER, "shifter-plan/enc".toByteArray())
    private val K_MAC = hmac(MASTER, "shifter-plan/mac".toByteArray())

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    private fun stream(nonce: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(K_ENC, "HmacSHA256")) }
        val out = ByteArray(data.size)
        var i = 0
        while (i < data.size) {
            val n = i / 32
            mac.update(nonce)
            mac.update(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
            val block = mac.doFinal()
            for (k in 0 until minOf(32, data.size - i)) out[i + k] = (data[i + k].toInt() xor block[k].toInt()).toByte()
            i += 32
        }
        return out
    }

    fun isEncrypted(o: JSONObject) = o.optString("format") == PlanFile.FORMAT && o.optInt("enc") == 1

    fun encrypt(planText: String): String {
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val data = stream(nonce, deflate(planText.toByteArray(Charsets.UTF_8)))
        val tag = hmac(K_MAC, nonce, data)
        return JSONObject().put("format", PlanFile.FORMAT).put("enc", 1)
            .put("nonce", B64.encode(nonce)).put("data", B64.encode(data)).put("tag", B64.encode(tag)).toString()
    }

    /** JSON del plan; IllegalArgumentException si el archivo está dañado o tocado. */
    fun decrypt(o: JSONObject): String {
        val (nonce, data, tag) = runCatching { listOf("nonce", "data", "tag").map { B64.decode(o.getString(it)) } }
            .getOrElse { throw IllegalArgumentException("Plan cifrado dañado") }
        if (!MessageDigest.isEqual(tag, hmac(K_MAC, nonce, data))) throw IllegalArgumentException("Plan cifrado dañado o de otra versión")
        return runCatching { String(inflate(stream(nonce, data)), Charsets.UTF_8) }
            .getOrElse { throw IllegalArgumentException("Plan cifrado dañado") }
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(9).apply { setInput(b); finish() }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun inflate(b: ByteArray): ByteArray {
        val inf = Inflater().apply { setInput(b) }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) throw IllegalArgumentException("zlib")
            out.write(buf, 0, n)
            if (out.size() > PlanFile.MAX_BYTES * 4) throw IllegalArgumentException("Plan demasiado grande")
        }
        inf.end()
        return out.toByteArray()
    }

    /** Base64 estándar (java.util.Base64 pide Android 8; la app llega a Android 7). */
    object B64 {
        private const val A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        private val REV = IntArray(128) { -1 }.also { r -> A.forEachIndexed { i, c -> r[c.code] = i } }

        fun encode(b: ByteArray): String {
            val sb = StringBuilder((b.size + 2) / 3 * 4)
            var i = 0
            while (i < b.size) {
                val n = (b[i].toInt() and 255 shl 16) or
                    ((if (i + 1 < b.size) b[i + 1].toInt() and 255 else 0) shl 8) or
                    (if (i + 2 < b.size) b[i + 2].toInt() and 255 else 0)
                sb.append(A[n ushr 18 and 63]).append(A[n ushr 12 and 63])
                sb.append(if (i + 1 < b.size) A[n ushr 6 and 63] else '=')
                sb.append(if (i + 2 < b.size) A[n and 63] else '=')
                i += 3
            }
            return sb.toString()
        }

        fun decode(s: String): ByteArray {
            val clean = s.filter { !it.isWhitespace() }.trimEnd('=')
            val out = ByteArrayOutputStream(clean.length * 3 / 4)
            var acc = 0
            var bits = 0
            for (c in clean) {
                val v = if (c.code < 128) REV[c.code] else -1
                require(v >= 0) { "base64" }
                acc = (acc shl 6) or v
                bits += 6
                if (bits >= 8) { bits -= 8; out.write(acc ushr bits and 255) }
            }
            return out.toByteArray()
        }
    }
}
