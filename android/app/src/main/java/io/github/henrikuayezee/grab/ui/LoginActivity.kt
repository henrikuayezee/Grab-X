package io.github.henrikuayezee.grab.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Platform
import io.github.henrikuayezee.grab.data.Accounts

/**
 * The platform's own login page, in a WebView. Deliberately no addJavascriptInterface and no
 * injected script: the password goes from the page to the platform and Grab never touches it.
 * Once the platform sets its session cookie, this screen closes with RESULT_OK.
 */
class LoginActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_PLATFORM = "platform"
        fun intent(context: Context, p: Platform): Intent =
            Intent(context, LoginActivity::class.java).putExtra(EXTRA_PLATFORM, p.key)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled") // the login page needs JS; no bridge is exposed to it
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val platform = Platform.fromKey(intent.getStringExtra(EXTRA_PLATFORM))
        val site = platform?.let { Accounts.site(it) }
        if (site == null) {
            finish()
            return
        }
        setContent {
            GrabTheme(isSystemInDarkTheme(), true) {
                var loading by remember { mutableStateOf(true) }
                var web by remember { mutableStateOf<WebView?>(null) }
                BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: finish() }
                Scaffold(
                    topBar = {
                        Column {
                            TopAppBar(
                                title = { Text(stringResource(R.string.login_title, site.platform.label)) },
                                navigationIcon = {
                                    IconButton(onClick = { finish() }) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
                                },
                            )
                            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    },
                ) { pad ->
                    Column(Modifier.padding(pad).fillMaxSize()) {
                        Text(
                            stringResource(R.string.login_note, site.platform.label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    if (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                                        WebView.setWebContentsDebuggingEnabled(true)
                                    }
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                            loading = true
                                        }

                                        override fun onPageFinished(view: WebView, url: String) {
                                            loading = false
                                            CookieManager.getInstance().flush()
                                            if (Accounts.isConnected(site.platform)) {
                                                setResult(Activity.RESULT_OK)
                                                finish()
                                            }
                                        }
                                    }
                                    loadUrl(site.loginUrl)
                                    web = this
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

