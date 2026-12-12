package com.lgremote.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences("lg_remote", MODE_PRIVATE) }
    private var tvIp = ""
    private var controlSocket: WebSocketClient? = null
    private var pointerSocket: WebSocketClient? = null
    private var connected = false
    private var pairingAccepted = false
    @Volatile private var fallbackStarted = false
    private val requestIds = AtomicInteger(1)

    private lateinit var status: TextView
    private lateinit var ipInput: EditText
    private lateinit var connectButton: Button
    private lateinit var logView: TextView

    private val manifest = JSONObject().apply {
        put("manifestVersion", 1)
        put("appVersion", "2.0")
        put("appId", "com.lgremote.app")
        put("appName", "LG Remote")
        put("permissions", org.json.JSONArray().apply {
            put("CONTROL_AUDIO")
            put("CONTROL_POWER")
            put("CONTROL_MOUSE_AND_KEYBOARD")
            put("READ_NETWORK_STATE")
            put("READ_TV_CURRENT_TIME")
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildInterface()
        ipInput.setText(prefs.getString("last_ip", ""))
        updateStatus("Disconnected")
    }

    private fun buildInterface() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(12), dp(18), dp(18))
            setBackgroundColor(Color.rgb(20, 20, 20))
        }
        val scroll = ScrollView(this).apply { addView(page) }

        val title = TextView(this).apply {
            text = "LG  •  REMOTE"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            letterSpacing = 0.12f
            setPadding(0, dp(8), 0, dp(12))
        }
        page.addView(title, matchWrap())

        status = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, dp(10))
        }
        page.addView(status, matchWrap())

        val connectionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        ipInput = EditText(this).apply {
            hint = "TV IP address (e.g. 192.168.1.50)"
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(dp(12), 0, dp(12), 0)
            background = rounded(Color.rgb(48, 48, 48), dp(10))
        }
        connectionRow.addView(ipInput, LinearLayout.LayoutParams(0, dp(48), 1f))
        connectButton = makeButton("CONNECT", Color.rgb(190, 25, 32), 13f) {
            if (connected || controlSocket?.isOpen == true) disconnect()
            else connect()
        }
        val connectLp = LinearLayout.LayoutParams(dp(112), dp(48)).apply { leftMargin = dp(8) }
        connectionRow.addView(connectButton, connectLp)
        page.addView(connectionRow, matchWrap())
        addGap(page, 18)

        // Top system keys
        val powerRow = row(page)
        powerRow.addView(makeButton("⏻", Color.rgb(190, 25, 32), 25f) { sendPointerKey("POWER") },
            LinearLayout.LayoutParams(dp(72), dp(58)))
        powerRow.addView(makeButton("SETTINGS", Color.rgb(65, 65, 65), 12f) { sendPointerKey("SETTINGS") },
            LinearLayout.LayoutParams(dp(104), dp(48)).apply { leftMargin = dp(16) })
        powerRow.addView(makeButton("INPUT", Color.rgb(65, 65, 65), 12f) { sendPointerKey("INPUT") },
            LinearLayout.LayoutParams(dp(82), dp(48)).apply { leftMargin = dp(8) })
        addGap(page, 14)

        // Volume / channel rocker style controls
        val rocker = row(page)
        rocker.addView(rockerColumn(page, "VOL", "VOL+", "VOL-", { ssap("ssap://audio/volumeUp") }, { ssap("ssap://audio/volumeDown") }))
        rocker.addView(rockerColumn(page, "CH", "CH+", "CH-", { sendPointerKey("CHANNELUP") }, { sendPointerKey("CHANNELDOWN") }),
            LinearLayout.LayoutParams(dp(104), LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(18) })
        rocker.addView(makeButton("MUTE", Color.rgb(80, 80, 80), 12f) { sendPointerKey("MUTE") },
            LinearLayout.LayoutParams(dp(76), dp(48)).apply { leftMargin = dp(12) })
        addGap(page, 20)

        // Direction pad
        val dpad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        dpad.addView(makeButton("▲", Color.rgb(58, 58, 58), 21f) { sendPointerKey("UP") },
            LinearLayout.LayoutParams(dp(70), dp(54)))
        val middle = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        middle.addView(makeButton("◀", Color.rgb(58, 58, 58), 21f) { sendPointerKey("LEFT") },
            LinearLayout.LayoutParams(dp(70), dp(58)))
        middle.addView(makeButton("OK", Color.rgb(190, 25, 32), 15f) { sendPointerKey("ENTER") },
            LinearLayout.LayoutParams(dp(70), dp(58)).apply { leftMargin = dp(4); rightMargin = dp(4) })
        middle.addView(makeButton("▶", Color.rgb(58, 58, 58), 21f) { sendPointerKey("RIGHT") },
            LinearLayout.LayoutParams(dp(70), dp(58)))
        dpad.addView(middle)
        dpad.addView(makeButton("▼", Color.rgb(58, 58, 58), 21f) { sendPointerKey("DOWN") },
            LinearLayout.LayoutParams(dp(70), dp(54)))
        page.addView(dpad, matchWrap())
        addGap(page, 16)

        val nav = row(page)
        nav.addView(makeButton("BACK", Color.rgb(70, 70, 70), 13f) { sendPointerKey("BACK") },
            LinearLayout.LayoutParams(dp(112), dp(46)))
        nav.addView(makeButton("HOME", Color.rgb(70, 70, 70), 13f) { sendPointerKey("HOME") },
            LinearLayout.LayoutParams(dp(112), dp(46)).apply { leftMargin = dp(14) })
        addGap(page, 18)

        val digits = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val nums = listOf(listOf("1","2","3"), listOf("4","5","6"), listOf("7","8","9"))
        nums.forEach { line ->
            val r = row(digits)
            line.forEach { n ->
                r.addView(makeButton(n, Color.rgb(52, 52, 52), 16f) { sendPointerKey(n) },
                    LinearLayout.LayoutParams(dp(58), dp(48)).apply { leftMargin = dp(4); rightMargin = dp(4) })
            }
        }
        val zeroRow = row(digits)
        zeroRow.addView(makeButton("0", Color.rgb(52, 52, 52), 16f) { sendPointerKey("0") },
            LinearLayout.LayoutParams(dp(58), dp(48)))
        page.addView(digits, matchWrap())
        page.addView(zeroRow, matchWrap())

        addGap(page, 14)
        logView = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.LTGRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = rounded(Color.rgb(30, 30, 30), dp(8))
            text = "Ready"
        }
        page.addView(logView, matchWrap())
        setContentView(scroll)
    }

    private fun rockerColumn(parent: LinearLayout, label: String, plus: String, minus: String, onPlus: () -> Unit, onMinus: () -> Unit): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        col.addView(TextView(this).apply {
            text = label; textSize = 11f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }, matchWrap())
        col.addView(makeButton(plus, Color.rgb(55, 85, 130), 12f, onPlus),
            LinearLayout.LayoutParams(dp(78), dp(42)).apply { topMargin = dp(4) })
        col.addView(makeButton(minus, Color.rgb(55, 85, 130), 12f, onMinus),
            LinearLayout.LayoutParams(dp(78), dp(42)).apply { topMargin = dp(4) })
        return col
    }

    private fun connect() {
        val ip = ipInput.text.toString().trim()
        if (!ip.matches(Regex("""^(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)$"""))) {
            updateStatus("Enter a valid TV IP address")
            return
        }
        tvIp = ip
        fallbackStarted = false
        pairingAccepted = false
        prefs.edit().putString("last_ip", ip).apply()
        closeSockets()
        updateStatus("Connecting to $tvIp…")
        appendLog("Trying secure webOS connection (port 3001)")
        openControlSocket(URI("wss://$tvIp:3001"), true)
    }

    private fun openControlSocket(uri: URI, secure: Boolean) {
        val socket = object : WebSocketClient(uri) {
            override fun onOpen(handshakedata: ServerHandshake?) {
                runOnUiThread {
                    appendLog("WebSocket open; registering")
                    updateStatus("Waiting for TV authorization…")
                }
                val payload = JSONObject().apply {
                    put("forcePairing", false)
                    put("pairingType", "PROMPT")
                    put("manifest", manifest)
                    val key = prefs.getString("client_key_$tvIp", null)
                    if (!key.isNullOrBlank()) put("client-key", key)
                }
                send(JSONObject().apply {
                    put("type", "register")
                    put("id", "register_0")
                    put("payload", payload)
                }.toString())
            }

            override fun onMessage(message: String?) {
                if (message.isNullOrBlank()) return
                try {
                    val json = JSONObject(message)
                    val type = json.optString("type")
                    val id = json.optString("id")
                    val payload = json.optJSONObject("payload") ?: JSONObject()
                    when (type) {
                        "registered" -> {
                            val key = payload.optString("client-key", "")
                            if (key.isNotBlank()) prefs.edit().putString("client_key_$tvIp", key).apply()
                            pairingAccepted = true
                            connected = true
                            runOnUiThread {
                                updateStatus("Connected ✓")
                                connectButton.text = "DISCONNECT"
                                appendLog("TV registered. Opening remote-control channel…")
                            }
                            requestPointerSocket()
                        }
                        "pairing" -> runOnUiThread { updateStatus("Accept the request on your TV…") }
                        "response" -> {
                            if (id == "register_0" && payload.optString("pairingType") == "PROMPT") {
                                runOnUiThread { updateStatus("Accept the request on your TV…") }
                            } else if (payload.has("socketPath")) {
                                openPointerSocket(payload.optString("socketPath"))
                            } else if (payload.has("returnValue") && !payload.optBoolean("returnValue", true)) {
                                runOnUiThread { appendLog("TV rejected request: ${payload.optString("errorText")}") }
                            }
                        }
                        "error" -> {
                            val errorText = payload.optString("errorText", payload.toString())
                            runOnUiThread {
                                appendLog("TV error: $errorText")
                                updateStatus("TV returned an error")
                            }
                            if (!pairingAccepted && secure && !fallbackStarted) fallbackToPlain()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { appendLog("Could not read TV response: ${e.message}") }
                }
            }

            override fun onClose(code: Int, reason: String?, remote: Boolean) {
                runOnUiThread {
                    connected = false
                    pointerSocket = null
                    connectButton.text = "CONNECT"
                    updateStatus("Disconnected")
                    appendLog("Connection closed: $code ${reason ?: ""}")
                }
                if (!pairingAccepted && secure && !fallbackStarted) fallbackToPlain()
            }

            override fun onError(ex: Exception?) {
                runOnUiThread { appendLog("Connection error: ${ex?.message ?: "unknown"}") }
                if (!pairingAccepted && secure && !fallbackStarted) fallbackToPlain()
                else runOnUiThread { updateStatus("Connection error") }
            }
        }
        if (secure) socket.setSocketFactory(trustingSocketFactory())
        controlSocket = socket
        try { socket.connect() } catch (e: Exception) {
            appendLog("Could not start connection: ${e.message}")
            if (secure) fallbackToPlain()
        }
    }

    @Synchronized
    private fun fallbackToPlain() {
        if (pairingAccepted || fallbackStarted) return
        fallbackStarted = true
        runOnUiThread {
            appendLog("Secure connection unavailable; trying legacy port 3000")
            updateStatus("Trying compatibility connection…")
        }
        try {
            controlSocket?.close()
        } catch (_: Exception) {}
        val plain = object : WebSocketClient(URI("ws://$tvIp:3000")) {
            override fun onOpen(handshakedata: ServerHandshake?) {
                runOnUiThread { appendLog("Compatibility socket open; registering") }
                val payload = JSONObject().apply {
                    put("forcePairing", false)
                    put("pairingType", "PROMPT")
                    put("manifest", manifest)
                    val key = prefs.getString("client_key_$tvIp", null)
                    if (!key.isNullOrBlank()) put("client-key", key)
                }
                send(JSONObject().put("type", "register").put("id", "register_0").put("payload", payload).toString())
            }
            override fun onMessage(message: String?) { handlePlainMessage(message) }
            override fun onClose(code: Int, reason: String?, remote: Boolean) {
                runOnUiThread { connected = false; connectButton.text = "CONNECT"; updateStatus("Disconnected"); appendLog("Socket closed: $reason") }
            }
            override fun onError(ex: Exception?) {
                runOnUiThread { updateStatus("Connection error"); appendLog("Compatibility error: ${ex?.message}") }
            }
        }
        controlSocket = plain
        try { plain.connect() } catch (e: Exception) { runOnUiThread { appendLog("Fallback failed: ${e.message}") } }
    }

    private fun handlePlainMessage(message: String?) {
        if (message.isNullOrBlank()) return
        try {
            val json = JSONObject(message)
            val payload = json.optJSONObject("payload") ?: JSONObject()
            when (json.optString("type")) {
                "registered" -> {
                    val key = payload.optString("client-key", "")
                    if (key.isNotBlank()) prefs.edit().putString("client_key_$tvIp", key).apply()
                    pairingAccepted = true
                    connected = true
                    runOnUiThread { updateStatus("Connected ✓"); connectButton.text = "DISCONNECT"; appendLog("TV registered") }
                    requestPointerSocket()
                }
                "pairing" -> runOnUiThread { updateStatus("Accept the request on your TV…") }
                "response" -> {
                    if (json.optString("id") == "register_0") {
                        runOnUiThread { updateStatus("Waiting for TV authorization…") }
                    } else if (payload.has("socketPath")) {
                        openPointerSocket(payload.optString("socketPath"))
                    }
                }
                "error" -> runOnUiThread { updateStatus("TV returned an error"); appendLog(payload.optString("errorText", payload.toString())) }
            }
        } catch (e: Exception) { runOnUiThread { appendLog("Response parse error: ${e.message}") } }
    }

    private fun requestPointerSocket() {
        val frame = JSONObject().apply {
            put("type", "request")
            put("id", "pointer_${requestIds.getAndIncrement()}")
            put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket")
        }
        controlSocket?.let { if (it.isOpen) it.send(frame.toString()) }
    }

    private fun openPointerSocket(socketPath: String) {
        val uri = try {
            when {
                socketPath.startsWith("ws://") || socketPath.startsWith("wss://") -> URI(socketPath)
                socketPath.startsWith("/") -> URI("wss://$tvIp:3001$socketPath")
                else -> URI("wss://$tvIp:3001/$socketPath")
            }
        } catch (e: Exception) {
            runOnUiThread { appendLog("Invalid pointer socket address: ${e.message}") }
            return
        }
        val pointer = object : WebSocketClient(uri) {
            override fun onOpen(handshakedata: ServerHandshake?) {
                runOnUiThread { appendLog("Remote-control channel ready") }
            }
            override fun onMessage(message: String?) {
                if (!message.isNullOrBlank()) runOnUiThread { appendLog("Pointer: $message") }
            }
            override fun onClose(code: Int, reason: String?, remote: Boolean) {
                runOnUiThread { appendLog("Remote-control channel closed: ${reason ?: code}") }
            }
            override fun onError(ex: Exception?) {
                runOnUiThread { appendLog("Remote-control channel error: ${ex?.message}") }
            }
        }
        if (uri.scheme == "wss") pointer.setSocketFactory(trustingSocketFactory())
        pointerSocket = pointer
        try { pointer.connect() } catch (e: Exception) {
            runOnUiThread { appendLog("Pointer connection failed: ${e.message}") }
        }
    }

    private fun sendPointerKey(key: String) {
        val socket = pointerSocket
        if (socket == null || !socket.isOpen) {
            appendLog("Remote-control channel is not ready yet")
            return
        }
        try {
            socket.send("type:button\nname:$key\n\n")
            appendLog("Sent $key")
        } catch (e: Exception) {
            appendLog("Could not send $key: ${e.message}")
        }
    }

    private fun ssap(uri: String) {
        val socket = controlSocket
        if (socket == null || !socket.isOpen) {
            appendLog("Connect to the TV first")
            return
        }
        val frame = JSONObject().apply {
            put("type", "request")
            put("id", "cmd_${requestIds.getAndIncrement()}")
            put("uri", uri)
        }
        try { socket.send(frame.toString()); appendLog("Sent command") }
        catch (e: Exception) { appendLog("Command failed: ${e.message}") }
    }

    private fun disconnect() {
        fallbackStarted = true
        closeSockets()
        connected = false
        pairingAccepted = false
        connectButton.text = "CONNECT"
        updateStatus("Disconnected")
        appendLog("Disconnected by user")
    }

    private fun closeSockets() {
        try { pointerSocket?.close() } catch (_: Exception) {}
        try { controlSocket?.close() } catch (_: Exception) {}
        pointerSocket = null
        controlSocket = null
    }

    private fun trustingSocketFactory() = try {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<java.security.cert.X509Certificate>()
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
        })
        SSLContext.getInstance("TLS").apply { init(null, trustAll, java.security.SecureRandom()) }.socketFactory
    } catch (e: Exception) {
        throw IllegalStateException("Could not initialize TLS: ${e.message}")
    }

    private fun makeButton(label: String, color: Int, size: Float, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = size
            isAllCaps = false
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(color, dp(18))
            stateListAnimator = null
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { action() }
        }

    private fun row(parent: LinearLayout) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        parent.addView(this, matchWrap())
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        setStroke(dp(1), Color.rgb(95, 95, 95))
    }

    private fun addGap(parent: LinearLayout, height: Int) {
        parent.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun updateStatus(message: String) {
        status.text = message
        status.setTextColor(
            when {
                message.contains("Connected") -> Color.rgb(90, 210, 120)
                message.contains("error", true) || message.contains("returned", true) -> Color.rgb(255, 100, 100)
                message.contains("Waiting") || message.contains("Accept") || message.contains("Trying") -> Color.rgb(255, 190, 80)
                else -> Color.LTGRAY
            }
        )
    }

    private fun appendLog(message: String) {
        runOnUiThread {
            val old = logView.text.toString().take(1800)
            logView.text = "$message\n$old"
        }
    }

    override fun onDestroy() {
        closeSockets()
        super.onDestroy()
    }
}
