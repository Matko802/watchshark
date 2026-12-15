package watchshark

import io.javalin.http.Context
import java.io.File

object AuthHandlers {
    fun signup(ctx: Context) {
        val node = HandlersCommon.readJson(ctx)
        if (node == null) {
            HttpUtil.writeErr(ctx, 400, "Bad request")
            return
        }
        val u = (node.get("username")?.asText() ?: "").trim()
        val p = node.get("password")?.asText() ?: ""
        if (!Auth.validUsername(u)) {
            HttpUtil.writeErr(ctx, 400, "Username: 3-30 chars, letters/numbers/_")
            return
        }
        if (p.length < 6 || p.length > 200) {
            HttpUtil.writeErr(ctx, 400, "Password must be 6+ chars")
            return
        }
        val hh = Auth.pwHash(p)
        if (hh == null) {
            HttpUtil.writeErr(ctx, 500, "Hashing failed")
            return
        }
        var id = 0L
        var conflict = false
        synchronized(Db.lock) {
            var nusers = 0L
            Db.conn.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*) FROM users").use { rs -> if (rs.next()) nusers = rs.getLong(1) }
            }
            val role = if (nusers == 0L) "admin" else "user"
            try {
                Db.conn.prepareStatement("INSERT INTO users (username,email,password_hash,verified,verify_token,role) VALUES (?,?,?,?,?,?)").use { ps ->
                    ps.setString(1, u)
                    ps.setString(2, "")
                    ps.setString(3, hh)
                    ps.setInt(4, 1)
                    ps.setNull(5, java.sql.Types.VARCHAR)
                    ps.setString(6, role)
                    ps.executeUpdate()
                }
                id = Db.lastInsertId()
            } catch (ex: Exception) {
                if (ex.message.orEmpty().contains("UNIQUE constraint")) conflict = true
            }
        }
        if (conflict || id == 0L) {
            if (conflict) HttpUtil.writeErr(ctx, 409, "Username already taken")
            else HttpUtil.writeErr(ctx, 500, "Signup failed")
            return
        }
        val tip = newTotp(id)
        val uri = Auth.totpUri(u, tip.first)
        HandlersCommon.setAuthCookie(ctx, id, u)
        HttpUtil.writeJson(
            ctx, 200, mapOf(
                "ok" to true,
                "user" to mapOf("id" to id, "username" to u),
                "totp_secret" to tip.first,
                "totp_uri" to uri,
                "totp_qr" to Auth.qrSvg(uri),
                "recovery_codes" to tip.second
            )
        )
    }

    private fun newRecoveryCodes(uid: Long): List<String> {
        val codes = (1..8).map { Auth.recoveryCode() }
        synchronized(Db.lock) {
            Db.conn.prepareStatement("DELETE FROM recovery_codes WHERE user_id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeUpdate()
            }
            for (c in codes) {
                Db.conn.prepareStatement("INSERT INTO recovery_codes (user_id,code_hash,used) VALUES (?,?,0)").use { ps ->
                    ps.setLong(1, uid)
                    ps.setString(2, Auth.recoveryHash(c))
                    ps.executeUpdate()
                }
            }
        }
        return codes
    }

    private fun newTotp(uid: Long): Pair<String, List<String>> {
        val secret = Auth.totpSecret()
        synchronized(Db.lock) {
            Db.conn.prepareStatement("UPDATE users SET totp_secret=?,totp_enabled=0 WHERE id=?").use { ps ->
                ps.setString(1, secret)
                ps.setLong(2, uid)
                ps.executeUpdate()
            }
        }
        return Pair(secret, newRecoveryCodes(uid))
    }

    fun verifySecondFactor(uid: Long, rawCode: String): Boolean {
        val code = rawCode.trim()
        if (code.isEmpty()) return false
        var secret = ""
        var enabled = 0
        synchronized(Db.lock) {
            Db.conn.prepareStatement("SELECT totp_secret,totp_enabled FROM users WHERE id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        secret = rs.getString(1) ?: ""
                        enabled = rs.getInt(2)
                    }
                }
            }
        }
        if (enabled != 0 && secret.isNotEmpty() && Auth.verifyTotp(secret, code)) return true
        if (Auth.normalizeRecovery(code).length != 8) return false
        val h = Auth.recoveryHash(code)
        synchronized(Db.lock) {
            Db.conn.prepareStatement("UPDATE recovery_codes SET used=1 WHERE user_id=? AND code_hash=? AND used=0").use { ps ->
                ps.setLong(1, uid)
                ps.setString(2, h)
                return ps.executeUpdate() > 0
            }
        }
    }

    fun totpSetup(ctx: Context, uid: Long) {
        val node = HandlersCommon.readJson(ctx)
        var enabled = 0
        synchronized(Db.lock) {
            Db.conn.prepareStatement("SELECT totp_enabled FROM users WHERE id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeQuery().use { rs -> if (rs.next()) enabled = rs.getInt(1) }
            }
        }
        if (enabled != 0) {
            val code = node?.get("code")?.asText() ?: ""
            if (!verifySecondFactor(uid, code)) {
                HttpUtil.writeErr(ctx, 401, "Invalid authenticator or recovery code")
                return
            }
        }
        val un = Db.usernameOf(uid) ?: ""
        val secret = Auth.totpSecret()
        synchronized(Db.lock) {
            Db.conn.prepareStatement("UPDATE users SET totp_secret=?,totp_enabled=0 WHERE id=?").use { ps ->
                ps.setString(1, secret)
                ps.setLong(2, uid)
                ps.executeUpdate()
            }
        }
        val codes = newRecoveryCodes(uid)
        val uri = Auth.totpUri(un, secret)
        HttpUtil.writeJson(
            ctx, 200, mapOf(
                "ok" to true,
                "totp_secret" to secret,
                "totp_uri" to uri,
                "totp_qr" to Auth.qrSvg(uri),
                "recovery_codes" to codes
            )
        )
    }

    fun totpEnable(ctx: Context, uid: Long) {
        val node = HandlersCommon.readJson(ctx)
        val code = node?.get("code")?.asText() ?: ""
        var secret = ""
        synchronized(Db.lock) {
            Db.conn.prepareStatement("SELECT totp_secret FROM users WHERE id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeQuery().use { rs -> if (rs.next()) secret = rs.getString(1) ?: "" }
            }
        }
        if (secret.isEmpty() || !Auth.verifyTotp(secret, code)) {
            HttpUtil.writeErr(ctx, 401, "Invalid authenticator code")
            return
        }
        synchronized(Db.lock) {
            Db.conn.prepareStatement("UPDATE users SET totp_enabled=1 WHERE id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeUpdate()
            }
        }
        HttpUtil.writeJson(ctx, 200, mapOf("ok" to true))
    }

    fun recoveryRegenerate(ctx: Context, uid: Long) {
        val node = HandlersCommon.readJson(ctx)
        val code = node?.get("code")?.asText() ?: ""
        if (!verifySecondFactor(uid, code)) {
            HttpUtil.writeErr(ctx, 401, "Invalid authenticator or recovery code")
            return
        }
        val codes = newRecoveryCodes(uid)
        HttpUtil.writeJson(ctx, 200, mapOf("ok" to true, "recovery_codes" to codes))
    }

    fun login(ctx: Context) {
        val node = HandlersCommon.readJson(ctx)
        if (node == null) {
            HttpUtil.writeErr(ctx, 400, "Bad request")
            return
        }
        val l = (node.get("login")?.asText() ?: node.get("username")?.asText() ?: "").trim().lowercase()
        val pw = node.get("password")?.asText() ?: ""
        val code = node.get("code")?.asText() ?: ""
        var id = 0L
        var un = ""
        var hh = ""
        var verified = 0
        var totpOn = 0
        synchronized(Db.lock) {
            Db.conn.prepareStatement("SELECT id,username,password_hash,verified,totp_enabled FROM users WHERE lower(username)=?").use { ps ->
                ps.setString(1, l)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        id = rs.getLong(1)
                        un = rs.getString(2) ?: ""
                        hh = rs.getString(3) ?: ""
                        verified = rs.getInt(4)
                        totpOn = rs.getInt(5)
                    } else {
                        id = 0
                    }
                }
            }
        }
        if (id == 0L || !Auth.pwVerify(pw, hh)) {
            HttpUtil.writeErr(ctx, 401, "Wrong username or password")
            return
        }
        if (verified == 0) {
            HttpUtil.writeErr(ctx, 403, "Waiting for admin approval")
            return
        }
        if (totpOn != 0) {
            if (code.isBlank()) {
                HttpUtil.writeJson(ctx, 401, mapOf("error" to "Authenticator code required", "totp_required" to true))
                return
            }
            if (!verifySecondFactor(id, code)) {
                HttpUtil.writeJson(ctx, 401, mapOf("error" to "Invalid authenticator or recovery code", "totp_required" to true))
                return
            }
        }
        HandlersCommon.setAuthCookie(ctx, id, un)
        val st = Auth.getBanState(id)
        HttpUtil.writeJson(
            ctx, 200, mapOf(
                "ok" to true,
                "user" to mapOf("id" to id, "username" to un, "totp_enabled" to (totpOn != 0)),
                "banned" to st.banned, "ban_days_left" to st.daysLeft, "ban_reason" to st.reason,
                "deleted" to st.deleted, "deleted_reason" to st.delReason
            )
        )
    }

    fun logout(ctx: Context) {
        HandlersCommon.clearAuthCookie(ctx)
        HttpUtil.writeJson(ctx, 200, mapOf("ok" to true))
    }

    fun forgot(ctx: Context) {
        val node = HandlersCommon.readJson(ctx)
        if (node == null) {
            HttpUtil.writeErr(ctx, 400, "Bad request")
            return
        }
        val u = (node.get("username")?.asText() ?: node.get("login")?.asText() ?: "").trim().lowercase()
        val code = node.get("code")?.asText() ?: ""
        val password = node.get("password")?.asText() ?: ""
        if (u.isEmpty() || code.isBlank()) {
            HttpUtil.writeErr(ctx, 400, "Username and verification code are required")
            return
        }
        if (password.length < 6 || password.length > 200) {
            HttpUtil.writeErr(ctx, 400, "Password must be 6+ chars")
            return
        }
        var matched = 0L
        synchronized(Db.lock) {
            var uid = 0L
            Db.conn.prepareStatement("SELECT id FROM users WHERE lower(username)=? AND verified=1 LIMIT 1").use { ps ->
                ps.setString(1, u)
                ps.executeQuery().use { rs -> if (rs.next()) uid = rs.getLong(1) }
            }
            if (uid != 0L && verifySecondFactor(uid, code)) matched = uid
        }
        if (matched == 0L) {
            HttpUtil.writeErr(ctx, 401, "Invalid username or verification code")
            return
        }
        val hh = Auth.pwHash(password)
        if (hh == null) {
            HttpUtil.writeErr(ctx, 500, "Hashing failed")
            return
        }
        synchronized(Db.lock) {
            Db.conn.prepareStatement("UPDATE users SET password_hash=?, verified=1 WHERE id=?").use { ps ->
                ps.setString(1, hh)
                ps.setLong(2, matched)
                ps.executeUpdate()
            }
        }
        HttpUtil.writeJson(ctx, 200, mapOf("ok" to true))
    }

    fun change(ctx: Context, uid: Long) {
        val node = HandlersCommon.readJson(ctx)
        if (node == null) {
            HttpUtil.writeErr(ctx, 400, "Bad request")
            return
        }
        val current = node.get("current")?.asText() ?: ""
        val password = node.get("password")?.asText() ?: ""
        if (password.length < 6 || password.length > 200) {
            HttpUtil.writeErr(ctx, 400, "Password must be 6+ chars")
            return
        }
        var ok = false
        synchronized(Db.lock) {
            var hh = ""
            var found = false
            Db.conn.prepareStatement("SELECT password_hash FROM users WHERE id=?").use { ps ->
                ps.setLong(1, uid)
                ps.executeQuery().use { rs -> if (rs.next()) { hh = rs.getString(1) ?: ""; found = true } }
            }
            if (found && Auth.pwVerify(current, hh)) {
                val nh = Auth.pwHash(password)
                if (nh != null) {
                    Db.conn.prepareStatement("UPDATE users SET password_hash=? WHERE id=?").use { ps ->
                        ps.setString(1, nh); ps.setLong(2, uid)
                        if (ps.executeUpdate() > 0) ok = true
                    }
                }
            }
        }
        if (!ok) {
            HttpUtil.writeErr(ctx, 401, "Wrong current password")
            return
        }
        HttpUtil.writeJson(ctx, 200, mapOf("ok" to true))
    }

    fun username(ctx: Context, uid: Long) {
        val node = HandlersCommon.readJson(ctx)
        if (node == null) {
            HttpUtil.writeErr(ctx, 400, "Bad request")
            return
        }
        val u = (node.get("username")?.asText() ?: "").trim()
        if (!Auth.validUsername(u)) {
            HttpUtil.writeErr(ctx, 400, "Username: 3-30 chars, letters/numbers/_")
            return
        }
        var conflict = false
        var ok = false
        synchronized(Db.lock) {
            try {
                Db.conn.prepareStatement("UPDATE users SET username=? WHERE id=?").use { ps ->
                    ps.setString(1, u); ps.setLong(2, uid)
                    if (ps.executeUpdate() > 0) ok = true
                }
            } catch (ex: Exception) {
                if (ex.message.orEmpty().contains("UNIQUE constraint")) conflict = true
            }
        }
        if (conflict) {
            HttpUtil.writeErr(ctx, 409, "Username already taken")
            return
        }
        if (!ok) {
            HttpUtil.writeErr(ctx, 500, "Change failed")
            return
        }
        HttpUtil.writeJson(ctx, 200, mapOf("ok" to true))
    }

    fun notifSet(ctx: Context, uid: Long) {
        val node = HandlersCommon.readJson(ctx) ?: return
        val uploadsNode = node.get("uploads") ?: return
        if (!uploadsNode.isBoolean) return
        val on = if (uploadsNode.asBoolean()) 1 else 0
        synchronized(Db.lock) {
            Db.conn.prepareStatement("UPDATE users SET notify_uploads=? WHERE id=?").use { ps ->
                ps.setInt(1, on); ps.setLong(2, uid); ps.executeUpdate()
            }
        }
        HttpUtil.writeJson(ctx, 200, mapOf("ok" to true))
    }

    fun me(ctx: Context) {
        val (id, un, ok) = HandlersCommon.authUser(ctx)
        if (!ok) {
            HttpUtil.writeJson(ctx, 200, mapOf("user" to null))
            return
        }
        var avatar: String? = null
        var notif = 0
        var since = ""
        var totpOn = 0
        var codesLeft = 0
        var iat = 0L
        var exp = 0L
        ctx.cookie("ws_token")?.let { tok ->
            val parts = tok.split(".")
            if (parts.size == 3) {
                try {
                    val payload = Auth.b64urlDecStr(parts[1])
                    val c = Auth.json.readTree(payload)
                    iat = c.get("iat")?.asLong() ?: 0
                    exp = c.get("exp")?.asLong() ?: 0
                } catch (_: Exception) {}
            }
        }
        synchronized(Db.lock) {
            Db.conn.prepareStatement("SELECT avatar,notify_uploads,created_at,totp_enabled FROM users WHERE id=?").use { ps ->
                ps.setLong(1, id)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        avatar = rs.getString(1)
                        notif = rs.getInt(2)
                        since = rs.getString(3) ?: ""
                        totpOn = rs.getInt(4)
                    }
                }
            }
            Db.conn.prepareStatement("SELECT COUNT(*) FROM recovery_codes WHERE user_id=? AND used=0").use { ps ->
                ps.setLong(1, id)
                ps.executeQuery().use { rs -> if (rs.next()) codesLeft = rs.getInt(1) }
            }
        }
        val av: Any? = if (!avatar.isNullOrEmpty()) "/a/$avatar" else null
        val st = Auth.getBanState(id)
        HttpUtil.writeJson(
            ctx, 200, mapOf(
                "user" to mapOf(
                    "id" to id, "username" to un, "iat" to iat, "exp" to exp,
                    "admin" to Auth.isAdmin(id, un), "avatar" to av,
                    "notify_uploads" to (notif != 0), "since" to since,
                    "totp_enabled" to (totpOn != 0),
                    "recovery_codes_left" to codesLeft,
                    "banned" to st.banned, "ban_days_left" to st.daysLeft, "ban_reason" to st.reason,
                    "deleted" to st.deleted, "deleted_reason" to st.delReason
                )
            )
        )
    }
}
