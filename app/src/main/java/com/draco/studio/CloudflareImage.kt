package com.draco.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

fun makeImageCloudflare(token: String, accountId: String, prompt: String): Bitmap {
    val address = "https://api.cloudflare.com/client/v4/accounts/" +
        accountId.trim() +
        "/ai/run/@cf/black-forest-labs/flux-1-schnell"
    val body = JSONObject()
        .put("prompt", prompt)
        .put("steps", 4)
        .toString()
    val conn = URL(address).openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.connectTimeout = 20000
        conn.readTimeout = 120000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer " + token.trim())
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            throw Exception("Cloudflare error " + code + ": " + text.take(200))
        }
        val b64 = JSONObject(text).getJSONObject("result").getString("image")
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw Exception("Could not read the picture.")
    } finally {
        conn.disconnect()
    }
}
