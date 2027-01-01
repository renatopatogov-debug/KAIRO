package com.kairo.app.ui.overlays

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kairo.app.core.SapisidAuth
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.views.KairoActionChip

/**
 * Login oficial na conta Google via WebView (padrão Metrolist / Vivi / InnerTune).
 * A senha é digitada exclusivamente na página oficial do Google; o KAIRO captura apenas
 * o cookie de sessão local (SAPISID) quando o redirecionamento retorna para music.youtube.com.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleLoginOverlay(
    onLoginSuccess: (cookieHeader: String) -> Unit,
    onClose: () -> Unit,
) {
    val completed = remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Conta Google",
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = KairoColors.Text,
                )
                Text(
                    text = "Login oficial · cookies salvos apenas no aparelho",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = KairoColors.Muted,
                )
            }
            KairoActionChip("FECHAR", onClick = onClose)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KairoColors.Line),
        )

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)

                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    // Remove "; wv" token so Google Sign-In doesn't reject embedded WebView
                    settings.userAgentString =
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.6943.89 Mobile Safari/537.36"

                    fun tryCaptureCookies(currentUrl: String?) {
                        if (completed.value) return
                        val u = currentUrl.orEmpty()
                        val onYt = u.startsWith("https://music.youtube.com") ||
                            u.startsWith("https://www.youtube.com") ||
                            u.startsWith("https://m.youtube.com")
                        if (!onYt) return
                        cm.flush()
                        val candidates = listOf(
                            cm.getCookie("https://music.youtube.com").orEmpty(),
                            cm.getCookie("https://www.youtube.com").orEmpty(),
                            cm.getCookie("https://youtube.com").orEmpty(),
                        )
                        val best = candidates.firstOrNull { SapisidAuth.hasValidGoogleSession(it) }
                        if (best != null) {
                            completed.value = true
                            onLoginSuccess(best)
                            // A sessão já está no cofre cifrado; a cópia em texto do WebView não fica.
                            cm.removeAllCookies(null)
                            cm.flush()
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            tryCaptureCookies(request?.url?.toString())
                            return false
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            tryCaptureCookies(url)
                        }
                    }

                    loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F")
                }
            },
            onRelease = { webView ->
                webView.stopLoading()
                webView.destroy()
            },
        )
    }
}
