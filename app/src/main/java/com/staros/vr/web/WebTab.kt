package com.staros.vr.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/** What a tab tells its window about. */
interface TabEvents {
    fun onTitle(tab: WebTab, title: String) {}
    fun onUrl(tab: WebTab, url: String) {}
    fun onEditableFocus(tab: WebTab, focused: Boolean, hint: String) {}
    fun onNotice(tab: WebTab, kind: Notice, detail: String = "") {}
    fun onFullscreen(tab: WebTab, view: View?, done: (() -> Unit)?) {}
    fun onJsDialog(tab: WebTab, kind: String, message: String, default: String?, answer: (Boolean, String?) -> Unit) {}
    fun onCrashed(tab: WebTab) {}
    fun onExternal(tab: WebTab, uri: Uri) {}
}

enum class Notice { PERMISSION, DOWNLOAD, FILE, LOCATION, GOOGLE_SIGNIN, ERROR, OFFLINE, POPUP }

/**
 * One web page: a WebView set up for VR. Downloads, files, camera/mic/location are refused with a
 * visible notice; text fields report focus so the VR keyboard can pop up; <select> lists are
 * replaced by an in-page list because Android's native popup cannot appear in VR.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
class WebTab(context: Context, private val events: TabEvents, desktop: Boolean) {
    var desktop = desktop
        private set
    val web = WebView(context)
    var title = ""
        private set
    var url = ""
        private set
    var hasEditableFocus = false
        private set
    /** The page failed because there was no internet: it opens again by itself when the internet is back. */
    var failedOffline = false
        private set
    private val main = Handler(Looper.getMainLooper())
    private val defaultUa: String = WebSettings.getDefaultUserAgent(context)

    // Declared before init: Kotlin initialises properties in source order, and init already uses these.
    private var googleSignIn = false

    init {
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setGeolocationEnabled(false)
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.safeBrowsingEnabled = false
        applyUa()
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.isFocusable = true
        web.isFocusableInTouchMode = true
        web.isHapticFeedbackEnabled = false
        // Long-press text selection opens floating toolbars that cannot appear in VR.
        web.setOnLongClickListener { true }
        web.isLongClickable = false
        web.setBackgroundColor(0xFF101318.toInt())
        web.addJavascriptInterface(Bridge(), "StarBridge")
        web.setDownloadListener { _, _, _, _, _ -> events.onNotice(this, Notice.DOWNLOAD) }
        web.webViewClient = Client()
        web.webChromeClient = Chrome()
    }

    private fun desktopUa(): String {
        val chrome = Regex("Chrome/([0-9.]+)").find(defaultUa)?.groupValues?.get(1) ?: "124.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
    }


    private fun applyUa() {
        // Google's own sign-in always gets the real WebView identity (we never disguise it).
        web.settings.userAgentString = if (desktop && !googleSignIn) desktopUa() else defaultUa
    }

    fun setDesktop(on: Boolean) {
        if (desktop == on) return
        desktop = on
        applyUa()
        web.reload()
    }

    fun load(u: String) { url = u; web.loadUrl(u) }

    // ---------------------------------------------------------------- typing from the VR keyboard
    fun insertText(t: String) {
        val js = """(function(t){
            function deep(d){var e=d.activeElement; try{ while(e && e.tagName==='IFRAME' && e.contentDocument){ d=e.contentDocument; e=d.activeElement; } }catch(x){} return [d,e];}
            var r=deep(document), d=r[0], e=r[1];
            if(!e) return false;
            var ok = d.execCommand('insertText', false, t);
            if(!ok && (e.tagName==='INPUT'||e.tagName==='TEXTAREA')){
              var s=e.selectionStart, en=e.selectionEnd, v=e.value;
              e.value=v.slice(0,s)+t+v.slice(en); e.selectionStart=e.selectionEnd=s+t.length;
              e.dispatchEvent(new InputEvent('input',{bubbles:true,data:t,inputType:'insertText'})); ok=true;
            }
            return ok;})(${JSONObject.quote(t)})"""
        web.evaluateJavascript(js) { res ->
            if (res != "true") typeKeys(t) // focus is in a frame we cannot reach: send real keys
        }
    }

    private fun typeKeys(t: String) {
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        val evs = map.getEvents(t.toCharArray()) ?: return
        for (e in evs) web.dispatchKeyEvent(e)
    }

    fun key(code: Int) {
        val now = SystemClock.uptimeMillis()
        web.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        web.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    /** Puts the cursor in the page's main text box (search field etc.), if there is one. */
    fun focusFirstField() {
        web.evaluateJavascript("""(function(){var a=document.activeElement;
            if(a && (a.isContentEditable||a.tagName==='INPUT'||a.tagName==='TEXTAREA')){StarBridge.focus(a.type||'text',a.placeholder||'');return;}
            var e=document.querySelector('input[type=search],input[type=text],textarea,[contenteditable=true]');
            if(e){e.focus();}})()""", null)
    }

    /** Cloud-game windows: label Android gamepads "standard" (see assets/web/gamepad_standard.js). */
    var gamepadShim = false
    /** Video sound follows the window left/right (see assets/web/spatial_audio.js). */
    var spatialAudio = false
    private var pan = 0f

    private fun inject() {
        web.evaluateJavascript(BRIDGE_JS, null)
        if (gamepadShim) padJs(web.context)?.let { web.evaluateJavascript(it, null) }
        if (spatialAudio) asset(web.context, "web/spatial_audio.js")?.let { web.evaluateJavascript(it, null); setPan(pan, force = true) }
    }

    /** -1 = all left, 1 = all right. */
    fun setPan(v: Float, force: Boolean = false) {
        if (!spatialAudio || (!force && kotlin.math.abs(v - pan) < 0.02f)) return
        pan = v
        web.evaluateJavascript("window.__starPan&&window.__starPan(${"%.3f".format(java.util.Locale.US, v)})", null)
    }

    inner class Bridge {
        @JavascriptInterface fun focus(type: String?, hint: String?) {
            main.post { hasEditableFocus = true; events.onEditableFocus(this@WebTab, true, hint?.take(80) ?: "") }
        }
        @JavascriptInterface fun blur() {
            main.post { hasEditableFocus = false; events.onEditableFocus(this@WebTab, false, "") }
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            val scheme = u.scheme?.lowercase() ?: ""
            if (scheme == "http" || scheme == "https") {
                val g = u.host == "accounts.google.com"
                if (g != googleSignIn) { googleSignIn = g; applyUa() }
                if (g) events.onNotice(this@WebTab, Notice.GOOGLE_SIGNIN)
                return false
            }
            if (scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") return false
            events.onExternal(this@WebTab, u)
            return true
        }

        override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) {
            url = u
            hasEditableFocus = false
            failedOffline = false
            events.onUrl(this@WebTab, u)
            inject()
        }

        override fun onPageFinished(view: WebView, u: String) {
            url = u
            events.onUrl(this@WebTab, u)
            inject()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
            if (!request.isForMainFrame) return
            val offline = WebErrors.isOffline(error.errorCode, hasNetwork(view.context))
            failedOffline = offline
            events.onNotice(this@WebTab, if (offline) Notice.OFFLINE else Notice.ERROR, error.description?.toString() ?: "")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            events.onCrashed(this@WebTab)
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onReceivedTitle(view: WebView, t: String?) {
            title = t ?: ""
            events.onTitle(this@WebTab, title)
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            // Protected media (Widevine) is needed by film sites and asks nothing of the person.
            val res = request.resources
            if (res.all { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }) { request.grant(res); return }
            request.deny()
            val what = res.joinToString(",") {
                when (it) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "mic"
                    else -> "other"
                }
            }
            events.onNotice(this@WebTab, Notice.PERMISSION, what)
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
            events.onNotice(this@WebTab, Notice.LOCATION)
        }

        override fun onShowFileChooser(webView: WebView?, filePathCallback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
            filePathCallback?.onReceiveValue(null)
            events.onNotice(this@WebTab, Notice.FILE)
            return true
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            events.onFullscreen(this@WebTab, view) { callback.onCustomViewHidden() }
        }

        override fun onHideCustomView() { events.onFullscreen(this@WebTab, null, null) }

        override fun onJsAlert(view: WebView?, u: String?, message: String?, result: JsResult): Boolean {
            events.onJsDialog(this@WebTab, "alert", message ?: "", null) { _, _ -> result.confirm() }; return true
        }

        override fun onJsConfirm(view: WebView?, u: String?, message: String?, result: JsResult): Boolean {
            events.onJsDialog(this@WebTab, "confirm", message ?: "", null) { ok, _ -> if (ok) result.confirm() else result.cancel() }; return true
        }

        override fun onJsPrompt(view: WebView?, u: String?, message: String?, def: String?, result: JsPromptResult): Boolean {
            events.onJsDialog(this@WebTab, "prompt", message ?: "", def) { ok, v -> if (ok) result.confirm(v ?: "") else result.cancel() }; return true
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage?) = true // keep page logs out of the phone log
    }

    fun destroy() {
        web.stopLoading()
        web.webChromeClient = null
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.destroy()
    }

    companion object {
        @Volatile private var padJsCache: String? = null
        private fun padJs(c: Context): String? = padJsCache ?: asset(c, "web/gamepad_standard.js")?.also { padJsCache = it }

        private val assetCache = java.util.concurrent.ConcurrentHashMap<String, String>()
        private fun asset(c: Context, path: String): String? = assetCache[path] ?: runCatching {
            c.assets.open(path).bufferedReader().use { it.readText() }
        }.getOrNull()?.also { assetCache[path] = it }

        /** Reports focus/blur of text fields and swaps <select> popups for an in-page list. */
        val BRIDGE_JS = """(function(){
 if (window.__starOS) return; window.__starOS = 1;
 function ed(e){ if(!e) return false; if(e.isContentEditable) return true; var t=(e.tagName||'').toLowerCase();
   if(t==='textarea') return !e.readOnly && !e.disabled;
   if(t==='input'){ var ty=(e.getAttribute('type')||'text').toLowerCase();
     return ['text','search','email','url','tel','password','number'].indexOf(ty)>=0 && !e.readOnly && !e.disabled; }
   return false; }
 function hint(e){ return e.getAttribute('aria-label')||e.getAttribute('placeholder')||''; }
 document.addEventListener('focusin', function(ev){ var e=ev.target; if(ed(e)) StarBridge.focus(e.getAttribute('type')||'text', hint(e)); }, true);
 document.addEventListener('focusout', function(){ setTimeout(function(){ var a=document.activeElement; if(!ed(a) && !(a && a.tagName==='IFRAME')) StarBridge.blur(); }, 200); }, true);
 if (ed(document.activeElement)) StarBridge.focus('text', hint(document.activeElement));
 var open=null;
 function close(){ if(open){ open.remove(); open=null; } }
 function pick(sel){
   close();
   var o=document.createElement('div');
   o.style.cssText='position:fixed;inset:0;background:rgba(0,0,0,.55);z-index:2147483647;display:flex;align-items:center;justify-content:center;';
   var box=document.createElement('div');
   box.style.cssText='background:#161a22;color:#f2f5f8;border-radius:18px;min-width:50%;max-width:90%;max-height:80%;overflow:auto;padding:10px;font:20px system-ui,sans-serif;box-shadow:0 8px 40px rgba(0,0,0,.6)';
   for (var i=0;i<sel.options.length;i++){ (function(i){
     var op=sel.options[i]; if(op.hidden) return;
     var b=document.createElement('div'); b.textContent=op.text;
     b.style.cssText='padding:16px 18px;border-radius:12px;cursor:pointer;'+(i===sel.selectedIndex?'background:#2b3a4f;':'')+(op.disabled?'opacity:.4;':'');
     b.onmouseenter=function(){ if(i!==sel.selectedIndex) b.style.background='#232a36'; };
     b.onmouseleave=function(){ if(i!==sel.selectedIndex) b.style.background=''; };
     b.addEventListener('click', function(ev){ ev.stopPropagation(); if(op.disabled) return; sel.selectedIndex=i;
       sel.dispatchEvent(new Event('input',{bubbles:true})); sel.dispatchEvent(new Event('change',{bubbles:true})); close(); });
     box.appendChild(b); })(i); }
   o.appendChild(box); o.addEventListener('click', close);
   document.documentElement.appendChild(o); open=o;
 }
 function trap(ev){ var s=ev.target && ev.target.closest && ev.target.closest('select'); if(!s || s.multiple || s.disabled) return;
   ev.preventDefault(); ev.stopPropagation(); pick(s); }
 document.addEventListener('touchstart', trap, {capture:true, passive:false});
 document.addEventListener('mousedown', trap, true);
})();"""
    }
}

/** Whether the phone has any network that says it reaches the internet. */
fun hasNetwork(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val caps = try { cm.getNetworkCapabilities(cm.activeNetwork) } catch (_: Throwable) { null } ?: return false
    return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
