package com.lgremote.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences("lg_remote", MODE_PRIVATE) }
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
    private var socket: WebSocket? = null
    private var pointerPath: String? = null
    private var connected = false
    private lateinit var status: TextView
    private lateinit var ipInput: EditText
    private lateinit var connectButton: Button
    private val key get() = prefs.getString("client_key", null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(20, 18, 20, 18)
            setBackgroundColor(0xFF17191D.toInt())
        }
        val title = TextView(this).apply {
            text = "LG  •  REMOTE"
            textSize = 23f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 14)
        }
        page.addView(title, matchWrap())
        ipInput = EditText(this).apply {
            hint = "IP تلویزیون (مثلاً 192.168.1.50)"
            setSingleLine(true)
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFB8BBC2.toInt())
            setPadding(14, 8, 14, 8)
            setBackgroundColor(0xFF30343B.toInt())
            setText(prefs.getString("tv_ip", ""))
        }
        page.addView(ipInput, LinearLayout.LayoutParams(-1, 52))
        connectButton = makeButton("اتصال به تلویزیون")
        connectButton.setOnClickListener { connect() }
        page.addView(connectButton, fullButton())
        status = TextView(this).apply {
            text = "● قطع اتصال"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFFFF7777.toInt())
            setPadding(0, 8, 0, 14)
        }
        page.addView(status, matchWrap())

        val top = row(page)
        add(top, "⏻", "پاور") { sendSsap("ssap://system/turnOff") }
        add(top, "⚙", "تنظیمات") { sendSsap("ssap://system.launcher/open") }
        add(top, "⌂", "خانه") { sendPointer("HOME") }
        add(top, "↶", "برگشت") { sendPointer("BACK") }

        val pad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 18)
        }
        val up = row(pad); add(up, "▲", "بالا") { sendPointer("UP") }
        val middle = row(pad)
        add(middle, "◀", "چپ") { sendPointer("LEFT") }
        add(middle, "OK", "تأیید", true) { sendPointer("ENTER") }
        add(middle, "▶", "راست") { sendPointer("RIGHT") }
        val down = row(pad); add(down, "▼", "پایین") { sendPointer("DOWN") }
        page.addView(pad, matchWrap())

        val controls = row(page)
        add(controls, "VOL +", "صدا") { sendSsap("ssap://audio/volumeUp") }
        add(controls, "MUTE", "بی‌صدا") { sendSsap("ssap://audio/setMute", JSONObject().put("mute", true)) }
        add(controls, "VOL −", "صدا") { sendSsap("ssap://audio/volumeDown") }
        val channels = row(page)
        add(channels, "CH +", "کانال") { sendSsap("ssap://tv/channelUp") }
        add(channels, "CH −", "کانال") { sendSsap("ssap://tv/channelDown") }

        val note = TextView(this).apply {
            text = "گوشی و تلویزیون باید به یک شبکه Wi‑Fi متصل باشند."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFB8BBC2.toInt())
            setPadding(0, 14, 0, 0)
        }
        page.addView(note, matchWrap())
        setContentView(ScrollView(this).apply { addView(page) })
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun fullButton() = LinearLayout.LayoutParams(-1, 50).apply { topMargin = 8; bottomMargin = 4 }
    private fun row(parent: LinearLayout) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    private fun makeButton(label: String) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(0xFFFFFFFF.toInt())
        setBackgroundColor(0xFF343941.toInt())
    }
    private fun add(parent: LinearLayout, label: String, desc: String, accent: Boolean = false, action: () -> Unit) {
        val b = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = if (label.length > 3) 13f else 19f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(if (accent) 0xFFD71920.toInt() else 0xFF343941.toInt())
            contentDescription = desc
            setOnClickListener { action() }
        }
        parent.addView(b, LinearLayout.LayoutParams(0, 54, 1f).apply { setMargins(4, 4, 4, 4) })
    }

    private fun connect() {
        val ip = ipInput.text.toString().trim()
        if (ip.isBlank() || ip.contains(" ")) {
            toast("IP تلویزیون را درست وارد کن")
            return
        }
        prefs.edit().putString("tv_ip", ip).apply()
        socket?.close(1000, "Reconnect")
        connected = false
        pointerPath = null
        setStatus("در حال اتصال…", 0xFFFFD166.toInt())
        val request = Request.Builder().url("ws://$ip:3000").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val reg = JSONObject()
                    .put("type", "register")
                    .put("id", "register_0")
                    .put("payload", JSONObject()
                        .put(" pairingType", "PROMPT")
                        .put("manifest", manifest()))
                webSocket.send(reg.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    val type = obj.optString("type")
                    if (type == "registered") {
                        val clientKey = obj.optJSONObject("payload")?.optString("client-key")
                        if (!clientKey.isNullOrBlank() && clientKey != "null") {
                            prefs.edit().putString("client_key", clientKey).apply()
                        }
                        connected = true
                        runOnUiThread { setStatus("متصل به تلویزیون", 0xFF71D99E.toInt()) }
                        requestPointerSocket(webSocket)
                    } else if (type == "response") {
                        val payload = obj.optJSONObject("payload")
                        val path = payload?.optString("socketPath")
                        if (!path.isNullOrBlank() && path != "null") pointerPath = path
                    } else if (type == "error") {
                        runOnUiThread { setStatus("خطای ارتباط؛ مجوز تلویزیون را بررسی کن", 0xFFFF7777.toInt()) }
                    }
                } catch (_: Exception) { }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connected = false
                runOnUiThread { setStatus("اتصال ناموفق: ${t.localizedMessage ?: "خطای شبکه"}", 0xFFFF7777.toInt()) }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                runOnUiThread { setStatus("قطع اتصال", 0xFFFF7777.toInt()) }
            }
        })
    }

    private fun manifest(): JSONObject {
        val permissions = JSONObject()
            .put("CONTROL_AUDIO", JSONObject())
            .put("CONTROL_INPUT_TEXT", JSONObject())
            .put("CONTROL_MOUSE_AND_KEYBOARD", JSONObject())
            .put("CONTROL_POWER", JSONObject())
            .put("READ_CURRENT_CHANNEL", JSONObject())
            .put("READ_RUNNING_APPS", JSONObject())
            .put("READ_TV_CHANNEL_LIST", JSONObject())
            .put("WRITE_NOTIFICATION_TOAST", JSONObject())
        return JSONObject()
            .put("manifestVersion", 1)
            .put("appVersion", "1.0")
            .put("signed", JSONObject().put("created", "2026-12-12").put("appId", "com.lgremote.app"))
            .put("permissions", permissions)
    }

    private fun requestPointerSocket(ws: WebSocket) {
        val msg = JSONObject()
            .put("type", "request")
            .put("id", "pointer_1")
            .put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket")
        ws.send(msg.toString())
    }

    private fun sendSsap(uri: String, payload: JSONObject = JSONObject()) {
        val ws = socket
        if (!connected || ws == null) { toast("اول به تلویزیون وصل شو"); return }
        ws.send(JSONObject().put("type", "request").put("id", "cmd_${System.nanoTime()}")
            .put("uri", uri).put("payload", payload).toString())
    }

    private fun sendPointer(button: String) {
        if (!connected) { toast("اول به تلویزیون وصل شو"); return }
        val path = pointerPath
        if (path.isNullOrBlank()) {
            toast("در حال آماده‌سازی کنترل؛ دوباره امتحان کن")
            return
        }
        // The pointer socket uses a separate websocket endpoint returned by webOS.
        val ip = ipInput.text.toString().trim()
        val pointerUrl = if (path.startsWith("ws")) path else "ws://$ip:3000$path"
        val pointer = client.newWebSocket(Request.Builder().url(pointerUrl).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("type:button\nname:$button\n\n")
                webSocket.close(1000, "done")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                runOnUiThread { toast("ارسال فرمان انجام نشد") }
            }
        })
    }

    private fun setStatus(text: String, color: Int) {
        status.text = "● $text"
        status.setTextColor(color)
    }
    private fun toast(message: String) = runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }

    override fun onDestroy() {
        socket?.close(1000, "App closed")
        client.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}
