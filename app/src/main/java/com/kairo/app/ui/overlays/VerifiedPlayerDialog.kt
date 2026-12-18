package com.kairo.app.ui.overlays

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kairo.app.model.VideoStreamCandidate
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.views.KairoActionChip
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Última reserva do Cine: abre a página do agregador como num navegador para o **próprio usuário**
 * escolher um servidor e passar pela verificação do site. Nada é preenchido ou clicado pelo app;
 * ele só observa a rede e, quando o player do site pede o vídeo (.m3u8/.mp4), entrega o mesmo
 * endereço ao player do KAIRO.
 */
object VerifiedPlayerSniffer {
    private val MEDIA_REGEX = Regex("""\.(m3u8|mp4)$""", RegexOption.IGNORE_CASE)
    private val AD_HINTS = listOf(
        "/ads/", "vast", "preroll", "doubleclick", "googlesyndication", "adserver", "/promo",
        "2mdn.net", "imasdk", "googlevideo.com", "googleads",
    )

    fun isMediaUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("https://")) return false
        if (!MEDIA_REGEX.containsMatchIn(Uri.parse(url).path.orEmpty())) return false
        return AD_HINTS.none { lower.contains(it) }
    }

    /** Mesmo domínio-base (último par de rótulos), para não deixar anúncios trocarem a página principal. */
    fun sameSite(a: String?, b: String?): Boolean {
        fun base(u: String?) = u?.let { Uri.parse(it).host }?.lowercase()?.split('.')?.takeLast(2)?.joinToString(".")
        val ba = base(a)
        return ba != null && ba == base(b)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VerifiedPlayerDialog(
    pageUrl: String,
    referer: String,
    onCaptured: (VideoStreamCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    val currentOnCaptured by rememberUpdatedState(onCaptured)
    val captured = remember(pageUrl) { AtomicBoolean(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val webViewHolder = remember(pageUrl) { arrayOfNulls<WebView>(1) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(KairoColors.Bg)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KairoColors.Surface2)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Escolha um servidor e confirme a verificação do site. O vídeo abre no KAIRO assim que começar.",
                    fontFamily = InterFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    color = KairoColors.Text,
                    modifier = Modifier.weight(1f),
                )
                KairoActionChip("FECHAR", onClick = onDismiss)
            }
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewHolder[0] = this
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            // Fundo escuro enquanto a página carrega (antes ficava uma faixa branca).
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            // Sem janelas novas: corta os pop-ups de anúncio desses players.
                            settings.setSupportMultipleWindows(false)
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame) return false
                                    // Anúncio tentando trocar a página inteira: fica onde está.
                                    return !VerifiedPlayerSniffer.sameSite(request.url.toString(), pageUrl)
                                }

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val url = request.url.toString()
                                    if (VerifiedPlayerSniffer.isMediaUrl(url) && captured.compareAndSet(false, true)) {
                                        val headers = buildMap {
                                            request.requestHeaders["Referer"]?.let { put("Referer", it) }
                                            request.requestHeaders["Origin"]?.let { put("Origin", it) }
                                            request.requestHeaders["User-Agent"]?.let { put("User-Agent", it) }
                                            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }
                                                ?.let { put("Cookie", it) }
                                        }
                                        val isHls = url.lowercase().contains(".m3u8")
                                        val cand = VideoStreamCandidate(
                                            label = "Verificado · ${if (isHls) "HLS" else "MP4"}",
                                            provider = "Verificação manual",
                                            url = url,
                                            headers = headers,
                                            isHls = isHls,
                                        )
                                        mainHandler.post { currentOnCaptured(cand) }
                                    }
                                    return null
                                }
                            }
                            loadUrl(pageUrl, mapOf("Referer" to referer))
                        }
                    },
                )
                DisposableEffect(pageUrl) {
                    onDispose {
                        webViewHolder[0]?.apply {
                            stopLoading()
                            loadUrl("about:blank")
                            destroy()
                        }
                    }
                }
            }
        }
    }
}
