package com.neonsong.app.ui.settings

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.NeonLoadingWave
import com.neonsong.app.ui.common.NeonTokens
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.theme.GlassActionButton
import com.neonsong.app.ui.theme.GlassLinearProgressIndicator
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface

private const val LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com%2F&hl=en"

internal fun readYouTubeCookies(): String? = try {
    CookieManager.getInstance().getCookie("https://music.youtube.com")
} catch (error: Exception) {
    null
} catch (error: LinkageError) {
    null
}

@Composable
fun YouTubeLoginScreen(
    onBack: () -> Unit,
    onConnected: () -> Unit,
    viewModel: YouTubeLoginViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val connected = state.connectedName
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var host by remember { mutableStateOf("accounts.google.com") }
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(viewModel) {
        viewModel.attemptConnect(readYouTubeCookies(), automatic = true)
    }

    SettingsGlassScaffold(
        title = stringResource(R.string.login_connect),
        subtitle = when {
            connected != null -> stringResource(R.string.login_connected)
            failed -> stringResource(R.string.login_google)
            else -> host
        },
        onBack = onBack,
    ) { contentPadding, _ ->
        Column(
            modifier = Modifier.fillMaxSize().padding(contentPadding).adaptiveContentWidth(maxWidth = 780.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .liquidGlassSurface(shape = SquircleShape(NeonTokens.SectionRadius)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    connected != null -> Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(48.dp), tint = colors.primary)
                        Text(connected, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    }
                    failed -> Text(stringResource(R.string.login_page_error), modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, textAlign = TextAlign.Center)
                    else -> key(attempt) {
                        LoginWebView(
                            onHost = { host = it },
                            onFailure = { failed = true },
                            onMusicPage = { viewModel.attemptConnect(readYouTubeCookies(), automatic = true) },
                        )
                    }
                }
            }
            if (!failed && state.errorMessage != null) {
                Text(state.errorMessage.orEmpty(), color = colors.error, style = MaterialTheme.typography.bodySmall)
            }
            GlassActionButton(
                onClick = {
                    when {
                        connected != null -> onConnected()
                        failed -> {
                            viewModel.dismissError()
                            failed = false
                            host = "accounts.google.com"
                            attempt++
                        }
                        else -> viewModel.attemptConnect(readYouTubeCookies())
                    }
                },
                enabled = !state.verifying,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                if (state.verifying) {
                    NeonLoadingWave(Modifier.width(56.dp).height(20.dp), color = colors.onSurface)
                    Spacer(Modifier.width(10.dp))
                }
                Text(stringResource(when {
                    state.verifying -> R.string.login_verifying
                    connected != null -> R.string.login_continue
                    failed -> R.string.login_retry
                    else -> R.string.login_check
                }))
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LoginWebView(onHost: (String) -> Unit, onFailure: () -> Unit, onMusicPage: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    val progress = remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        AndroidView<View>(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                var created: WebView? = null
                try {
                    WebView(context).also { created = it }.apply {
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.domStorageEnabled = true
                        settings.userAgentString =
                            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                progress.intValue = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                !allowedLoginPage(request.url)

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                if (!request.isForMainFrame || allowedLoginPage(request.url)) return null
                                return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), null)
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                val page = Uri.parse(url)
                                if (!allowedLoginPage(page)) {
                                    view.stopLoading()
                                    onFailure()
                                    return
                                }
                                onHost(page.host.orEmpty())
                                loading = true
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) onFailure()
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                if (view.url != url) return
                                loading = false
                                val page = Uri.parse(url)
                                if (allowedLoginPage(page) && page.host == "music.youtube.com") onMusicPage()
                            }
                        }
                        loadUrl(LOGIN_URL)
                    }
                } catch (_: Exception) {
                    runCatching { created?.destroy() }
                    onFailure()
                    View(context)
                } catch (_: LinkageError) {
                    runCatching { created?.destroy() }
                    onFailure()
                    View(context)
                }
            },
            onRelease = { view ->
                if (view is WebView) {
                    view.webChromeClient = null
                    view.webViewClient = WebViewClient()
                    view.stopLoading()
                    view.destroy()
                }
            },
        )
        AnimatedVisibility(
            visible = loading,
            enter = fadeIn(tween(ExpressiveMotion.Quick)),
            exit = fadeOut(tween(ExpressiveMotion.Quick)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            GlassLinearProgressIndicator(progress = { progress.intValue / 100f }, modifier = Modifier.fillMaxWidth())
        }
    }
}

private val LoginHosts = setOf(
    "accounts.google.com", "accounts.youtube.com", "music.youtube.com", "www.youtube.com",
    "consent.youtube.com", "consent.google.com", "myaccount.google.com",
)

internal fun allowedLoginPage(uri: Uri): Boolean {
    val host = uri.host ?: return false
    return uri.scheme == "https" && host in LoginHosts &&
        (uri.encodedAuthority == host || uri.encodedAuthority == "$host:443")
}
