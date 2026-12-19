package ua.svitlo.study

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import kotlin.concurrent.thread

/** A single-use authorization page on a random loopback port. No credentials in URLs. */
internal class LoginPage(
    private val html: String,
    private val save: (Access) -> Unit
) : Closeable {
    private val socket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 1250 }
    private val host = "127.0.0.1:" + socket.localPort
    private val route = "/" + UUID.randomUUID().toString()
    val url = "http://$host$route"

    override fun close() = socket.close()
    fun receive(): Boolean {
        val end = SystemClock.elapsedRealtime() + 300000
        while (!socket.isClosed && SystemClock.elapsedRealtime() < end) {
            val connection = try { socket.accept() } catch (_: SocketTimeoutException) { continue }
            connection.use { client ->
                client.soTimeout = 3500
                val saved = try { handle(client) } catch (_: java.io.IOException) { false }
                if (saved) return true
            }
        }
        return false
    }
    private fun handle(client: Socket): Boolean {
        if (!client.inetAddress.isLoopbackAddress) return false
        val stream = BufferedInputStream(client.getInputStream())
        fun line(): String {
            val buf = StringBuilder()
            while (buf.length < 8192) {
                val b = stream.read()
                if (b < 0) throw EOFException()
                if (b == 10) return buf.toString().trimEnd('\r')
                buf.append(b.toChar())
            }
            throw EOFException()
        }
        fun send(code: String, body: String = "") {
            val bytes = body.toByteArray()
            val headers = "HTTP/1.1 $code\r\nContent-Type: text/html; charset=UTF-8\r\n" +
                "Content-Length: " + bytes.size + "\r\nCache-Control: no-store\r\n" +
                "Referrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n" +
                "X-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
            client.getOutputStream().apply { write(headers.toByteArray()); write(bytes); flush() }
        }
        val first = line().split(" ")
        val values = mutableMapOf<String, String>()
        for (index in 0..63) {
            val row = line()
            if (row.isEmpty()) break
            if (index == 63) return false
            values[row.substringBefore(':').lowercase()] = row.substringAfter(':').trim()
        }
        if (first.size == 3 && values["host"] == host) {
            if (first[0] == "GET" && first[1] == route) {
                send("200 OK", html)
                return false
            }
            val length = values["content-length"]?.toIntOrNull() ?: 0
            if (first[0] == "POST" && first[1] == "$route/connect" &&
                values["origin"] == "http://$host" &&
                values["content-type"]?.substringBefore(';') == "application/json" &&
                length in 20..17000 && !values.containsKey("transfer-encoding")) {
                val payload = ByteArray(length)
                try {
                    java.io.DataInputStream(stream).readFully(payload)
                    val access = runCatching {
                        Access(JSONObject(String(payload, Charsets.UTF_8)).getString("token")).validate()
                    }.getOrNull()
                    if (access != null) {
                        save(access)
                        runCatching { send("200 OK", "OK") }
                        return true
                    }
                } finally { payload.fill(0) }
            }
        }
        send("404 Not Found")
        return false
    }
}

class PuterLogin : Activity() {
    @Volatile private var page: LoginPage? = null
    @Volatile private var closed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val status = label("Заверши вхід у браузері та повернися до застосунку. Сторінка діє 5 хвилин.", 17, Ink.quiet)
        val content = stack().apply {
            pad(24, 64)
            put(brand())
            put(label("Вхід через Puter", 24, Ink.white, true), 30)
            put(status, 12)
            put(action("Скасувати") { finish() }, 24)
        }
        setContentView(content)
        val app = applicationContext
        thread(name = "PuterSignIn") {
            val success = runCatching {
                val html = app.assets.open("connect.html").bufferedReader().use { it.readText() }
                LoginPage(html) { access ->
                    check(!closed)
                    Vault(app).save(access)
                }.use { session ->
                    page = session
                    if (closed) return@use false
                    runOnUiThread {
                        if (closed || isFinishing) return@runOnUiThread
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.url))
                                .addCategory(Intent.CATEGORY_BROWSABLE))
                        }.onFailure { session.close() }
                    }
                    session.receive()
                }
            }.getOrDefault(false)
            page = null
            runOnUiThread {
                if (closed || isFinishing) return@runOnUiThread
                if (success) {
                    toast("Доступ Puter збережено")
                    finish()
                } else {
                    status.text = "Вхід не завершено або минув час очікування. Повернися й повтори вхід."
                }
            }
        }
    }

    override fun onDestroy() {
        closed = true
        page?.close()
        super.onDestroy()
    }
}
