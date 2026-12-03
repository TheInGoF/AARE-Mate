// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import net.prototux.aare.R

/**
 * The car Wi-Fi's login page to tap when [PortalLogin] could not confirm it alone (a page made of scripts): opened over
 * that Wi-Fi itself (Mate's process bound to it while the page shows), since Android's own sign-in rarely or never came
 * (23.11.2026: "Nur die Bestätigungsseite kommt halt selten oder nie. Ich weiß nicht, wie man sich denn da einloggen soll").
 */
class PortalPage : Activity() {
    private var web: WebView? = null
    private var network: Network? = null

    /**
     * System I-162 (03.12.2026, the VW hotspot's page: "ich drücke auf Verbinden und die App stürzt ab ... sogar komplett
     * Mate mit komplettem Onboard-Navi-System"): the page runs in a process of its own (the manifest's ":portal"). What
     * the tablet's browser part does with a page of somebody else ends this process at worst - the guidance, the music
     * and the link to the car run on. Only this process is bound to the Wi-Fi; Mate's own traffic stays where it was.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val net = intent.getParcelableExtra<Network>(PortalBack.NETWORK)
        val url = intent.getStringExtra(PortalBack.URL)
        if (net == null || url == null) { finish(); return }
        network = net
        // a browser part in a second process needs a place of its own for its data
        if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { WebView.setDataDirectorySuffix("portal") }
        runCatching { getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(net) }
        val view = runCatching {
            WebView(this).apply {
                @Suppress("SetJavaScriptEnabled")
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                val notes = PortalNotes { PortalBack.say(applicationContext, it) }
                webViewClient = PlainClient(net, applicationContext, notes) { runOnUiThread { finish() } }
                webChromeClient = Asked(notes)
                addJavascriptInterface(Heard(notes), PortalNotes.BRIDGE)
                loadUrl(url)
            }
        }.getOrElse {
            PortalBack.say(this, "the page view could not be built - ${it.javaClass.simpleName}: ${it.message}")
            finish(); return
        }
        web = view
        setContentView(view)
        title = getString(R.string.portal_title)
        PortalBack.say(this, "shown on the tablet (${android.net.Uri.parse(url).host}), in a process of its own")
    }

    override fun onDestroy() {
        runCatching { web?.destroy() }
        network?.let { PortalBack.closed(applicationContext, it, "closed on the tablet") }
        super.onDestroy()
        // the browser part's memory back at once (a tablet with little of it): this process holds nothing else
        if (isFinishing) android.os.Handler(mainLooper).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 500)
    }

    /**
     * I-118c: the login pages of car Wi-Fis are often plain http, which the app's network security config refuses (the
     * WebView too). Rather than allowing plain HTTP for all of Mate, the WebView's plain-http GETs are fetched over the
     * Wi-Fi [network] by [PortalLogin.plainRaw] and handed back; cookies go through the WebView's own store. A redirect is
     * given as a small page that sends on (a WebView takes no 3xx from here). A form sent by POST cannot go this way - the
     * WebView does not hand out the form's body - so it is left to the WebView (refused as before) and named in the log.
     */
    /** What the page's own listener tells (System L-130): text only, cut and counted by [PortalNotes]. */
    private class Heard(private val notes: PortalNotes) {
        @android.webkit.JavascriptInterface fun note(text: String?) { notes.fromPage(text) }
    }

    /** What the page asks of the tablet (System L-130): named in the log; nothing is granted. */
    private class Asked(private val notes: PortalNotes) : android.webkit.WebChromeClient() {
        override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
            notes.add("the page asks for " + request.resources.orEmpty().joinToString(", ") { it.substringAfterLast('.') } + " - not given")
            runCatching { request.deny() }
        }
        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: android.webkit.GeolocationPermissions.Callback?) {
            notes.add("the page asks for the tablet's place - not given")
            runCatching { callback?.invoke(origin, false, false) }
        }
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
            notes.add("the page wants a new window" + (if (isUserGesture) " (after a tap)" else "") + " - not opened")
            return false
        }
        override fun onShowFileChooser(view: WebView, callback: android.webkit.ValueCallback<Array<android.net.Uri>>?, params: FileChooserParams?): Boolean {
            notes.add("the page asks for a file - not given")
            return false
        }
        override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
            if (message.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR)
                notes.add("the page's own error: " + PortalNotes.clean(message.message(), 160) + " (line ${message.lineNumber()})")
            return true
        }
        override fun onJsAlert(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
            notes.add("the page says: " + PortalNotes.clean(message, 160)); result.confirm(); return true
        }
    }

    private class PlainClient(private val network: Network, private val context: Context, private val notes: PortalNotes, private val gone: () -> Unit) : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { notes.add("page opens: " + PortalNotes.place(url)) }
        override fun onPageFinished(view: WebView, url: String?) {
            notes.add("page loaded: " + PortalNotes.place(url))
            runCatching { view.evaluateJavascript(PortalNotes.LISTENER, null) }
        }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
            if (request.isForMainFrame) notes.add("page failed: " + PortalNotes.place(request.url?.toString()) + " - ${error.errorCode} ${error.description}")
        }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            notes.add("answer ${response.statusCode} for ${request.method} " + PortalNotes.place(request.url?.toString()))
        }
        override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
            notes.add("certificate not accepted (${error.primaryError}) for " + PortalNotes.place(error.url)); handler.cancel()
        }
        /** A link out of the web (an app, a phone number): named, not followed. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url?.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") return false
            notes.add("the page sends on to \"$scheme:\" (not a web address) - not followed")
            return true
        }

        /** The page's own part of the browser ended (a crash, memory): the page is closed, not this process with it. */
        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            PortalBack.say(context, "the page's browser part " + (if (detail.didCrash()) "crashed" else "was ended by the system") + " - page closed")
            gone()
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url ?: return null
            notes.request(request.method, url.toString(), request.isForMainFrame)
            if (!url.scheme.equals("http", true)) return null
            val u = url.toString()
            if (!request.method.equals("GET", true)) {
                PortalBack.say(context, "${request.method} to ${url.host} over plain http cannot be passed on (no form body from the page view) - left to the page view")
                return null
            }
            return runCatching {
                val headers = LinkedHashMap(request.requestHeaders.orEmpty())
                val cookies = CookieManager.getInstance()
                cookies.getCookie(u)?.takeIf { it.isNotEmpty() }?.let { headers["Cookie"] = it }
                val raw = PortalLogin.plainRaw(network, u, null, headers, PortalLogin.PAGE_MAX_BYTES, PortalLogin.PAGE_TOTAL_MS, strict = true)
                raw.all("Set-Cookie").forEach { cookies.setCookie(u, it) }
                if (raw.code in 300..399) {
                    val to = raw.header("Location")?.let { runCatching { java.net.URL(java.net.URL(u), it).toString() }.getOrNull() }
                    if (request.isForMainFrame) PortalBack.say(context, "${url.host} sends on (${raw.code}) to ${to?.let { android.net.Uri.parse(it).host } ?: "nowhere"}")
                    val safe = android.text.TextUtils.htmlEncode(to ?: "")
                    val page = "<!DOCTYPE html><html><head><meta http-equiv=\"refresh\" content=\"0; url=$safe\"></head><body></body></html>"
                    return@runCatching WebResourceResponse("text/html", "UTF-8", page.byteInputStream(Charsets.UTF_8))
                }
                val type = raw.header("Content-Type")
                val mime = type?.substringBefore(';')?.trim()?.ifEmpty { null } ?: "application/octet-stream"
                val keep = raw.headers.filter { (k, _) -> k.lowercase() !in DROP }
                    .groupBy({ it.first }, { it.second }).mapValues { it.value.joinToString(", ") }
                val code = if (raw.code in 100..299 || raw.code in 400..599) raw.code else 200
                if (request.isForMainFrame) PortalBack.say(context, "${url.host} fetched over plain http for the page view, answer ${raw.code}, ${raw.bytes.size} bytes")
                WebResourceResponse(mime, raw.charset()?.name(), code, raw.reason.ifEmpty { "OK" }, keep, raw.bytes.inputStream())
            }.getOrElse {
                PortalBack.say(context, "${url.host} over plain http failed - ${it.javaClass.simpleName}: ${it.message}")
                null
            }
        }
    }

    companion object {
        private const val CHANNEL = "car_wifi_login"
        private const val ID = 7341
        /** Headers of a fetched answer not handed to the page view (cookies go through its store, the body is whole). */
        private val DROP = setOf("set-cookie", "content-length", "transfer-encoding", "content-type", "connection")

        /** A notification on the tablet that opens the page. */
        fun offer(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            runCatching {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.portal_title), NotificationManager.IMPORTANCE_HIGH))
                val (network, url) = PortalLogin.pending ?: return
                val open = Intent(context, PortalPage::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(PortalBack.NETWORK, network).putExtra(PortalBack.URL, url)
                val pi = PendingIntent.getActivity(context, 0, open,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                nm.notify(ID, android.app.Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle(context.getString(R.string.portal_title)).setContentText(context.getString(R.string.portal_text))
                    .setContentIntent(pi).setAutoCancel(true).build())
            }
        }

        fun withdraw(context: Context) { runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) } }
    }
}
