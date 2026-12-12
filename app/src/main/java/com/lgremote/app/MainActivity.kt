package com.lgremote.app

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("lg_remote", MODE_PRIVATE) }
    private var controlSocket: WebSocketClient? = null
    private var pointerSocket: WebSocketClient? = null
    private var currentIp = ""
    private lateinit var ipField: EditText
    private lateinit var status: TextView
    private lateinit var connectButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(22, 18, 22, 24)
        }
        val scroller = ScrollView(this)
        val heading = TextView(this).apply {
            text = "LG Remote"
            textSize = 26f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 18)
        }
        ipField = EditText(this).apply {
            hint = "IP تلویزیون، مثال 192.168.1.50"
            setSingleLine(true)
            setText(prefs.getString("last_ip", "192.168.1.50"))
        }
        connectButton = Button(this).apply {
            text = "اتصال به تلویزیون"
            setOnClickListener { connectToTv() }
        }
        status = TextView(this).apply {
            text = "وضعیت: قطع"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 12)
        }

        page.addView(heading)
        page.addView(ipField, matchWidth())
        page.addView(connectButton, matchWidth())
        page.addView(status, matchWidth())

        val pad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        pad.addView(buttonRow("↑") { sendKey("UP") })
        pad.addView(buttonRow("←", "OK", "→",
            { sendKey("LEFT") }, { sendKey("ENTER") }, { sendKey("RIGHT") }))
        pad.addView(buttonRow("↓") { sendKey("DOWN") })
        page.addView(pad, matchWidth())

        page.addView(buttonRow("Back", "Home", "Settings",
            { sendKey("BACK") }, { sendKey("HOME") }, { sendKey("MENU") }))
        page.addView(buttonRow("Vol +", "Mute", "Vol −",
            { sendKey("VOLUMEUP") }, { sendKey("MUTE") }, { sendKey("VOLUMEDOWN") }))
        page.addView(buttonRow("Channel +", "Channel −",
            { sendKey("CHANNELUP") }, { sendKey("CHANNELDOWN") }))
        page.addView(buttonRow("Power off") { turnOffTv() })

        scroller.addView(page)
        setContentView(scroller)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun buttonRow(label: String, action: () -> Unit): LinearLayout =
        buttonRowInternal(listOf(label), listOf(action))

    private fun buttonRow(a: String, b: String, c: String,
                          aa: () -> Unit, bb: () -> Unit, cc: () -> Unit): LinearLayout =
        buttonRowInternal(listOf(a, b, c), listOf(aa, bb, cc))

    private fun buttonRow(a: String, b: String,
                          aa: () -> Unit, bb: () -> Unit): LinearLayout =
        buttonRowInternal(listOf(a, b), listOf(aa, bb))

    private fun buttonRowInternal(labels: List<String>, actions: List<() -> Unit>): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        labels.forEachIndexed { index, label ->
            val button = Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { actions[index].invoke() }
            }
            row.addView(button, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    private fun setStatus(message: String) {
        runOnUiThread { status.text = "وضعیت: $message" }
    }

    private fun connectToTv() {
        val ip = ipField.text.toString().trim()
        if (!ip.matches(Regex("""^(?:\d{1,3}\.){3}\d{1,3}$"""))) {
            setStatus("آدرس IP معتبر نیست")
            return
        }
        currentIp = ip
        prefs.edit().putString("last_ip", ip).apply()
        connectButton.isEnabled = false
        setStatus("در حال برقراری ارتباط با $ip ...")
        closeSockets()

        worker.execute {
            try {
                val ws = object : WebSocketClient(URI("ws://$ip:3000")) {
                    override fun onOpen(handshake: ServerHandshake?) {
                        setStatus("ارتباط اولیه برقرار شد؛ درخواست مجوز...")
                        val manifest = JSONObject().apply {
                            put("manifestVersion", 1)
                            put("appVersion", "1.0")
                            put("appDescription", "LG webOS remote control")
                            put("manifestCapabilities", org.json.JSONArray())
                            put("localizedAppNames", JSONObject().put("en", "LG Remote"))
                            put("permissions", org.json.JSONArray().apply {
                                put("CONTROL_INPUT_TEXT")
                                put("CONTROL_MOUSE_AND_KEYBOARD")
                                put("READ_RUNNING_APPS")
                                put("CONTROL_POWER")
                                put("CONTROL_AUDIO")
                                put("CONTROL_CHANNEL")
                            })
                        }
                        val payload = JSONObject().apply {
                            put("type", "register")
                            put("id", "com.lgremote.android")
                            put("payload", JSONObject().apply {
                                put("pairingType", "PROMPT")
                                put("forcePairing", false)
                                put("manifest", manifest)
                                val key = prefs.getString("client_key", null)
                                if (!key.isNullOrBlank()) put("client-key", key)
                            })
                        }
                        send(payload.toString())
                    }

                    override fun onMessage(message: String?) {
                        if (message == null) return
                        try {
                            val data = JSONObject(message)
                            val type = data.optString("type")
                            if (type == "registered") {
                                val key = data.optJSONObject("payload")?.optString("client-key")
                                if (!key.isNullOrBlank() && key != "null") {
                                    prefs.edit().putString("client_key", key).apply()
                                }
                                setStatus("ثبت شد؛ آماده اتصال کنترل")
                                requestPointerSocket(this)
                            } else if (type == "response") {
                                val payload = data.optJSONObject("payload")
                                val path = payload?.optString("socketPath")
                                if (!path.isNullOrBlank() && path != "null") {
                                    openPointerSocket(path)
                                }
                            } else if (type == "error") {
                                setStatus("تلویزیون خطا برگرداند: ${data.optString("error")}")
                            }
                        } catch (_: Exception) {
                            setStatus("پاسخ نامعتبر از تلویزیون")
                        }
                    }

                    override fun onClose(code: Int, reason: String?, remote: Boolean) {
                        setStatus("ارتباط قطع شد (${code})")
                        runOnUiThread { connectButton.isEnabled = true }
                    }

                    override fun onError(ex: Exception?) {
                        setStatus("خطای اتصال: ${ex?.message ?: "نامشخص"}")
                        runOnUiThread { connectButton.isEnabled = true }
                    }
                }
                controlSocket = ws
                ws.connect()
            } catch (e: Exception) {
                setStatus("خطا: ${e.message}")
                runOnUiThread { connectButton.isEnabled = true }
            }
        }
    }

    private fun requestPointerSocket(ws: WebSocketClient) {
        val request = JSONObject().apply {
            put("type", "request")
            put("id", "get-pointer-socket")
            put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket")
            put("payload", JSONObject())
        }
        ws.send(request.toString())
    }

    private fun openPointerSocket(path: String) {
        val pathWithSlash = if (path.startsWith("/")) path else "/$path"
        val address = if (path.startsWith("ws://") || path.startsWith("wss://")) {
            path
        } else {
            "ws://$currentIp:3001$pathWithSlash"
        }
        try {
            val pointer = object : WebSocketClient(URI(address)) {
                override fun onOpen(handshake: ServerHandshake?) {
                    setStatus("متصل و آماده کنترل")
                    runOnUiThread { connectButton.isEnabled = true }
                }
                override fun onMessage(message: String?) {}
                override fun onClose(code: Int, reason: String?, remote: Boolean) {
                    setStatus("اتصال کنترل قطع شد")
                }
                override fun onError(ex: Exception?) {
                    setStatus("خطای کانال کنترل: ${ex?.message ?: "نامشخص"}")
                }
            }
            pointerSocket = pointer
            pointer.connect()
        } catch (e: Exception) {
            setStatus("خطای کانال کنترل: ${e.message}")
        }
    }

    private fun sendKey(key: String) {
        val ws = pointerSocket
        if (ws == null || !ws.isOpen) {
            Toast.makeText(this, "اول به تلویزیون وصل شو", Toast.LENGTH_SHORT).show()
            return
        }
        ws.send("type:button\nname:$key\n\n")
    }

    private fun turnOffTv() {
        val ws = controlSocket
        if (ws == null || !ws.isOpen) {
            Toast.makeText(this, "اول به تلویزیون وصل شو", Toast.LENGTH_SHORT).show()
            return
        }
        val request = JSONObject().apply {
            put("type", "request")
            put("uri", "ssap://system/turnOff")
            put("payload", JSONObject())
        }
        ws.send(request.toString())
    }

    private fun closeSockets() {
        try { pointerSocket?.close() } catch (_: Exception) {}
        try { controlSocket?.close() } catch (_: Exception) {}
        pointerSocket = null
        controlSocket = null
    }

    override fun onDestroy() {
        closeSockets()
        worker.shutdownNow()
        super.onDestroy()
    }
}
