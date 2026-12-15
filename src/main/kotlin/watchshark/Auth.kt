package watchshark

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

object Auth {
    val json = ObjectMapper().registerKotlinModule()
    private val rng = SecureRandom()
    private val b64urlEnc = Base64.getUrlEncoder().withoutPadding()
    private val b64urlDec = Base64.getUrlDecoder()

    fun b64urlDecStr(s: String): ByteArray = b64urlDec.decode(s)

    data class Claims(val sub: Long, val username: String, val iat: Long, val exp: Long)

    fun randHex(nbytes: Int): String {
        val b = ByteArray(nbytes)
        rng.nextBytes(b)
        val hex = "0123456789abcdef"
        val out = CharArray(nbytes * 2)
        for (i in b.indices) {
            val v = b[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 15]
        }
        return String(out)
    }

    fun issueToken(id: Long, username: String): String {
        val now = System.currentTimeMillis() / 1000
        val h = json.writeValueAsString(mapOf("alg" to "HS256", "typ" to "JWT"))
        val p = json.writeValueAsString(mapOf("sub" to id, "username" to username, "iat" to now, "exp" to now + 7 * 24 * 3600))
        val hs = b64urlEnc.encodeToString(h.toByteArray())
        val ps = b64urlEnc.encodeToString(p.toByteArray())
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(Config.jwtSecret.toByteArray(), "HmacSHA256"))
        mac.update("$hs.$ps".toByteArray())
        return "$hs.$ps.${b64urlEnc.encodeToString(mac.doFinal())}"
    }

    fun verifyToken(tok: String): Triple<Long, String, Boolean> {
        val parts = tok.split(".")
        if (parts.size != 3) return Triple(0, "", false)
        return try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(Config.jwtSecret.toByteArray(), "HmacSHA256"))
            mac.update("${parts[0]}.${parts[1]}".toByteArray())
            val sig = b64urlDec.decode(parts[2])
            if (!MessageDigest.isEqual(sig, mac.doFinal())) return Triple(0, "", false)
            val payload = b64urlDec.decode(parts[1])
            val node = json.readTree(payload)
            val sub = node.get("sub")?.asLong() ?: 0
            val username = node.get("username")?.asText() ?: ""
            val exp = node.get("exp")?.asLong() ?: 0
            if (exp <= System.currentTimeMillis() / 1000 || sub <= 0) return Triple(0, "", false)
            Triple(sub, username, true)
        } catch (_: Exception) {
            Triple(0, "", false)
        }
    }

    fun pwHash(pw: String): String? {
        return try {
            val salt = ByteArray(16)
            rng.nextBytes(salt)
            val spec = PBEKeySpec(pw.toCharArray(), salt, 210000, 256)
            val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val h = f.generateSecret(spec).encoded
            "pbkdf2\$210000\$${b64urlEnc.encodeToString(salt)}\$${b64urlEnc.encodeToString(h)}"
        } catch (_: Exception) {
            null
        }
    }

    fun pwVerify(pw: String, stored: String): Boolean {
        if (!stored.startsWith("pbkdf2\$")) return false
        val parts = stored.split("\$")
        if (parts.size != 4) return false
        val iters = parts[1].toIntOrNull() ?: return false
        if (iters <= 0 || iters > 2000000) return false
        return try {
            val salt = b64urlDec.decode(parts[2])
            val want = b64urlDec.decode(parts[3])
            if (want.size != 32) return false
            val spec = PBEKeySpec(pw.toCharArray(), salt, iters, 256)
            val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val got = f.generateSecret(spec).encoded
            MessageDigest.isEqual(got, want)
        } catch (_: Exception) {
            false
        }
    }

    fun randToken(n: Int): String {
        val alpha = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789"
        val b = ByteArray(n)
        try { java.security.SecureRandom().nextBytes(b) } catch (_: Exception) {}
        val out = CharArray(n)
        for (i in b.indices) out[i] = alpha[(b[i].toInt() and 0xFF) % alpha.length]
        return String(out)
    }

    fun validUsername(u: String): Boolean {
        if (u.length < 3 || u.length > 30) return false
        for (c in u) {
            if (!(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_')) return false
        }
        return true
    }

    private const val b32Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val recoveryAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun base32Encode(data: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                sb.append(b32Alphabet[(buffer shr bits) and 31])
            }
        }
        if (bits > 0) sb.append(b32Alphabet[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    fun base32Decode(s: String): ByteArray? {
        val clean = s.uppercase().filter { it in b32Alphabet }
        if (clean.isEmpty()) return null
        val out = ArrayList<Byte>()
        var buffer = 0
        var bits = 0
        for (c in clean) {
            val v = b32Alphabet.indexOf(c)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer shr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    fun totpSecret(): String {
        val b = ByteArray(20)
        rng.nextBytes(b)
        return base32Encode(b)
    }

    fun totpCode(secret: String, step: Long): String {
        val key = base32Decode(secret) ?: return ""
        val msg = ByteArray(8)
        var t = step
        for (i in 7 downTo 0) {
            msg[i] = (t and 0xFF).toByte()
            t = t ushr 8
        }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        val h = mac.doFinal(msg)
        val off = h[h.size - 1].toInt() and 0x0F
        val code = ((h[off].toInt() and 0x7F) shl 24) or
            ((h[off + 1].toInt() and 0xFF) shl 16) or
            ((h[off + 2].toInt() and 0xFF) shl 8) or
            (h[off + 3].toInt() and 0xFF)
        return (code % 1000000).toString().padStart(6, '0')
    }

    fun verifyTotp(secret: String, code: String): Boolean {
        val c = code.trim().filter { it.isDigit() }
        if (c.length != 6 || secret.isEmpty()) return false
        val step = System.currentTimeMillis() / 30000L
        for (d in -1L..1L) {
            val want = totpCode(secret, step + d)
            if (want.isNotEmpty() && MessageDigest.isEqual(want.toByteArray(), c.toByteArray())) return true
        }
        return false
    }

    fun recoveryCode(): String {
        val b = ByteArray(8)
        rng.nextBytes(b)
        val sb = StringBuilder()
        for (i in 0 until 8) {
            if (i == 4) sb.append('-')
            sb.append(recoveryAlphabet[(b[i].toInt() and 0xFF) % recoveryAlphabet.length])
        }
        return sb.toString()
    }

    fun normalizeRecovery(code: String): String =
        code.uppercase().filter { it in recoveryAlphabet }

    fun recoveryHash(code: String): String {
        val norm = normalizeRecovery(code)
        val d = MessageDigest.getInstance("SHA-256").digest(norm.toByteArray())
        val sb = StringBuilder()
        for (x in d) sb.append(String.format("%02x", x.toInt() and 0xFF))
        return sb.toString()
    }

    fun totpUri(username: String, secret: String): String {
        return "otpauth://totp/WatchShark:$username?secret=$secret&issuer=WatchShark&algorithm=SHA1&digits=6&period=30"
    }

    fun qrSvg(text: String): String {
        return try {
            val hints = mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8")
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            val w = m.width
            val h = m.height
            val sb = StringBuilder()
            sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $w $h\" shape-rendering=\"crispEdges\" role=\"img\" aria-label=\"Authenticator QR code\">")
            sb.append("<rect width=\"$w\" height=\"$h\" fill=\"#fff\"/>")
            sb.append("<path fill=\"#000\" d=\"")
            for (y in 0 until h) {
                var x = 0
                while (x < w) {
                    if (m.get(x, y)) {
                        val start = x
                        while (x < w && m.get(x, y)) x++
                        sb.append("M$start ${y}h${x - start}v1h-${x - start}z")
                    } else {
                        x++
                    }
                }
            }
            sb.append("\"/></svg>")
            sb.toString()
        } catch (_: Exception) {
            ""
        }
    }

    fun isAdmin(uid: Long, username: String): Boolean {
        val lu = username.lowercase()
        if (Config.adminUser.isNotEmpty() && lu == Config.adminUser) return true
        synchronized(Db.lock) {
            Db.conn.prepareStatement("SELECT role FROM users WHERE id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeQuery().use { rs ->
                    if (!rs.next()) return false
                    return rs.getString("role") == "admin"
                }
            }
        }
    }

    data class BanState(val banned: Boolean, val daysLeft: Double, val reason: String, val deleted: Boolean, val delReason: String)

    fun getBanState(uid: Long): BanState {
        synchronized(Db.lock) {
            Db.conn.prepareStatement("SELECT banned_until,ban_reason,deleted,deleted_reason FROM users WHERE id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeQuery().use { rs ->
                    if (!rs.next()) return BanState(false, 0.0, "", false, "")
                    val untilObj = rs.getObject("banned_until")
                    val until: Long? = (untilObj as? Number)?.toLong()
                    val breason = rs.getString("ban_reason") ?: ""
                    val del = rs.getInt("deleted")
                    val dreason = rs.getString("deleted_reason") ?: ""
                    if (del != 0) return BanState(false, 0.0, "", true, dreason)
                    val now = System.currentTimeMillis() / 1000
                    if (until != null && until > now) {
                        var dl = (until - now).toDouble() / 86400.0
                        if (until > 4102444800L) dl = -1.0
                        return BanState(true, dl, breason, false, "")
                    }
                    return BanState(false, 0.0, "", false, "")
                }
            }
        }
    }

    fun isBlockedFromUpload(uid: Long): Pair<Boolean, String> {
        val st = getBanState(uid)
        if (st.deleted) {
            return if (st.delReason.isNotEmpty()) Pair(true, "Your account has been deleted. Reason: ${st.delReason}")
            else Pair(true, "Your account has been deleted.")
        }
        if (st.banned) {
            if (st.daysLeft < 0) {
                return if (st.reason.isNotEmpty()) Pair(true, "You have been banned permanently. Reason: ${st.reason}")
                else Pair(true, "You have been banned permanently.")
            }
            val ds = "%.1f".format(st.daysLeft)
            return if (st.reason.isNotEmpty()) Pair(true, "You have been banned for $ds days. Reason: ${st.reason}")
            else Pair(true, "You have been banned for $ds days.")
        }
        return Pair(false, "")
    }
}
