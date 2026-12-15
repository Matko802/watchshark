package watchshark.duckdns.org.ui.compose

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import watchshark.duckdns.org.ui.PlatformLocal
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import watchshark.duckdns.org.*
import watchshark.duckdns.org.Res
import watchshark.duckdns.org.data.ApiClient
import watchshark.duckdns.org.data.ApiException
import watchshark.duckdns.org.data.UploadAlerts
import watchshark.duckdns.org.ui.Uikit
import watchshark.duckdns.org.ui.apiErrorMessage
import watchshark.duckdns.org.ui.httpErrorMessage
import watchshark.duckdns.org.ui.oneDec
import watchshark.duckdns.org.ui.optStr

private data class TotpSetupInfo(
    val secret: String,
    val uri: String,
    val qr: String,
    val codes: List<String>
)

@Composable
private fun QrSvgView(svg: String, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val dims = Regex("viewBox=\"0 0 (\\d+) (\\d+)\"").find(svg)
    val w = dims?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
    val h = dims?.groupValues?.get(2)?.toFloatOrNull() ?: 0f
    val runs = Regex("M(\\d+) (\\d+)h(\\d+)v1h-\\d+z").findAll(svg).map {
        Triple(it.groupValues[1].toFloat(), it.groupValues[2].toFloat(), it.groupValues[3].toFloat())
    }.toList()
    Canvas(modifier = modifier.size(size)) {
        if (w <= 0f || h <= 0f) return@Canvas
        val sx = this.size.width / w
        val sy = this.size.height / h
        drawRect(Color.White, Offset.Zero, Size(this.size.width, this.size.height))
        for (r in runs) {
            drawRect(Color.Black, Offset(r.first * sx, r.second * sy), Size(r.third * sx, sy))
        }
    }
}

@Composable
fun AuthScreen(
    onAuthComplete: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = PlatformLocal.app
    val scope = rememberCoroutineScope()
    var modeLogin by remember { mutableStateOf(true) }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showPw by remember { mutableStateOf(false) }
    var needsCode by remember { mutableStateOf(false) }
    var loginCode by remember { mutableStateOf("") }
    var setupInfo by remember { mutableStateOf<TotpSetupInfo?>(null) }
    var setupCode by remember { mutableStateOf("") }
    var setupVerified by remember { mutableStateOf(false) }
    var setupErr by remember { mutableStateOf("") }
    var setupBusy by remember { mutableStateOf(false) }

    fun parseSetup(res: kotlinx.serialization.json.JsonObject): TotpSetupInfo? {
        val secret = res.optStr("totp_secret") ?: return null
        val codes = (res["recovery_codes"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            .orEmpty()
        return TotpSetupInfo(secret, res.optStr("totp_uri") ?: "", res.optStr("totp_qr") ?: "", codes)
    }
    fun validHandle(v: String): Boolean {
        return Regex("^[A-Za-z0-9_]{3,30}$").matches(v.trim())
    }

    fun afterAuth() {
        scope.launch {
            try {
                val me = ApiClient.api.me().user
                if (me == null) {
                    err = "Login failed"
                    return@launch
                }
                if (me.deleted) {
                    err = "Your account has been deleted." +
                        (me.deleted_reason?.let { "\nReason: $it" } ?: "")
                    ApiClient.clearSession()
                    return@launch
                }
                if (me.banned) {
                    val days = if (me.ban_days_left < 0) "permanently"
                    else "for ${oneDec(me.ban_days_left.toDouble())} days"
                    err = "You have been banned $days." +
                        (me.ban_reason?.let { "\nReason: $it" } ?: "")
                    return@launch
                }
                if (!me.totp_enabled) {
                    try {
                        val sres = ApiClient.api.totpSetup(mapOf("code" to ""))
                        val info = parseSetup(sres)
                        if (info != null) {
                            setupInfo = info
                            setupCode = ""
                            setupVerified = false
                            setupErr = ""
                            return@launch
                        }
                    } catch (_: Exception) {
                    }
                }
                UploadAlerts.ensureScheduled(context)
                onAuthComplete(true)
            } catch (e: Exception) {
                err = httpErrorMessage(e)
            }
        }
    }

    fun doLogin() {
        if (busy) return
        if (login.trim().isEmpty() || password.isEmpty()) {
            err = "Enter username and password"
            return
        }
        if (needsCode && loginCode.trim().isEmpty()) {
            err = "Enter the 6-digit code from your authenticator app"
            return
        }
        busy = true
        err = ""
        scope.launch {
            try {
                val payload = mutableMapOf<String, String>("login" to login.trim(), "password" to password)
                if (needsCode) payload["code"] = loginCode.trim()
                val res = ApiClient.api.login(payload)
                if (res.optStr("error") != null) {
                    err = res.optStr("error") ?: "Request failed"
                    return@launch
                }
                needsCode = false
                loginCode = ""
                afterAuth()
            } catch (e: Exception) {
                val body = (e as? ApiException)?.serverBody
                val required = if (!body.isNullOrEmpty()) {
                    try {
                        val el = Json.parseToJsonElement(body).jsonObject["totp_required"]
                        (el as? JsonPrimitive)?.content == "true"
                    } catch (_: Exception) {
                        false
                    }
                } else false
                if (required) {
                    val hadCode = needsCode && loginCode.trim().isNotEmpty()
                    needsCode = true
                    err = if (hadCode) "Invalid authenticator or recovery code" else "Enter the 6-digit code from your authenticator app"
                } else {
                    err = httpErrorMessage(e)
                }
            } finally {
                busy = false
            }
        }
    }

    fun doSignup() {
        if (busy) return
        if (!validHandle(username)) {
            err = "Username needs 3-30 letters, numbers or _"
            return
        }
        if (password.length < 6) {
            err = "Password needs 6+ characters"
            return
        }
        busy = true
        err = ""
        scope.launch {
            try {
                val res = ApiClient.api.signup(
                    mapOf("username" to username.trim(), "password" to password),
                )
                if (res.optStr("error") != null) {
                    err = res.optStr("error") ?: "Request failed"
                    return@launch
                }
                if (res.optStr("verify") != null) {
                    err = "Account created, waiting for admin approval."
                    modeLogin = true
                } else {
                    val info = parseSetup(res)
                    if (info != null) {
                        setupInfo = info
                        setupCode = ""
                        setupVerified = false
                        setupErr = ""
                    } else {
                        afterAuth()
                    }
                }
            } catch (e: Exception) {
                err = apiErrorMessage(e)
            } finally {
                busy = false
            }
        }
    }

    val si = setupInfo
    if (si != null) {
        Column(
            modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!setupVerified) {
                Text("Set up your authenticator", style = MaterialTheme.typography.headlineMedium)
                Text("Scan this QR code with an authenticator app (Google Authenticator, Ente Auth, Aegis...). It will show a 6-digit code that changes every 30 seconds.")
                if (si.qr.isNotEmpty()) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        QrSvgView(si.qr, 220.dp)
                    }
                }
                Text("Can't scan? Enter this setup key manually:", style = MaterialTheme.typography.bodyMedium)
                Text(si.secret, style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = setupCode,
                    onValueChange = { setupCode = it.filter { ch -> ch.isDigit() }.take(6) },
                    label = { Text("6-digit code from your app") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (setupErr.isNotEmpty()) {
                    Text(setupErr, color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = {
                        if (setupBusy) return@Button
                        if (setupCode.length != 6) {
                            setupErr = "Enter the 6-digit code from your authenticator app"
                            return@Button
                        }
                        setupBusy = true
                        setupErr = ""
                        scope.launch {
                            try {
                                val r = ApiClient.api.totpEnable(mapOf("code" to setupCode))
                                if (r.optStr("error") != null) {
                                    setupErr = r.optStr("error") ?: "Invalid code"
                                } else {
                                    setupVerified = true
                                }
                            } catch (e: Exception) {
                                setupErr = httpErrorMessage(e)
                            } finally {
                                setupBusy = false
                            }
                        }
                    },
                    enabled = !setupBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (setupBusy) "Verifying…" else "Verify and enable")
                }
                TextButton(onClick = { setupInfo = null; setupCode = ""; setupErr = ""; onAuthComplete(true) }) {
                    Text("Set up later")
                }
            } else {
                Text("Save your recovery codes", style = MaterialTheme.typography.headlineMedium)
                Text("These 8 one-time codes are your backup if you lose your authenticator app. Each code works once. They will not be shown again:")
                si.codes.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                Button(
                    onClick = {
                        setupInfo = null
                        setupVerified = false
                        afterAuth()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("I saved my codes — continue")
                }
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (modeLogin) "Log in" else "Create account",
            style = MaterialTheme.typography.headlineMedium,
        )
        AnimatedContent(targetState = modeLogin, label = "authMode") { loginMode ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!loginMode) {
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username (letters, numbers, _)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = if (loginMode) login else password,
            onValueChange = { if (loginMode) login = it else password = it },
            label = { Text(if (loginMode) "Username" else "Password (6+ chars)") },
            singleLine = true,
            visualTransformation = if (loginMode || showPw) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                if (!loginMode) {
                    IconButton(onClick = { showPw = !showPw }) {
                        Icon(
                            painterResource(if (showPw) Res.drawable.ic_visibility_off else Res.drawable.ic_visibility),
                            contentDescription = if (showPw) "Hide password" else "Show password"
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (loginMode) {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPw = !showPw }) {
                        Icon(
                            painterResource(if (showPw) Res.drawable.ic_visibility_off else Res.drawable.ic_visibility),
                            contentDescription = if (showPw) "Hide password" else "Show password"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (needsCode) {
                OutlinedTextField(
                    value = loginCode,
                    onValueChange = { loginCode = it.trim().take(20) },
                    label = { Text("Authenticator or recovery code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        AnimatedVisibility(
            visible = err.isNotEmpty(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
            label = "authError",
        ) {
            Text(err, color = MaterialTheme.colorScheme.error)
        }
        Button(
            onClick = { if (loginMode) doLogin() else doSignup() },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (busy) "Please wait…" else if (loginMode) (if (needsCode) "Verify" else "Log in") else "Create account")
        }
        TextButton(onClick = { modeLogin = !modeLogin; err = ""; needsCode = false; loginCode = "" }) {
            Text(if (loginMode) "Create account" else "Log in")
        }
        if (loginMode) {
            TextButton(onClick = {
                try {
                    Uikit.openUrl(ApiClient.BASE_URL.trimEnd('/') + "/forgot")
                } catch (e: Exception) {
                    err = apiErrorMessage(e)
                }
            }) {
                Text("Forgot password?")
            }
        }
        TextButton(onClick = { onAuthComplete(false) }) {
            Text("Continue as guest")
        }
        }
        }
    }
}
