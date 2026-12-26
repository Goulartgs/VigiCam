package com.vigicam.app

import android.util.Base64
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object CloudSync {

    fun uploadFrame(dbUrl: String, room: String, jpegBytes: ByteArray, battery: Int, charging: Boolean): Boolean {
        return try {
            val safeRoom = URLEncoder.encode(room, "UTF-8")
            val endpoint = "$dbUrl/vigicam/$safeRoom/frame.json"
            val base64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

            val json = JSONObject().apply {
                put("img", base64)
                put("battery", battery)
                put("charging", charging)
                put("ts", System.currentTimeMillis())
            }

            val conn = URL(endpoint).openConnection() as HttpURLConnection
            conn.requestMethod = "PUT"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            conn.doOutput = true

            OutputStreamWriter(conn.outputStream).use { it.write(json.toString()) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (_: Exception) {
            false
        }
    }

    fun pollCommand(dbUrl: String, room: String): String? {
        return try {
            val safeRoom = URLEncoder.encode(room, "UTF-8")
            val endpoint = "$dbUrl/vigicam/$safeRoom/cmd.json"
            val conn = URL(endpoint).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 3000
            conn.readTimeout = 3000

            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            conn.disconnect()

            if (body.isBlank() || body == "null") return null
            val json = JSONObject(body)
            val action = json.optString("action", "")
            if (action.isNotEmpty()) {
                clearCommand(dbUrl, room)
                action
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun clearCommand(dbUrl: String, room: String) {
        try {
            val safeRoom = URLEncoder.encode(room, "UTF-8")
            val conn = URL("$dbUrl/vigicam/$safeRoom/cmd.json").openConnection() as HttpURLConnection
            conn.requestMethod = "DELETE"
            conn.connectTimeout = 3000
            conn.responseCode
            conn.disconnect()
        } catch (_: Exception) {
        }
    }

    fun sendCommand(dbUrl: String, room: String, action: String): Boolean {
        return try {
            val safeRoom = URLEncoder.encode(room, "UTF-8")
            val endpoint = "$dbUrl/vigicam/$safeRoom/cmd.json"
            val json = JSONObject().apply {
                put("action", action)
                put("ts", System.currentTimeMillis())
            }
            val conn = URL(endpoint).openConnection() as HttpURLConnection
            conn.requestMethod = "PUT"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 4000
            conn.doOutput = true
            OutputStreamWriter(conn.outputStream).use { it.write(json.toString()) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (_: Exception) {
            false
        }
    }

    fun fetchFrame(dbUrl: String, room: String): JSONObject? {
        return try {
            val safeRoom = URLEncoder.encode(room, "UTF-8")
            val endpoint = "$dbUrl/vigicam/$safeRoom/frame.json"
            val conn = URL(endpoint).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            conn.disconnect()
            if (body.isBlank() || body == "null") null else JSONObject(body)
        } catch (_: Exception) {
            null
        }
    }
}
