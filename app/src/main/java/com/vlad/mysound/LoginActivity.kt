package com.vlad.mysound

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Вход в аккаунт через встроенный браузер. После входа забираем куки:
 * YT Music — куки music.youtube.com (SAPISID), SoundCloud — oauth_token.
 * Пароль приложение не видит и не хранит.
 */
class LoginActivity : ComponentActivity() {
    companion object { const val EXTRA = "service"; const val YT = "yt"; const val SC = "sc" }

    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val service = intent.getStringExtra(EXTRA) ?: YT
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)

        setContent {
            var status by remember { mutableStateOf<String?>(null) }

            fun check() {
                if (done) return
                if (service == YT) {
                    val c = cm.getCookie(YtMusic.ORIGIN)
                    if (YtMusic.hasAuthCookie(c)) {
                        done = true; status = "Загружаю аккаунт…"
                        lifecycleScope.launch {
                            val (name, avatar) = runCatching { YtMusic.profile(c!!) }.getOrDefault("YouTube Music" to null)
                            Accounts.saveYt(YtAccount(c!!, name, avatar)); cm.flush()
                            setResult(Activity.RESULT_OK); finish()
                        }
                    }
                } else {
                    val token = ScApi.tokenFrom(cm.getCookie("https://soundcloud.com"))
                    if (token != null) {
                        done = true; status = "Загружаю аккаунт…"
                        lifecycleScope.launch {
                            val acc = runCatching { ScApi.me(token) }.getOrNull()
                            if (acc == null) { done = false; status = "Не удалось войти, попробуй ещё раз"; return@launch }
                            Accounts.saveSc(acc); cm.flush()
                            setResult(Activity.RESULT_OK); finish()
                        }
                    }
                }
            }

            // на страницах-SPA события загрузки бывают не всегда — проверяем и по таймеру
            LaunchedEffect(Unit) { while (!done) { delay(1500); check() } }

            MaterialTheme(colorScheme = darkColorScheme(primary = ScOrange, background = ScBg, surface = ScBg)) {
                Column(Modifier.fillMaxSize().background(ScBg).statusBarsPadding().navigationBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { setResult(Activity.RESULT_CANCELED); finish() }) { Text("Отмена") }
                        Text(if (service == YT) "Вход через Google (YT Music)" else "Вход в SoundCloud",
                            color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    }
                    status?.let { Text(it, color = ScGrey, modifier = Modifier.padding(horizontal = 16.dp)) }
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            // без пометки «wv» Google реже отказывает во входе из встроенного браузера
                            settings.userAgentString = settings.userAgentString.replace("; wv", "")
                            cm.setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { check() }
                                override fun onPageFinished(view: WebView?, url: String?) { check() }
                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) { check() }
                            }
                            loadUrl(if (service == YT) YtMusic.LOGIN_URL else ScApi.LOGIN_URL)
                        }
                    })
                }
            }
        }
    }
}

