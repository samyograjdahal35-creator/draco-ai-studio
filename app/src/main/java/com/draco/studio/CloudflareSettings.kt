package com.draco.studio

import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun drawPicture(prefs: SharedPreferences, prompt: String): Bitmap {
    val token = prefs.getString("cf_token", "") ?: ""
    val account = prefs.getString("cf_account", "") ?: ""
    val raw = if (token.isNotEmpty() && account.isNotEmpty()) {
        makeImageCloudflare(token, account, prompt)
    } else {
        makeImage(prompt)
    }
    return addWatermark(raw)
}

@Composable
fun CloudflarePanel(prefs: SharedPreferences, onClose: () -> Unit) {
    var token by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var saved by remember {
        mutableStateOf(
            (prefs.getString("cf_token", "") ?: "").isNotEmpty() &&
                (prefs.getString("cf_account", "") ?: "").isNotEmpty()
        )
    }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text("☁ Cloudflare pictures", color = Color.White, fontSize = 18.sp)
        Text(
            if (saved) "Saved ✅ Pictures use Cloudflare." else "Not set. Pictures use Pollinations.",
            color = Color(0xFF7CFC9A),
            fontSize = 14.sp,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        TextField(
            value = token,
            onValueChange = { token = it },
            placeholder = { Text("Cloudflare token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        TextField(
            value = account,
            onValueChange = { account = it },
            placeholder = { Text("Account ID") },
            singleLine = true,
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        Row(modifier = Modifier.padding(top = 12.dp)) {
            Button(
                onClick = {
                    val t = token.trim()
                    val a = account.trim()
                    if (t.isNotEmpty() && a.isNotEmpty()) {
                        prefs.edit().putString("cf_token", t).putString("cf_account", a).apply()
                        saved = true
                        token = ""
                        account = ""
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4D2E))
            ) { Text("Save", color = Color.White) }
            TextButton(onClick = {
                prefs.edit().remove("cf_token").remove("cf_account").apply()
                saved = false
            }) { Text("Remove", color = Color(0xFFFF4D2E)) }
            TextButton(onClick = { onClose() }) {
                Text("Close", color = Color(0xFFB48CFF))
            }
        }
    }
}
