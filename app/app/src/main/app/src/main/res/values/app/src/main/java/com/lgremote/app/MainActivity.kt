
package com.lgremote.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONObject
import org.json.JSONArray
import java.net.URI
import java.util.UUID
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import java.security.cert.X509Certificate

class MainActivity : Activity() {

    private lateinit var ipInput: EditText
    private lateinit var status: TextView
    private var tvSocket: WebSocketClient? = null
    private var inputSocket: WebSocketClient? = null
    private var connected = false

    private val prefs by lazy {
        getSharedPreferences("LGRemote", MODE_PRIVATE)
    }

    private fun makeSslContext(): SSLContext {
        val trust = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(
                    chain: Array<X509Certificate>, authType: String
                ) {}
                override fun checkServerTrusted(
                    chain: Array<X509Certificate>, authType: String
                ) {}
            }
        )
        return SSLContext.getInstance("TLS").apply {
            init(null, trust, java.security.SecureRandom())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(22, 18, 22, 18)
            setBackgroundColor(Color.rgb(16, 24, 32))
        }

        val heading = TextView(this).apply {
            text = "LG REMOTE"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        layout.addView(heading)

        ipInput = EditText(this).apply {
            setText("192.168.1.50")
            hint = "TV IP Address"
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
        }
        layout.addView(ipInput)

        val connectButton = Button(this).apply {
            text = "CONNECT TO TV"
            setOnClickListener { connectToTV() }
        }
        layout.addView(connectButton)

        status = TextView(this).apply {
            text = "Not connected"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.YELLOW)
        }
        layout.addView(status)

        fun addButton(label: String, action: () -> Unit) {
            val button = Button(this).apply {
                text = label
                setOnClickListener { action() }
            }
            layout.addView(button)
        }

        addButton("VOL +") { sendKey("VOLUMEUP") }
        addButton("VOL -") { sendKey("VOLUMEDOWN") }
        addButton("MUTE") { sendKey("MUTE") }

        addButton("▲") { sendKey("UP") }

        val middle = LinearLayout(this).apply {
            gravity = Gravity.CENTER
        }

        fun directionButton(label: String, key: String) {
            middle.addView(Button(this).apply {
                text = label
                setOnClickListener { sendKey(key) }
            })
        }

        directionButton("◀", "LEFT")
        directionButton("OK", "ENTER")
        directionButton("▶", "RIGHT")
        layout.addView(middle)

        addButton("▼") { sendKey("DOWN") }
        addButton("HOME") { sendKey("HOME") }
        addButton("BACK") { sendKey("BACK") }
        addButton("TV SETTINGS") {
            launchApp("com.webos.app.settings")
        }
        addButton("FILIMO") { findAndLaunch("filimo") }
        addButton("NAMAVA") { findAndLaunch("namava") }

        setContentView(ScrollView(this).apply {
            addView(layout)
        })
    }

    private fun showStatus(message: String) {
        runOnUiThread {
            status.text = message
        }
    }

    private fun connectToTV() {
        val ip = ipInput.text.toString().trim()

        if (ip.isEmpty()) {
            showStatus("Enter TV IP address")
            return
        }

        showStatus("Connecting...")

        Thread {
            try {
                val savedKey = prefs.getString("client_key", null)

                val socket = object : WebSocketClient(
                    URI("ws://$ip:3000/")
                ) {
                    override fun onOpen(handshake: ServerHandshake?) {
                        val payload = JSONObject()
                            .put("forcePairing", false)
                            .put("pairingType", "PROMPT")
                            .put(
                                "manifest",
                                JSONObject()
                                    .put("appVersion", "1.0")
                                    .put("manifestVersion", 1)
                                    .put(
                                        "permissions",
                                        JSONArray().put("LAUNCH")
                                            .put("LAUNCH_WEBAPP")
                                            .put("CONTROL_AUDIO")
                                            .put("CONTROL_INPUT_JOYSTICK")
                                            .put("CONTROL_INPUT_MEDIA_PLAYBACK")
                                            .put("READ_APP_STATUS")
                                            .put("READ_RUNNING_APPS")
                                    )
                            )

                        if (savedKey != null) {
                            payload.put("client-key", savedKey)
                        }

                        send(
                            JSONObject()
                                .put("type", "register")
                                .put("id", UUID.randomUUID().toString())
                                .put("payload", payload)
                                .toString()
                        )
                    }

                    override fun onMessage(message: String?) {
                        if (message == null) return

                        try {
                            val obj = JSONObject(message)

                            if (obj.optString("type") == "registered") {
                                val key = obj.optJSONObject("payload")
                                    ?.optString("client-key")

                                if (!key.isNullOrEmpty()) {
                                    prefs.edit()
                                        .putString("client_key", key)
                                        .apply()
                                }

                                connected = true
                                showStatus("TV connected!")
                                openInputSocket()
                            } else if (
                                obj.optJSONObject("payload")
                                    ?.optString("pairingType") == "PROMPT"
                            ) {
                                showStatus("Please approve connection on TV")
                            }
                        } catch (_: Exception) {
                            showStatus("TV response received")
                        }
                    }

                    override fun onClose(
                        code: Int, reason: String?, remote: Boolean
                    ) {
                        connected = false
                        showStatus("Connection closed")
                    }

                    override fun onError(ex: Exception?) {
                        connected = false
                        showStatus("Connection error: ${ex?.message}")
                    }
                }

                tvSocket = socket
                socket.connect()

            } catch (e: Exception) {
                showStatus("Error: ${e.message}")
            }
        }.start()
    }

    private fun sendRequest(
        uri: String,
        payload: JSONObject = JSONObject(),
        callback: ((JSONObject) -> Unit)? = null
    ) {
        val socket = tvSocket

        if (socket == null || !socket.isOpen) {
            showStatus("Connect to TV first")
            return
        }

        val id = UUID.randomUUID().toString()

        val message = JSONObject()
            .put("type", "request")
            .put("id", id)
            .put("uri", uri)
            .put("payload", payload)

        try {
            socket.send(message.toString())
        } catch (e: Exception) {
            showStatus("Send error: ${e.message}")
        }
    }

    private fun openInputSocket() {
        sendRequest(
            "ssap://com.webos.service.networkinput/getPointerInputSocket"
        ) { response ->
            val path = response.optString("socketPath")
            if (path.isNotEmpty()) {
                try {
                    val ip = ipInput.text.toString().trim()
                    val address = if (path.startsWith("ws")) {
                        path
                    } else {
                        "ws://$ip:3000$path"
                    }

                    val ws = object : WebSocketClient(URI(address)) {
                        override fun onOpen(handshake: ServerHandshake?) {
                            showStatus("Remote ready")
                        }

                        override fun onMessage(message: String?) {}
                        override fun onClose(
                            code: Int, reason: String?, remote: Boolean
                        ) {}
                        override fun onError(ex: Exception?) {
                            showStatus("Input error: ${ex?.message}")
                        }
                    }

                    inputSocket = ws
                    ws.connect()
                } catch (e: Exception) {
                    showStatus("Input socket error: ${e.message}")
                }
            }
        }
    }

    private fun sendKey(key: String) {
        val ws = inputSocket

        if (ws == null || !ws.isOpen) {
            showStatus("Connect to TV first")
            return
        }

        try {
            ws.send("type:button\nname:$key\n\n")
        } catch (e: Exception) {
            showStatus("Command error: ${e.message}")
        }
    }

    private fun launchApp(appId: String) {
        sendRequest(
            "ssap://system.launcher/launch",
            JSONObject().put("id", appId)
        )
    }

    private fun findAndLaunch(appName: String) {
        sendRequest("ssap://com.webos.applicationManager/listApps") { response ->
            val apps = response.optJSONArray("apps") ?: return@sendRequest
            var found: String? = null

            for (i in 0 until apps.length()) {
                val app = apps.optJSONObject(i) ?: continue
                val id = app.optString("id")
                val title = app.optString("title")

                if (id.contains(appName, true) ||
                    title.contains(appName, true)
                ) {
                    found = id
                    break
                }
            }

            if (found != null) {
                launchApp(found)
            } else {
                showStatus("$appName not found in TV apps")
            }
        }
    }

    override fun onDestroy() {
        try {
            inputSocket?.close()
            tvSocket?.close()
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
