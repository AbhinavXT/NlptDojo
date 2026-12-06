package com.abhinavxt.nlptdojo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.widget.FrameLayout
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.abhinavxt.nlptdojo.ui.theme.NlptDojoTheme
import java.io.IOException
import java.util.Locale

/** Hosts the offline N5 Dojo page (assets/n5-dojo.html) in a WebView. Progress lives in the WebView's localStorage.
 *  Assets are served from https://appassets.androidplatform.net (a real origin), so the Watch dictionary can be fetched. */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingFiles: ValueCallback<Array<Uri>>? = null
    private var pendingSave: String? = null
    private var fullView: View? = null
    private var fullDone: WebChromeClient.CustomViewCallback? = null
    private var ttsLang: Locale? = null
    private var pendingMic: PermissionRequest? = null
    @Volatile private var pendingShare: String? = null

    // microphone for the page (shadowing, pitch accent drill, Say it recordings): ask once, then grant the WebView's request
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val req = pendingMic ?: return@registerForActivityResult
        pendingMic = null
        if (ok) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else req.deny()
    }

    // <input type="file"> (Watch tab, progress import) goes through the system file picker
    private val pickFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        // several files (a book's page images) come back as clipData; parseResult only reads one
        val clip = r.data?.clipData
        val uris = if (r.resultCode == RESULT_OK && clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri }
                   else WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data)
        pendingFiles?.onReceiveValue(uris)
        pendingFiles = null
    }

    // progress export: the page hands over the JSON, the user picks where to save it
    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingSave; pendingSave = null
        if (uri != null && text != null) contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
    }

    /** window.AndroidApp: things the WebView can't do itself. */
    inner class AppBridge {
        @JavascriptInterface fun saveFile(name: String, text: String) { runOnUiThread { pendingSave = text; saveFile.launch(name) } }
        /** Text shared into the app (Share → N5 Dojo), as JSON {title, text}; handed over once. */
        @JavascriptInterface fun takeShared(): String? { val s = pendingShare; pendingShare = null; return s }
    }

    /** window.AndroidTTS: WebView has no speechSynthesis; the page bridges to this. */
    inner class TtsBridge {
        @JavascriptInterface fun ready() = ttsReady
        @JavascriptInterface fun speak(text: String, rate: Float) = speakLang(text, rate, "ja")
        /** lang "en" for English prompts (hands-free review), anything else Japanese. */
        @JavascriptInterface fun speakLang(text: String, rate: Float, lang: String) {
            val t = tts ?: return
            val want = if (lang == "en") Locale.US else Locale.JAPANESE
            if (want != ttsLang) { t.setLanguage(want); ttsLang = want }
            t.setSpeechRate(rate)
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "dojo")
        }
        /** Lets the page wait until a phrase has been spoken (hands-free review, read-aloud). */
        @JavascriptInterface fun isSpeaking() = tts?.isSpeaking == true
        @JavascriptInterface fun stop() { tts?.stop() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // debug builds: inspect the page from desktop Chrome at chrome://inspect
        WebView.setWebContentsDebuggingEnabled(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        web = WebView(this).apply {
            // without explicit MATCH_PARENT the page sees a 0-height viewport, so CSS vh units resolve to 0
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(TtsBridge(), "AndroidTTS")
            addJavascriptInterface(AppBridge(), "AndroidApp")
            webViewClient = object : WebViewClient() {
                // only the bundled page runs in here (it has the JS bridges); any web link opens in the browser
                override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                    if (req.url.host == HOST) return false
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, req.url)) }
                    return true
                }
                override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                    if (req.url.host != HOST) return null
                    val path = req.url.path.orEmpty().trimStart('/').replace(Regex("\\.dat\\.gz$"), ".dat.kgz") // see syncDojo in build.gradle.kts
                    return try { WebResourceResponse(mime(path), null, assets.open(path)) }
                    catch (e: IOException) { WebResourceResponse("text/plain", null, 404, "Not Found", null, null) }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread {
                        if (!request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) { request.deny(); return@runOnUiThread }
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                        else { pendingMic?.deny(); pendingMic = request; askMic.launch(Manifest.permission.RECORD_AUDIO) }
                    }
                }

                // fullscreen video (Watch tab)
                override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                    fullView = view; fullDone = cb
                    (window.decorView as ViewGroup).addView(view, FrameLayout.LayoutParams(-1, -1))
                    WindowCompat.getInsetsController(window, view).apply {
                        hide(WindowInsetsCompat.Type.systemBars())
                        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
                override fun onHideCustomView() {
                    (window.decorView as ViewGroup).removeView(fullView ?: return)
                    WindowCompat.getInsetsController(window, web).show(WindowInsetsCompat.Type.systemBars())
                    fullDone?.onCustomViewHidden(); fullView = null; fullDone = null
                }

                override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                    pendingFiles?.onReceiveValue(null)
                    pendingFiles = cb
                    // accept=".srt,.ass" aren't MIME types, so p.createIntent() would grey out subtitle files.
                    // OPEN_DOCUMENT, not GET_CONTENT: on Android 13+ GET_CONTENT for video/image opens the photo picker,
                    // which hides folders and file names and hands over files renamed to digits (1000000028.mp4).
                    val mimes = when {
                        p.acceptTypes.any { it.startsWith("video/") } -> arrayOf("video/*", "application/x-matroska")
                        p.acceptTypes.isNotEmpty() && p.acceptTypes.all { it.startsWith("image/") } -> arrayOf("image/*")
                        else -> null
                    }
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    if (mimes != null) pick.putExtra(Intent.EXTRA_MIME_TYPES, mimes)
                    if (p.mode == FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    return try { pickFiles.launch(pick); true } catch (e: Exception) { pendingFiles = null; false }
                }
            }
            if (savedInstanceState != null) restoreState(savedInstanceState) else loadUrl("https://$HOST/n5-dojo.html")
        }
        takeShare(intent)
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS &&
                (tts?.setLanguage(Locale.JAPANESE) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE
            ttsLang = Locale.JAPANESE
            if (ttsReady) web.post { web.evaluateJavascript("window.speechSynthesis && speechSynthesis.onvoiceschanged && speechSynthesis.onvoiceschanged()", null) }
        }
        setContent {
            NlptDojoTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { inner ->
                    BackHandler { if (fullView != null) web.webChromeClient?.onHideCustomView() else if (web.canGoBack()) web.goBack() else finish() }
                    AndroidView(factory = { web }, modifier = Modifier.padding(inner).fillMaxSize())
                }
            }
        }
    }

    /** Keep shared text for the page; it picks it up on load (takeShared) or right away via dojoShared(). */
    private fun takeShare(i: Intent?): Boolean {
        if (i?.action != Intent.ACTION_SEND) return false
        val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return false
        pendingShare = org.json.JSONObject().put("title", i.getStringExtra(Intent.EXTRA_SUBJECT) ?: "").put("text", text).toString()
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (takeShare(intent)) web.evaluateJavascript("window.dojoShared && dojoShared()", null)
    }

    private fun mime(path: String) = when (path.substringAfterLast('.')) {
        "html" -> "text/html"; "js" -> "text/javascript"; "json" -> "application/json"; else -> "application/octet-stream"
    }

    companion object { const val HOST = "appassets.androidplatform.net" }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onDestroy() {
        tts?.shutdown()
        web.destroy()
        super.onDestroy()
    }
}
