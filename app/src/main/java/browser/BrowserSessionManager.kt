package com.abdallahaler.admglass.browser

import androidx.webkit.*
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

data class BrowserTabState(
    val id: Int,
    val sessionId: String = UUID.randomUUID().toString().take(8),
    val committedUrl: String = "",
    val title: String = "صفحة البداية",
    val isStartPage: Boolean = true,
    val isLoading: Boolean = false,
    val progress: Int = 100,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isPrivate: Boolean = false,
    val desktopMode: Boolean = false,
    val strictNavigation: Boolean = false,
    val lightShield:Boolean=false,
    val pinned:Boolean=false,
    val episode: String = "",
    val player: PlayerSignal? = null,
    val openerId: Int? = null,
    val trail:List<PageStep> = emptyList(),
    val pendingLink: String? = null,
    val pendingFile: MediaCandidate? = null,
    val heldLink: String? = null,
    val compatibilityPage: String? = null,
    val privateBypass: String? = null,
    val blockedRequests: Int = 0,
    val blockedHosts: Map<String,Int> = emptyMap(),
    val privateAllows: Set<String> = emptySet(),
    val blockedStatus: Int? = null,
    val mainFrameError: String? = null,
    val rendererCrashed: Boolean = false,
    val firstFrameCommitted: Boolean = false,
) {
    val isHttps: Boolean get() = committedUrl.startsWith("https://", ignoreCase = true)
    val displayHost: String
        get() = if (isStartPage || committedUrl.isBlank()) ""
        else runCatching { Uri.parse(committedUrl).host.orEmpty().removePrefix("www.") }.getOrDefault(committedUrl)
}

data class BrowserUiState(
    val tabs: List<BrowserTabState> = listOf(BrowserTabState(id = 1)),
    val activeTabId: Int = 1,
    val searchEngine: SearchEngine = SearchEngine.GOOGLE,
    val detectedForActiveTab: List<MediaCandidate> = emptyList(),
    val activeSiteRecognition: SitePageRecognition? = null,
    val probingCount: Int = 0,
    val watched: List<BrowserHistoryItem> = emptyList(),
    val history: List<BrowserHistoryItem> = emptyList(),
    val chromeHidden:Boolean=false,
    val fullScreenReadingMode: Boolean = false,
    val hasFullscreenVideo: Boolean = false,
    val webViewVersion: String = "System WebView",
    val liveWebViewCount: Int = 0,
    val maxLiveWebViews: Int = 3,
    val canReopen: Boolean = false,
    val ruleCount: Int = 0,
    val resourceAllows: Set<String> = emptySet(),
    val ruleVersion: String = BUNDLED_VERSION,
    val ruleStatus: String = "loading",
    val shieldExceptions: Set<String> = emptySet(),
    val jsDisabledHosts: Set<String> = emptySet(),
    val webDarkMode: Boolean = false,
    val reloadCounter: Int = 0,
) {
    val activeTab: BrowserTabState
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
}

object BrowserTabExportHelper {
    fun normalRedactedUrls(tabs: List<BrowserTabState>): List<String> = tabs
        .filter { !it.isPrivate && !it.isStartPage && it.committedUrl.isNotBlank() }
        .map { com.abdallahaler.admglass.downloads.InspectorRedactor.sanitize(it.committedUrl) }
}

/**
 * Bounded Multi-Tab Browser Session Manager with Multi-Layer Live Media Detection:
 * - Separates live WebView engine lifecycle from Compose UI chrome (bounded LRU pool of up to 3 WebViews).
 * - Multi-layer media detection:
 *   1. DOM + `<video>` / `<audio>` / `<source>` / `<track>` (VTT/SRT) / JSON-LD `VideoObject` / `og:video` / Performance resources / honest MSE `blob:` detection.
 *   2. Live JS observer (`AdmMediaBridge`) hooked into `play`, `loadedmetadata`, `MutationObserver`, SPA `history.pushState`/`popstate`, and read-only `fetch`/`XHR` `Content-Type` metadata (NEVER logging cookies, tokens, or auth headers!).
 *   3. `shouldInterceptRequest` + `DownloadListener` network capture.
 *   4. Site-specific video & playlist recognition (`BrowserSiteRecognizer`) wired into existing extractors without duplicating libraries or bypassing DRM.
 */
class BrowserSessionManager(
    context: Context,
    private val maxLiveWebViews: Int = 3,
    private val siteVideoExtractor: (suspend (String) -> MediaCandidate?)? = null,
) {
    companion object {
        const val UNIVERSITY_PORTAL_URL = "https://students.up.edu.ps/"
        /**
         * Upgraded Read-Only DOM & Performance Media Scanner:
         * - Captures `<video>`, `<audio>`, `<source>`, `<track>` (VTT/SRT subtitles), `og:video`, JSON-LD `VideoObject.contentUrl`,
         *   Performance resource entries (`.m3u8`/`.mpd`/`.mp4`/`.mkv`/`.webm`/`.vtt`/`.srt`), `<img>`, `<picture>`, and `<a href>`.
         * - Recognizes `blob:` MSE playback sources honestly instead of dropping `<video>` tags!
         * - NEVER reads passwords, form fields, cookies, or Authorization headers.
         */
        const val DOM_STRUCTURED_MEDIA_SCAN_JS = """
(function(){
  var out=[];
  var seen={};
  var pageTitle=(document.title||'').trim();
  var ogEl=document.querySelector('meta[property="og:title"]');
  var ogTitle=ogEl&&ogEl.content?ogEl.content.trim():'';
  var ogImgEl=document.querySelector('meta[property="og:image"]');
  var ogImg=ogImgEl&&ogImgEl.content?ogImgEl.content.trim():'';
  var jsonLdTitle='';
  var jsonLdVideo='';
  var jsonLdThumb='';
  try{
    document.querySelectorAll('script[type="application/ld+json"]').forEach(function(sc){
      var parsed=JSON.parse(sc.textContent||'{}');
      var arr=Array.isArray(parsed)?parsed:[parsed];
      arr.forEach(function(item){
        if(item && (item['@type']==='VideoObject' || item['@type']==='AudioObject')){
          if(!jsonLdTitle && item.name) jsonLdTitle=String(item.name).trim();
          if(!jsonLdVideo && item.contentUrl) jsonLdVideo=String(item.contentUrl).trim();
          if(!jsonLdThumb && item.thumbnailUrl){
            jsonLdThumb=Array.isArray(item.thumbnailUrl)?String(item.thumbnailUrl[0]||''):String(item.thumbnailUrl);
          }
        }
      });
    });
  }catch(e){}

  function pushItem(url,kind,title,alt,dl,poster,dur,w,h,primary,srclang,isBlob){
    if(!url || window.__admOldSources?.has(url)) return;
    var okHttp=(url.indexOf('http://')===0 || url.indexOf('https://')===0);
    var okBlob=(isBlob && url.indexOf('blob:')===0);
    if(!okHttp && !okBlob) return;
    if(seen[url]) return;
    seen[url]=true;
    out.push({
      url:url, kind:kind, title:title||'', alt:alt||'', download:dl||'',
      poster:poster||jsonLdThumb||ogImg||'', duration:isFinite(dur)&&dur>0?Math.round(dur):0,
      width:w||0, height:h||0, pageTitle:pageTitle, ogTitle:ogTitle,
      jsonLdTitle:jsonLdTitle, isPrimary:!!primary, srclang:srclang||'', isBlob:!!isBlob
    });
  }

  if(jsonLdVideo){
    pushItem(jsonLdVideo,'video',jsonLdTitle,'','',jsonLdThumb||ogImg,0,0,0,true,'',false);
  }
  document.querySelectorAll('meta[property="og:video"], meta[property="og:video:url"], meta[property="og:video:secure_url"]').forEach(function(m){
    if(m.content) pushItem(m.content,'video',ogTitle||pageTitle,'','',ogImg,0,0,0,true,'',false);
  });

  var vids=document.querySelectorAll('video');
  vids.forEach(function(v,idx){
    var s=v.currentSrc||v.src||'';
    var t=v.getAttribute('title')||v.getAttribute('aria-label')||'';
    var p=v.poster||ogImg||'';
    var isBlob=s.indexOf('blob:')===0;
    pushItem(s,'video',t,'','',p,v.duration,v.videoWidth,v.videoHeight,vids.length===1||idx===0,'',isBlob);
    v.querySelectorAll('source').forEach(function(src){
      var su=src.src||'';
      pushItem(su,'video',t,'','',p,v.duration,v.videoWidth,v.videoHeight,vids.length===1,'',su.indexOf('blob:')===0);
    });
    v.querySelectorAll('track').forEach(function(tr){
      if(tr.src) pushItem(tr.src,'track',tr.label||tr.srclang||'Subtitles','','','',0,0,0,false,tr.srclang||'',false);
    });
  });

  var auds=document.querySelectorAll('audio');
  auds.forEach(function(a,idx){
    var s=a.currentSrc||a.src||'';
    var t=a.getAttribute('title')||a.getAttribute('aria-label')||'';
    pushItem(s,'audio',t,'','','',a.duration,0,0,auds.length===1||idx===0,'',s.indexOf('blob:')===0);
    a.querySelectorAll('source').forEach(function(src){
      var su=src.src||'';
      pushItem(su,'audio',t,'','','',a.duration,0,0,auds.length===1,'',su.indexOf('blob:')===0);
    });
  });

  try{
    if(window.performance && performance.getEntriesByType){
      var res=performance.getEntriesByType('resource')||[];
      for(var i=0;i<res.length && out.length<200;i++){
        if(res[i].startTime < (window.__admRouteStart||0)) continue;
        var ru=res[i].name||'';
        if(/\.(m3u8?|mpd|mp4|mkv|webm|mov|m4a|mp3|flac|vtt|srt)(\?|$)/i.test(ru) || /mime=video|mime=audio/i.test(ru)){
          var k=/\.(vtt|srt)(\?|$)/i.test(ru)?'track':(/\.(m4a|mp3|flac)(\?|$)/i.test(ru)?'audio':'video');
          pushItem(ru,k,'','','',ogImg,0,0,0,k==='video','',false);
        }
      }
    }
  }catch(e){}

  document.querySelectorAll('picture source[srcset], img').forEach(function(el){
    if(out.length>=220) return;
    if(el.tagName==='IMG'){
      var s=el.currentSrc||el.src||'';
      var w=el.naturalWidth||el.width||0;
      var h=el.naturalHeight||el.height||0;
      var fig=el.closest('figure');
      var cap=fig&&fig.querySelector('figcaption')?fig.querySelector('figcaption').textContent.trim():'';
      pushItem(s,'img',cap||el.title||'',el.alt||'','','',0,w,h,false,'',false);
    }else{
      var ss=(el.getAttribute('srcset')||'').split(',')[0].trim().split(' ')[0];
      pushItem(ss,'img','','','','',0,0,0,false,'',false);
    }
  });

  document.querySelectorAll('a[href]').forEach(function(a){
    if(out.length>=260) return;
    var h=a.href||'';
    var dl=a.getAttribute('download')||'';
    if(dl || /\.(pdf|docx?|pptx?|xlsx?|epub|zip|rar|7z|tar|gz|apk|mp4|mkv|webm|mov|mp3|m4a|flac|wav|ogg|vtt|srt|gif|png|jpe?g|webp|m3u8?|mpd)(\?|$)/i.test(h) || h.indexOf('drive.google.com')>=0){
      var txt=(a.textContent||'').trim().slice(0,120);
      pushItem(h,'link',a.title||txt,'',dl,'',0,0,0,false,'',false);
    }
  });
  return JSON.stringify(out);
})();
"""

        /**
         * Lightweight Read-Only Live Media & SPA Observer (Prompt #2 Section 7):
         * - Installs once per document (`window.__admMediaHooked`).
         * - Watches `play` / `loadedmetadata` events on `<video>`/`<audio>`, SPA route transitions
         *   (`history.pushState`/`replaceState`/`popstate`), and non-intrusive `fetch`/`XHR` response
         *   `Content-Type` headers (strictly URL + MIME only; NEVER accesses or logs cookies/tokens/auth).
         */
        const val LIVE_MEDIA_OBSERVER_JS = """
(function(){
  if(window.__admMediaHooked) return;
  window.__admMediaHooked=true;
  var bridge=window.__admMediaBridge;
  if(!bridge) return;
  var lastUrl=location.href;
  var seenNet={};
  function snapshot(){
    var old=new Set();
    document.querySelectorAll('video,audio,source,track,meta[property^="og:video"]').forEach(function(n){
      [n.currentSrc,n.src,n.content].forEach(function(v){ if(v) old.add(v); });
    });
    return old;
  }
  var prior=snapshot();

  function isMediaMime(ct){
    if(!ct) return false;
    var l=ct.toLowerCase();
    return l.indexOf('mpegurl')>=0 || l.indexOf('dash+xml')>=0 || l.indexOf('video/')===0 ||
           l.indexOf('audio/')===0 || l.indexOf('text/vtt')>=0 || l.indexOf('x-subrip')>=0;
  }

  function reportNet(url,mime){
    if(!url || !isMediaMime(mime)) return;
    if(url.indexOf('http://')!==0 && url.indexOf('https://')!==0) return;
    var key=url.split('#')[0];
    if(seenNet[key]) return;
    seenNet[key]=true;
    try{ bridge.onLiveMediaResource(url, mime, document.title||'',location.href); }catch(e){}
  }

  function notifySpa(){
    if(location.href && location.href!==lastUrl){
      window.__admOldSources=prior;
      window.__admRouteStart=performance.now();
      prior=new Set();
      lastUrl=location.href;
      seenNet={};
      try{ bridge.onSpaUrlChanged(lastUrl, document.title||''); }catch(e){}
    }
  }

  try{
    var origPush=history.pushState;
    history.pushState=function(){ var r=origPush.apply(this,arguments); notifySpa(); return r; };
    var origReplace=history.replaceState;
    history.replaceState=function(){ var r=origReplace.apply(this,arguments); notifySpa(); return r; };
    window.addEventListener('popstate', function(){ notifySpa(); }, true);
    window.addEventListener('hashchange', function(){ notifySpa(); }, true);
  }catch(e){}

  try{
    var timer;
    new MutationObserver(function(records){
      var selector='video,audio,source,track,a[href],meta[property^="og:video"]';
      if(!records.some(function(r){
        if(r.type==='attributes') return r.target.matches(selector);
        return Array.from(r.addedNodes).some(function(n){return n.nodeType===1 && (n.matches(selector)||n.querySelector(selector));});
      })) return;
      clearTimeout(timer);
      timer=setTimeout(function(){
        prior=snapshot();
        try{bridge.onMediaPlaybackEvent(location.href);}catch(e){}
      },300);
    }).observe(document,{subtree:true,childList:true,attributes:true,attributeFilter:['href','src','download']});
    var lastPlayPing=0;
    function onPlayOrMeta(e){
      if(e.target?.currentSrc) window.__admOldSources?.delete(e.target.currentSrc);
      prior=snapshot();
      var now=Date.now();
      if(now-lastPlayPing<600) return;
      lastPlayPing=now;
      try{ bridge.onMediaPlaybackEvent(location.href); }catch(e){}
    }
    document.addEventListener('play', onPlayOrMeta, true);
    document.addEventListener('loadedmetadata', onPlayOrMeta, true);
  }catch(e){}

  try{
    if(window.fetch){
      var origFetch=window.fetch;
      window.fetch=function(){
        var owner=location.href;
        var p=origFetch.apply(this, arguments);
        try{
          p.then(function(resp){
            if(owner===location.href && resp && resp.url && resp.headers){
              var ct=resp.headers.get('content-type')||'';
              if(isMediaMime(ct)) reportNet(resp.url, ct);
            }
          }).catch(function(){});
        }catch(e){}
        return p;
      };
    }
  }catch(e){}

  try{
    var origOpen=XMLHttpRequest.prototype.open;
    var origSend=XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open=function(m,u){
      this.__admUrl=typeof u==='string'?u:'';
      return origOpen.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send=function(){
      var xhr=this, owner=location.href;
      xhr.addEventListener('readystatechange', function(){
        if(owner===location.href && (xhr.readyState===2 || xhr.readyState===4)){
          try{
            var ct=xhr.getResponseHeader('content-type')||'';
            var u=xhr.responseURL||xhr.__admUrl||'';
            if(isMediaMime(ct)) reportNet(u, ct);
          }catch(e){}
        }
      });
      return origSend.apply(this, arguments);
    };
  }catch(e){}
})();
"""
    }

    private data class LiveWebViewSlot(
        val tabId: Int,
        val sessionId: String,
        val webView: WebView,
    )

    private val playerScript by lazy { appContext.assets.open("browser/player.js").bufferedReader().use { it.readText() } }
    private val channels = mutableMapOf<Int, JavaScriptReplyProxy>()

    fun seekSavedPosition() {
        val tab = _state.value.activeTab
        val seconds = tab.player?.resume ?: return
        if (seconds > 0 && !tab.isPrivate) runCatching { channels[tab.id]?.postMessage(seconds.toString()) }
    }

    private fun installPlayer(web: WebView, id: Int) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val rules = setOf("*")
        var window = 0L
        var count = 0
        val framePages = java.util.WeakHashMap<JavaScriptReplyProxy, String>()
        WebViewCompat.addWebMessageListener(web, "AdmPlayer21", rules) { view, message, origin, main, reply ->
            if (view !== liveSlots[id]?.webView || origin.host == null ||
                origin.scheme !in setOf("http","https")) return@addWebMessageListener
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - window > 1000) { count = 0; window = now }
            if (++count > 16 || message.type != WebMessageCompat.TYPE_STRING) return@addWebMessageListener
            val data = message.data?.takeIf { it.length <= 5000 } ?: return@addWebMessageListener
            val json = runCatching { org.json.JSONObject(data) }.getOrNull() ?: return@addWebMessageListener
            val tab = _state.value.tabs.find { it.id == id } ?: return@addWebMessageListener
            val page = tab.committedUrl
            if (view.url != page || tab.isStartPage || tab.mainFrameError != null) return@addWebMessageListener
            if (json.has("label")) {
                if (!main || page != json.optString("page")) return@addWebMessageListener
                val label = json.optString("label").trim().take(180)
                if (label.isBlank() || "://" in label) return@addWebMessageListener
                updateTab(id) { it.copy(episode = label) }
                if (!tab.isPrivate) {
                    savePages(_state.value.history.map { if (it.url == page) it.copy(title = label) else it })
                    if (_state.value.watched.any { it.url == page && it.title != label })
                        saveWatch(_state.value.watched.map { if (it.url == page) it.copy(title = label) else it })
                }
                val gen = registry.currentGeneration(id)
                registry.list(id).filter { it.isVideoLike && (it.source == "Player" || it.isTitleEstimated) && it.userEditedName == null &&
                    it.titleSource.rank <= TitleSource.ELEMENT_METADATA.rank }.forEach { c ->
                    registry.updateCandidate(id,c.url,gen) { it.copy(displayTitle = label,
                        titleSource = TitleSource.ELEMENT_METADATA, isTitleEstimated = false) }
                }
                if (_state.value.activeTabId == id) _state.update { it.copy(detectedForActiveTab = registry.list(id)) }
                return@addWebMessageListener
            }
            if (!json.has("src") || json.optString("event") !in setOf(
                "loadedmetadata", "playing", "pause", "seeked", "timeupdate", "ended", "encrypted", "scan"
            )) return@addWebMessageListener
            val src = json.optString("src").take(4096)
            val duration = json.optInt("duration").coerceIn(0,604800)
            val seconds = json.optInt("time").coerceIn(0,duration)
            val host = origin.toString()
            val entry = if (tab.isPrivate) null else _state.value.history.find { it.url == page }
            val bookmark = if (tab.isPrivate) null else _state.value.watched.find { it.url == page }
            val saved = resumePoint(bookmark ?: entry,host,duration)
            val event = json.optString("event")
            val previousPage = framePages[reply]
            if (previousPage != null && previousPage != page && event !in setOf("loadedmetadata","playing"))
                return@addWebMessageListener
            framePages[reply] = page
            val pending = when {
                event == "ended" || event == "seeked" -> 0
                tab.player?.origin == host && tab.player.duration == duration && tab.player.resume > 0 -> tab.player.resume
                seconds < saved - 3 -> saved
                else -> 0
            }
            if (tab.player?.origin != null && tab.player.origin != host && tab.player.duration >= 60 &&
                duration < 30 && !json.optBoolean("locked")) return@addWebMessageListener
            val signal = PlayerSignal(host, seconds, duration, !main, src.isBlank() || src.startsWith("blob:"),
                json.optBoolean("locked"), pending.takeIf { seconds < it - 2 } ?: 0)
            channels[id] = reply
            updateTab(id) { it.copy(player = signal) }
            if (entry != null && duration >= 30 && signal.resume == 0 &&
                (seconds >= 5 || event == "ended" || event == "seeked")) {
                val pos = if (event == "ended" || seconds >= duration - 3) 0 else seconds
                savePages(_state.value.history.map { if (it.url == page)
                    it.copy(seconds = pos, origin = host, duration = duration) else it })
                val watched = entry.copy(seconds = if (event == "ended" || seconds >= duration - 3) duration else pos,
                    duration = duration, origin = host, visitedAt = System.currentTimeMillis(),
                    title = tab.episode.ifBlank { entry.title })
                saveWatch((listOf(watched) + _state.value.watched.filterNot { it.url == page }).take(120))
            }
            val candidate = playerCandidate(src,page,tab.episode.ifBlank { tab.title },signal,
                json.optInt("width"), json.optInt("height")) ?: return@addWebMessageListener
            val gen = registry.currentGeneration(id)
            registry.record(id, candidate, gen)
            if(candidate.category==MediaCategory.STREAM && event!="timeupdate")
                scheduleBoundedMetadataProbes(id,gen,listOf(candidate))
            if (tab.episode.isNotBlank()) registry.updateCandidate(id, src, gen) { old ->
                if (old.userEditedName == null && old.titleSource.rank <= TitleSource.ELEMENT_METADATA.rank)
                    old.copy(displayTitle = tab.episode, titleSource = TitleSource.ELEMENT_METADATA, isTitleEstimated = false)
                else old
            }
            if (_state.value.activeTabId == id) _state.update { it.copy(detectedForActiveTab = registry.list(id)) }
        }
        WebViewCompat.addDocumentStartJavaScript(web, playerScript, rules)
    }

    private val appContext = context.applicationContext
    private val cosmeticScript by lazy { appContext.assets.open("browser/cosmetic.js").bufferedReader().use { it.readText() } }
    private val desktopScript by lazy { appContext.assets.open("browser/desktop.js").bufferedReader().use { it.readText() } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tabStore = TabStore(appContext)
    private val restored = tabStore.read()
    private val nextTabId = AtomicInteger(restored.first.maxOf { it.id } + 1)
    private val previews = android.util.LruCache<Int, Bitmap>(12)
    fun preview(id: Int): Bitmap? = previews.get(id)

    fun capturePreview(id: Int) {
        val item = _state.value.tabs.find { it.id == id } ?: return
        if (item.isPrivate || item.isStartPage || journalKey(item.committedUrl,false) == null) return
        val web = liveSlots[id]?.webView ?: return
        if (web.width < 1 || web.height < 1 || web.url != item.committedUrl) return
        runCatching {
            val bmp = Bitmap.createBitmap(240, 160, Bitmap.Config.RGB_565)
            val canvas = android.graphics.Canvas(bmp)
            val scale = 240f / web.width
            canvas.scale(scale,scale)
            canvas.translate(-web.scrollX.toFloat(),-web.scrollY.toFloat())
            web.draw(canvas)
            previews.put(id, bmp)
        }
    }
    private val registry = PerTabMediaRegistry(maxPerTab = 250)
    private val probeScheduler = BrowserMediaProbeScheduler(maxConcurrent = 2)
    private val liveSlots = LinkedHashMap<Int, LiveWebViewSlot>(maxLiveWebViews + 1, 0.75f, true)
    private val savedBundles = LinkedHashMap<Int, Bundle>()
    private val pendingProbes = mutableMapOf<Int,LinkedHashMap<String,MediaCandidate>>()
    private val probeJobs = HashMap<Int, Job>()
    private val siteJobs = HashMap<Int, Job>()
    private val tabSiteRecognitions = HashMap<Int, SitePageRecognition?>()
    private val livePlayScanJobs = HashMap<Int, Job>()

    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    private val webViewVersionStr: String = if (Build.VERSION.SDK_INT >= 26) {
        runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull() ?: "System WebView"
    } else "System WebView"

    private val journal = BrowserJournal(appContext)
    private val watchStore = BrowserJournal(appContext,"watch-history")
    private val _state = MutableStateFlow(
        BrowserUiState(
            tabs = restored.first, activeTabId = restored.second,
            history = journal.read(),
            watched = watchStore.read().ifEmpty { journal.read().filter { it.duration > 0 && it.seconds > 0 } },
            webViewVersion = webViewVersionStr,
            maxLiveWebViews = maxLiveWebViews,
        )
    )
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    private val protectionPrefs = appContext.getSharedPreferences("browser-protection", Context.MODE_PRIVATE)
    private val supplement = appContext.assets.open("shield/blockads/domains.txt").bufferedReader().use { it.readLines() }
    private val updates = ShieldUpdates(appContext,supplement)
    @Volatile private var shield: BrowserShield? = BrowserShield.parse(supplement.asSequence())

    init {
        scope.launch {
            state.map { it.tabs to it.activeTabId }.distinctUntilChanged()
                .map { (tabs,active) -> BrowserUiState(tabs = tabs, activeTabId = active).records() }
                .distinctUntilChanged().collect { tabStore.save(it) }
        }
        _state.update { it.copy(shieldExceptions = protectionPrefs.getStringSet("allow", emptySet()).orEmpty().toSet(),
            resourceAllows = protectionPrefs.getStringSet("resources",emptySet()).orEmpty().toSet(),
            jsDisabledHosts = protectionPrefs.getStringSet("js_off", emptySet()).orEmpty().toSet()) }
        changeRules("load")
    }

    fun changeRules(action: String) {
        val state = _state.value
        if (action != "load" && state.ruleStatus == "loading") return
        _state.update { it.copy(ruleStatus = "loading") }
        scope.launch(Dispatchers.IO) {
            try {
                val next = when (action) {
                    "reset" -> updates.reset()
                    "check" -> updates.refresh(state.ruleVersion)
                    else -> updates.load()
                }
                if (next != null) shield = next.rules
                _state.update { it.copy(ruleCount = shield?.size ?: -1,
                    ruleVersion = next?.version ?: it.ruleVersion,
                    ruleStatus = when {
                        next == null -> "current"
                        action == "check" -> "updated"
                        action == "reset" -> "reset"
                        else -> "ready"
                    }) }
            } catch (_: Exception) {
                _state.update { it.copy(ruleCount = if (action == "load") -1 else it.ruleCount, ruleStatus = "failed") }
            }
        }
    }

    fun toggleResource(page: String, host: String) {
        val tab = _state.value.activeTab
        if (page != BrowserShield.normalize(Uri.parse(tab.committedUrl).host) || !validHost(page) || !validHost(host)) return
        val key = "$page|$host"
        val prior = if (tab.isPrivate) tab.privateAllows else _state.value.resourceAllows
        val next = if (key in prior) prior - key else prior + key
        if (tab.isPrivate) updateTab(tab.id) { it.copy(privateAllows = next) }
        else {
            _state.update { it.copy(resourceAllows = next) }
            protectionPrefs.edit().putStringSet("resources",next).apply()
        }
    }

    private fun resourceBlocked(tab: BrowserTabState, host: String?, main: Boolean, path: String): Boolean {
        val page = BrowserShield.normalize(Uri.parse(tab.committedUrl).host)
        val resource = BrowserShield.normalize(host)
        if (!main && allowedResource(page,resource,false,if (tab.isPrivate) tab.privateAllows else _state.value.resourceAllows)) return false
        return shield?.block(page,resource,main,protectionEnabled(tab),
            if (!main && (tab.lightShield || tab.compatibilityPage == tab.committedUrl)) "" else path) == true
    }

    fun toggleProtection() {
        val tab = _state.value.activeTab
        val host = BrowserShield.normalize(Uri.parse(tab.committedUrl).host)
        if (host.isBlank()) return
        if (tab.isPrivate) {
            updateTab(tab.id) { it.copy(privateBypass = host.takeUnless { h -> h == it.privateBypass }) }
        } else {
            val prior = _state.value.shieldExceptions
            val next = if (host in prior) prior - host else prior + host
            _state.update { it.copy(shieldExceptions = next) }
            protectionPrefs.edit().putStringSet("allow", next).apply()
        }
        // Avoid replaying POST forms. New requests use this policy immediately.
        liveSlots[tab.id]?.webView?.let { updateCosmetics(it, _state.value.activeTab) }
    }

    fun togglePlayerMode() {
        val tab = _state.value.activeTab
        updateTab(tab.id) { it.copy(compatibilityPage = it.committedUrl.takeUnless { u -> u == it.compatibilityPage }) }
        liveSlots[tab.id]?.webView?.let { updateCosmetics(it, _state.value.activeTab) }
    }

    private fun updateCosmetics(view: WebView, tab: BrowserTabState) {
        view.evaluateJavascript(if (protectionEnabled(tab) && !tab.lightShield && tab.compatibilityPage != tab.committedUrl) cosmeticScript
            else "document.getElementById('adm-cosmetic-20')?.remove()", null)
    }

    private val shelf by lazy { appContext.getSharedPreferences("browser-shelf",0) }
    fun protection(level:Int) {
        val id=_state.value.activeTabId
        updateTab(id){it.copy(lightShield=level==0,strictNavigation=level==2)}
        liveSlots[id]?.webView?.let{updateCosmetics(it,_state.value.activeTab)}
    }
    fun pin(id:Int)=updateTab(id){it.copy(pinned=!it.pinned)}
    fun saveHome(url:String?) { shelf.edit().putString("home",url?.let{journalKey(it,_state.value.activeTab.isPrivate)}).apply() }
    fun homepage()=shelf.getString("home",null)?.let{journalKey(it,false)}
    fun openHome(){homepage()?.let{navigateActive(it)}?:goHome()}
    fun groups()=shelf.all.keys.filter{it.startsWith("g:")}.sorted().map{it.drop(2)}
    fun removeGroup(name:String){shelf.edit().remove("g:"+name).apply()}
    fun saveGroup(name:String){
        val rows=_state.value.records().filter{it.url.isNotEmpty()}.take(32)
        if(rows.isNotEmpty() && name.isNotBlank() && name !in groups())
            shelf.edit().putString("g:"+name,TabCodec.encode(rows)).apply()
    }
    fun restoreGroup(name:String){
        val urls=_state.value.tabs.filterNot{it.isPrivate}.map{it.committedUrl}.toMutableSet()
        val records=TabCodec.decode(shelf.getString("g:"+name,"[]").orEmpty()).first
        val fresh=records.filter{journalKey(it.committedUrl,false)!=null && urls.add(it.committedUrl)}
            .map{it.copy(id=nextTabId.getAndIncrement(),openerId=_state.value.activeTabId)}
        _state.update{it.copy(tabs=it.tabs+fresh)}
    }

    fun isJavaScriptEnabledFor(url: String): Boolean {
        if (url.isBlank()) return true
        val host = runCatching { BrowserShield.normalize(Uri.parse(url).host) }.getOrNull().orEmpty()
        return host.isBlank() || host !in _state.value.jsDisabledHosts
    }

    fun toggleJavaScriptForCurrentHost(): Boolean? {
        val tab = _state.value.activeTab
        if (tab.isStartPage || tab.committedUrl.isBlank()) return null
        val host = runCatching { BrowserShield.normalize(Uri.parse(tab.committedUrl).host) }.getOrNull().orEmpty()
        if (host.isBlank()) return null
        val current = _state.value.jsDisabledHosts
        val enabledNow = host in current
        val next = if (enabledNow) current - host else current + host
        protectionPrefs.edit().putStringSet("js_off", next).apply()
        _state.update { it.copy(jsDisabledHosts = next) }
        liveSlots[tab.id]?.webView?.let { wv ->
            wv.post {
                wv.settings.javaScriptEnabled = enabledNow
                wv.reload()
            }
        }
        return enabledNow
    }

    fun duplicateActiveTab(): Int {
        val src = _state.value.activeTab
        val id = nextTabId.getAndIncrement()
        val hasUrl = !src.isStartPage && src.committedUrl.isNotBlank()
        suspendTab(src.id)
        val copyTab = BrowserTabState(
            id = id,
            openerId = src.id,
            lightShield = src.lightShield,
            strictNavigation = src.strictNavigation,
            desktopMode = src.desktopMode,
            committedUrl = if (hasUrl) src.committedUrl else "",
            title = src.title.ifBlank { if (src.isPrivate) "تبويب خاص (محدود)" else "صفحة البداية" },
            isStartPage = !hasUrl,
            isPrivate = src.isPrivate,
        )
        _state.update { st ->
            st.copy(
                tabs = st.tabs + copyTab,
                probingCount = 0,
                activeTabId = id,
                detectedForActiveTab = emptyList(),
                activeSiteRecognition = null,
            )
        }
        if (hasUrl) navigateActive(src.committedUrl)
        return id
    }

    fun printActiveTab(activity: android.app.Activity): Boolean {
        val tab = _state.value.activeTab
        if (tab.isStartPage || tab.committedUrl.isBlank()) return false
        val wv = liveSlots[tab.id]?.webView ?: return false
        val pm = activity.getSystemService(Context.PRINT_SERVICE) as? android.print.PrintManager ?: return false
        val jobName = (tab.title.ifBlank { tab.displayHost }.ifBlank { "ADM-Page" })
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_")
            .take(64)
        return runCatching {
            val adapter = wv.createPrintDocumentAdapter(jobName)
            pm.print(jobName, adapter, android.print.PrintAttributes.Builder().build())
            true
        }.getOrDefault(false)
    }

    fun saveActivePageArchive(targetDir: java.io.File, onDone: (String?) -> Unit) {
        val tab = _state.value.activeTab
        if (tab.isStartPage || tab.committedUrl.isBlank()) { onDone(null); return }
        val wv = liveSlots[tab.id]?.webView ?: run { onDone(null); return }
        val safeStem = (tab.title.ifBlank { tab.displayHost }.ifBlank { "page" })
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\s]+"), "_")
            .trim('_')
            .take(60)
            .ifBlank { "page" }
        runCatching {
            if (!targetDir.exists()) targetDir.mkdirs()
            val out = java.io.File(targetDir, "${safeStem}_${System.currentTimeMillis() / 1000}.mht")
            wv.post {
                runCatching {
                    wv.saveWebArchive(out.absolutePath, false) { savedPath -> onDone(savedPath) }
                }.onFailure { onDone(null) }
            }
        }.onFailure { onDone(null) }
    }

    fun capturePageSource(onResult: (String) -> Unit) {
        val tab = _state.value.activeTab
        val wv = liveSlots[tab.id]?.webView ?: run { onResult(""); return }
        wv.post {
            runCatching {
                // Strictly bounded DOM outerHTML — NEVER reads document.cookie or localStorage
                wv.evaluateJavascript("(function(){try{return document.documentElement.outerHTML.slice(0,120000);}catch(e){return '';}})()") { raw ->
                    val decoded = if (raw.isNullOrBlank() || raw == "null") "" else {
                        runCatching { org.json.JSONTokener(raw).nextValue()?.toString().orEmpty() }.getOrDefault(raw)
                    }
                    onResult(decoded)
                }
            }.onFailure { onResult("") }
        }
    }

    fun copyableNormalTabUrls(): List<String> = BrowserTabExportHelper.normalRedactedUrls(_state.value.tabs)

    fun toggleStrictNavigation() {
        updateTab(_state.value.activeTabId) { it.copy(strictNavigation = !it.strictNavigation) }
    }

    fun answerLink(allow: Boolean) {
        val tab = _state.value.activeTab
        val link = tab.pendingLink ?: return
        updateTab(tab.id) { it.copy(pendingLink = null) }
        if (allow) newTab(link, tab.isPrivate, tab.id)
        else countBlocked(tab.id, registry.currentGeneration(tab.id))
    }

    private fun handleNavigation(id: Int, target: String, popup: Boolean, gesture: Boolean, redirect: Boolean): Boolean {
        val tab = _state.value.tabs.firstOrNull { it.id == id } ?: return true
        when (NavigationPolicy.decide(tab.committedUrl, target, popup, gesture, redirect,
            tab.firstFrameCommitted, protectionEnabled(tab), shield, tab.strictNavigation)) {
            PageAction.ALLOW -> return false
            PageAction.DENY -> countBlocked(id, registry.currentGeneration(id))
            PageAction.ASK -> if (_state.value.activeTabId == id && tab.pendingLink == null && target.length <= 8192) {
                updateTab(id) { it.copy(pendingLink = target) }
            } else countBlocked(id, registry.currentGeneration(id))
        }
        return true
    }

    fun protectionEnabled(tab: BrowserTabState): Boolean = if (tab.isPrivate) BrowserShield.normalize(Uri.parse(tab.committedUrl).host) != tab.privateBypass else
        BrowserShield.normalize(Uri.parse(tab.committedUrl).host) !in _state.value.shieldExceptions

    private fun countBlocked(id: Int, gen: Int, host: String = "") {
        if (registry.currentGeneration(id) == gen) updateTab(id) {
            val domains = it.blockedHosts
            val updated = if (validHost(host) && (host in domains || domains.size < 60))
                domains + (host to ((domains[host] ?: 0) + 1)) else domains
            it.copy(blockedRequests = it.blockedRequests + 1, blockedHosts = updated)
        }
    }

    fun getFullscreenVideoView(): View? = fullscreenView

    fun exitFullscreenVideo() {
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        fullscreenView = null
        _state.update { it.copy(hasFullscreenVideo = false) }
    }

    fun setFullScreenReadingMode(enabled: Boolean) {
        _state.update { it.copy(chromeHidden=false,fullScreenReadingMode = enabled) }
    }

    fun cycleSearchEngine() {
        _state.update { st ->
            val next = SearchEngine.entries[(SearchEngine.entries.indexOf(st.searchEngine) + 1) % SearchEngine.entries.size]
            st.copy(searchEngine = next)
        }
    }

    private var recentlyClosed: String? = null

    fun reopenLastTab() {
        val url = recentlyClosed ?: return
        recentlyClosed = null
        _state.update { it.copy(canReopen = false) }
        newTab(url)
    }

    private fun savePages(items: List<BrowserHistoryItem>) {
        if (items == _state.value.history) return
        _state.update { it.copy(history = items) }
        journal.save(items)
    }

    private fun saveWatch(items: List<BrowserHistoryItem>) {
        _state.update { it.copy(watched = items) }
        watchStore.save(items)
    }

    fun forgetWatch(url: String? = null) {
        saveWatch(_state.value.watched.filterNot { url == null || it.url == url })
        savePages(_state.value.history.map { if (url == null || it.url == url)
            it.copy(seconds = 0, duration = 0, origin = "") else it })
        _state.update { state -> state.copy(tabs = state.tabs.map {
            if (url == null || it.committedUrl == url) it.copy(player = it.player?.copy(resume = 0)) else it
        }) }
    }

    fun forgetPage(url: String) {
        saveWatch(_state.value.watched.filterNot { it.url == url })
        savePages(_state.value.history.filterNot { it.url == url })
        _state.update { state -> state.copy(tabs = state.tabs.map {
            it.copy(trail=it.trail.filterNot{step->step.url==url},player=if(it.committedUrl==url) it.player?.copy(resume=0) else it.player)
        }) }
    }

    fun clearSessionHistory() {
        saveWatch(emptyList())
        previews.evictAll()
        savePages(emptyList())
        _state.update { state -> state.copy(tabs = state.tabs.map { it.copy(trail=emptyList(),player = it.player?.copy(resume = 0)) }) }
        savedBundles.clear()
        liveSlots.values.forEach { it.webView.clearHistory() }
        recentlyClosed = null
        _state.update { it.copy(history = emptyList(), canReopen = false) }
    }

    private fun suspendTab(id: Int) {
        rememberOffset(id)
        capturePreview(id)
        pendingProbes.remove(id)
        probeJobs.remove(id)?.cancel()
        livePlayScanJobs.remove(id)?.cancel()
        siteJobs.remove(id)?.cancel()
        liveSlots[id]?.webView?.onPause()
    }

    fun newTab(initialUrl: String? = null, isPrivate: Boolean = false, opener: Int? = null, background:Boolean=false): Int {
        if(!background) suspendTab(_state.value.activeTabId)
        val id = nextTabId.getAndIncrement()
        val hasUrl = !initialUrl.isNullOrBlank()
        val tab = BrowserTabState(
            id = id,
            openerId = opener ?: _state.value.activeTabId,
            lightShield = opener!=null && _state.value.activeTab.lightShield,
            strictNavigation = opener != null && _state.value.activeTab.strictNavigation,
            desktopMode = opener != null && _state.value.activeTab.desktopMode,
            committedUrl = initialUrl.orEmpty(),
            title = if (hasUrl) initialUrl!! else if (isPrivate) "تبويب خاص (محدود)" else "صفحة البداية",
            isStartPage = !hasUrl,
            isPrivate = isPrivate,
        )
        if(background){
            _state.update{it.copy(tabs=it.tabs+tab)}
            return id
        }
        _state.update { st ->
            st.copy(
                tabs = st.tabs + tab,
                probingCount = 0,
                activeTabId = id,
                detectedForActiveTab = emptyList(),
                activeSiteRecognition = null,
            )
        }
        if (hasUrl) navigateActive(initialUrl!!)
        return id
    }

    fun switchTab(tabId: Int) {
        if (_state.value.tabs.none { it.id == tabId }) return
        if (tabId == _state.value.activeTabId) return
        suspendTab(_state.value.activeTabId)
        _state.update { st ->
            st.copy(
                probingCount = 0,
                chromeHidden=false, activeTabId = tabId,
                detectedForActiveTab = registry.list(tabId),
                activeSiteRecognition = tabSiteRecognitions[tabId],
            )
        }
        liveSlots[tabId]?.webView?.onResume()
    }

    fun closeTab(tabId: Int) {
        val closing = _state.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (!closing.isPrivate && !closing.isStartPage && Uri.parse(closing.committedUrl).scheme in setOf("http", "https")) {
            recentlyClosed = closing.committedUrl
            _state.update { it.copy(canReopen = true) }
        }
        pendingProbes.remove(tabId)
        probeJobs.remove(tabId)?.cancel()
        siteJobs.remove(tabId)?.cancel()
        livePlayScanJobs.remove(tabId)?.cancel()
        tabSiteRecognitions.remove(tabId)
        registry.clear(tabId)
        previews.remove(tabId)
        savedBundles.remove(tabId)
        replay.remove(tabId)
        channels.remove(tabId)
        liveSlots.remove(tabId)?.let { slot ->
            detachFromParent(slot.webView)
            runCatching {
                slot.webView.removeJavascriptInterface("__admMediaBridge")
                slot.webView.stopLoading()
                slot.webView.onPause()
                slot.webView.destroy()
            }
        }
        _state.update { st ->
            val remaining = st.tabs.filterNot { it.id == tabId }.map {
                if(it.openerId==tabId) it.copy(openerId=closing.openerId?.takeUnless { parent -> parent==it.id }) else it
            }
            if (remaining.isEmpty()) {
                val freshId = nextTabId.getAndIncrement()
                val fresh = BrowserTabState(id = freshId)
                st.copy(
                    tabs = listOf(fresh),
                    activeTabId = freshId,
                    detectedForActiveTab = emptyList(),
                    activeSiteRecognition = null,
                    liveWebViewCount = liveSlots.size,
                )
            } else {
                val nextActive = if (st.activeTabId == tabId)
                    remaining.firstOrNull { it.id == closing.openerId }?.id ?: remaining.last().id
                else st.activeTabId
                st.copy(
                    tabs = remaining,
                    activeTabId = nextActive,
                    detectedForActiveTab = registry.list(nextActive),
                    activeSiteRecognition = tabSiteRecognitions[nextActive],
                    liveWebViewCount = liveSlots.size,
                )
            }
        }
    }

    private fun rememberOffset(id:Int) {
        val view=liveSlots[id]?.webView?:return
        val key=view.url?:return
        updateTab(id){ if(it.isPrivate || it.isLoading || it.isStartPage || it.committedUrl!=key) it
            else it.copy(trail=it.trail.atPosition(key,view.scrollY)) }
    }
    fun goHome() {
        val tab = _state.value.activeTab
        rememberOffset(tab.id)
        savedBundles.remove(tab.id)
        liveSlots.remove(tab.id)?.webView?.let { view ->
            detachFromParent(view)
            view.stopLoading()
            view.onPause()
            view.destroy()
        }
        pendingProbes.remove(tab.id)
        probeJobs.remove(tab.id)?.cancel()
        siteJobs.remove(tab.id)?.cancel()
        livePlayScanJobs.remove(tab.id)?.cancel()
        tabSiteRecognitions.remove(tab.id)
        registry.beginNavigation(tab.id)
        updateTab(tab.id) {
            it.copy(isStartPage = true, committedUrl="", title="صفحة البداية", episode="",player=null,pendingFile=null,heldLink=null,canGoBack=false,canGoForward=false,pendingLink = null, isLoading = false, progress = 100, mainFrameError = null, blockedStatus = null)
        }
        _state.update { it.copy(detectedForActiveTab = emptyList(), activeSiteRecognition = null) }
    }

    fun resolveInputToUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> _state.value.searchEngine.template.format(Uri.encode(trimmed))
        }
    }

    fun navigateActive(rawInput: String) {
        val target = resolveInputToUrl(rawInput)
        val tab = _state.value.activeTab
        // Explicit address-bar and bookmark navigation is already authorized by the user.
        if (NavigationPolicy.decide(tab.committedUrl, target, false, true, false, false,
                protectionEnabled(tab), shield) == PageAction.DENY) {
            countBlocked(tab.id, registry.currentGeneration(tab.id))
            return
        }
        pendingProbes.remove(tab.id)
        probeJobs.remove(tab.id)?.cancel()
        siteJobs.remove(tab.id)?.cancel()
        livePlayScanJobs.remove(tab.id)?.cancel()
        tabSiteRecognitions.remove(tab.id)
        registry.beginNavigation(tab.id)
        updateTab(tab.id) {
            it.copy(
                pendingLink = null,
                committedUrl = target, title = "", episode = "", player = null, pendingFile = null,
                isStartPage = false,
                isLoading = true,
                progress = 10,
                blockedStatus = null,
                mainFrameError = null,
                rendererCrashed = false,
                firstFrameCommitted = false,
            )
        }
        _state.update { it.copy(detectedForActiveTab = emptyList(), activeSiteRecognition = null) }
        liveSlots[tab.id]?.webView?.let { wv ->
            applyPrivacySettings(wv, tab.isPrivate, tab.desktopMode)
            wv.loadUrl(target)
        }
    }

    fun reloadOrStop() {
        val tab = _state.value.activeTab
        val wv = liveSlots[tab.id]?.webView ?: return
        if (tab.isLoading) {
            wv.stopLoading()
            updateTab(tab.id) { it.copy(isLoading = false, progress = 100) }
        } else {
            updateTab(tab.id) { it.copy(mainFrameError = null, blockedStatus = null, rendererCrashed = false) }
            wv.reload()
            _state.update { it.copy(reloadCounter = it.reloadCounter + 1) }
        }
    }

    fun toggleWebDarkMode(): Boolean {
        val next = !_state.value.webDarkMode
        _state.update { it.copy(webDarkMode = next) }
        liveSlots.values.forEach { slot -> applyWebDarkMode(slot.webView, next) }
        return next
    }

    private fun applyWebDarkMode(view: WebView, enabled: Boolean) {
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.ALGORITHMIC_DARKENING)) {
            runCatching { androidx.webkit.WebSettingsCompat.setAlgorithmicDarkeningAllowed(view.settings, enabled) }
        }
        val js = if (enabled) {
            "(function(){var id='__adm_dark';if(!document.getElementById(id)){var s=document.createElement('style');s.id=id;s.textContent='html{filter:invert(0.92) hue-rotate(180deg)!important;background:#111!important;}img,video,picture,canvas,svg{filter:invert(1) hue-rotate(180deg)!important;}';(document.head||document.documentElement).appendChild(s);}})();"
        } else {
            "(function(){var s=document.getElementById('__adm_dark');if(s)s.remove();})();"
        }
        runCatching { view.evaluateJavascript(js, null) }
    }

    private val replay=mutableMapOf<Int,String>()
    fun goBack(): Boolean {
        val tab = _state.value.activeTab
        val wv = liveSlots[tab.id]?.webView
        if (tab.pendingLink != null) {
            answerLink(false)
            return true
        }
        val hasOpener = _state.value.tabs.any { it.id == tab.openerId }
        val history = if (tab.isStartPage) null else wv?.copyBackForwardList()
        val offset = if (history == null) 0 else NavigationPolicy.previousOffset(
            history.currentIndex, { history.getItemAtIndex(it)?.url }, shield, protectionEnabled(tab))
        if (!tab.isStartPage && offset == 0) {
            val popped = tab.popSavedBack { candidateUrl ->
                NavigationPolicy.decide(
                    tab.committedUrl, candidateUrl, false, true, false, false,
                    protectionEnabled(tab), shield,
                ) == PageAction.ALLOW
            }
            if (popped != null) {
                val (previous, nextTrail) = popped
                replay[tab.id] = previous.url
                updateTab(tab.id) { it.copy(trail = nextTrail) }
                navigateActive(previous.url)
                return true
            }
        }
        return when (NavigationPolicy.back(offset < 0, hasOpener)) {
            ReturnAction.HISTORY -> { wv?.goBackOrForward(offset); true }
            ReturnAction.OPENER -> { switchTab(requireNotNull(tab.openerId)); true }
            ReturnAction.LEAVE_BROWSER -> if(!tab.isStartPage){ goHome(); true } else false
        }
    }

    fun goForward(): Boolean {
        val tab = _state.value.activeTab
        val wv = liveSlots[tab.id]?.webView ?: return false
        if (wv.canGoForward()) {
            wv.goForward()
            return true
        }
        return false
    }

    fun toggleDesktopMode() {
        val tab = _state.value.activeTab
        val next = !tab.desktopMode
        updateTab(tab.id) { it.copy(desktopMode = next) }
        liveSlots[tab.id]?.webView?.let { wv ->
            applyPrivacySettings(wv, tab.isPrivate, next)
            if (!tab.isStartPage && !tab.isLoading) wv.reload()
        }
    }

    fun findInPage(query: String) {
        val wv = liveSlots[_state.value.activeTabId]?.webView ?: return
        if (query.isBlank()) wv.clearMatches() else wv.findAllAsync(query)
    }

    fun findNext(forward: Boolean) {
        liveSlots[_state.value.activeTabId]?.webView?.findNext(forward)
    }

    fun clearFindInPage() {
        liveSlots[_state.value.activeTabId]?.webView?.clearMatches()
    }

    fun recoverCrashedTab(tabId: Int) {
        channels.remove(tabId)
        liveSlots.remove(tabId)?.let { slot ->
            detachFromParent(slot.webView)
            runCatching { slot.webView.destroy() }
        }
        updateTab(tabId) { it.copy(rendererCrashed = false, mainFrameError = null) }
    }

    fun updateCandidateTitle(tabId: Int, candidateUrl: String, newName: String) {
        val gen = registry.currentGeneration(tabId)
        val updated = registry.updateCandidate(tabId, candidateUrl, gen) { it.copy(userEditedName = newName.trim().ifBlank { null }) }
        if (_state.value.activeTabId == tabId) {
            _state.update { it.copy(detectedForActiveTab = updated) }
        }
    }

    /**
     * Attaches the real bounded `WebView` for [tabId] into [container] without reloading live pages.
     * Evicts the oldest non-active WebView via `saveState(Bundle)` only when exceeding [maxLiveWebViews].
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun attachTabWebView(container: FrameLayout, tabId: Int) {
        val tab = _state.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.isStartPage || tab.rendererCrashed) {
            container.removeAllViews()
            return
        }
        val existing = liveSlots[tabId]
        val wv = if (existing != null) {
            existing.webView
        } else {
            evictIfOverBudget(keepTabId = tabId)
            val created = createConfiguredWebView(tab)
            liveSlots[tabId] = LiveWebViewSlot(tabId, tab.sessionId, created)
            val saved = savedBundles.remove(tabId)
            val restored = saved != null && runCatching { created.restoreState(saved) }.getOrNull() != null
            if (!restored && tab.committedUrl.isNotBlank()) {
                created.loadUrl(tab.committedUrl)
            }
            _state.update { it.copy(liveWebViewCount = liveSlots.size) }
            created
        }
        if (wv.parent !== container) {
            detachFromParent(wv)
            container.removeAllViews()
            container.addView(
                wv,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        wv.visibility = View.VISIBLE
        wv.onResume()
    }

    /** Called when leaving the Browser destination (`BrowserRoute` disposes) — keeps live WebViews warm without leaving chrome! */
    fun detachActiveFromHost(container: FrameLayout?) {
        container?.removeAllViews()
        liveSlots[_state.value.activeTabId]?.webView?.onPause()
    }

    fun onActivityPause() {
        rememberOffset(_state.value.activeTabId)
        tabStore.save(_state.value.records())
        liveSlots.values.forEach { runCatching { it.webView.onPause() } }
    }

    fun onActivityResume(isBrowserDestinationActive: Boolean) {
        if (isBrowserDestinationActive) {
            liveSlots[_state.value.activeTabId]?.webView?.onResume()
        }
    }

    private var dialogProbe: WebView? = null

    fun destroyAll() {
        dialogProbe?.destroy()
        dialogProbe = null
        probeJobs.values.forEach { it.cancel() }
        probeJobs.clear()
        pendingProbes.clear()
        siteJobs.values.forEach { it.cancel() }
        siteJobs.clear()
        livePlayScanJobs.values.forEach { it.cancel() }
        livePlayScanJobs.clear()
        tabSiteRecognitions.clear()
        liveSlots.values.forEach { slot ->
            detachFromParent(slot.webView)
            runCatching {
                slot.webView.removeJavascriptInterface("__admMediaBridge")
                slot.webView.stopLoading()
                slot.webView.onPause()
                slot.webView.destroy()
            }
        }
        channels.clear()
        liveSlots.clear()
        savedBundles.clear()
        scope.cancel()
    }

    /**
     * Smart Rescan: re-runs DOM scan, re-injects Live Media Observer, triggers Site-Specific
     * Recognition + authorized extractor if applicable, and schedules bounded HEAD/Range/Manifest probes.
     */
    suspend fun scanActiveTabMedia(): List<MediaCandidate> {
        val tab = _state.value.activeTab
        if (tab.isStartPage || tab.committedUrl.isBlank()) return emptyList()
        val tabSnap = tab.id
        val genSnap = registry.currentGeneration(tabSnap)
        val pageUrl = tab.committedUrl
        val wv = liveSlots[tabSnap]?.webView ?: return registry.list(tabSnap)

        // Ensure live observer is installed on the current document
        wv.post { runCatching { wv.evaluateJavascript(LIVE_MEDIA_OBSERVER_JS, null) } }

        // Trigger/refresh site-specific recognition in parallel
        runSiteRecognition(tabSnap, genSnap, pageUrl, tab.title)

        val rawJson = withTimeoutOrNull(2200L) {
            suspendCancellableCoroutine<String?> { cont ->
                wv.post {
                    wv.evaluateJavascript(DOM_STRUCTURED_MEDIA_SCAN_JS) { result ->
                        if (cont.isActive) cont.resume(result)
                    }
                }
            }
        }
        if (_state.value.activeTabId != tabSnap || registry.currentGeneration(tabSnap) != genSnap) return emptyList()
        if (rawJson != null) {
            ingestDomScanJson(tabSnap, genSnap, pageUrl, rawJson)
        }
        val fresh = if (registry.currentGeneration(tabSnap) == genSnap) registry.list(tabSnap) else emptyList()
        if (_state.value.activeTabId == tabSnap) {
            _state.update { it.copy(detectedForActiveTab = fresh) }
        }
        scheduleBoundedMetadataProbes(tabSnap, genSnap, fresh)
        return fresh
    }

    /**
     * Site-specific recognition layer (Prompt #2 §3):
     * Recognizes YouTube, Vimeo, Dailymotion, SoundCloud, TikTok, Instagram, X, Facebook, Twitch,
     * Bilibili, and DRM-only platforms cleanly without duplicating extractor libraries or bypassing DRM.
     */
    private fun runSiteRecognition(tabId: Int, gen: Int, pageUrl: String, pageTitle: String?) {
        siteJobs.remove(tabId)?.cancel()
        val rec = BrowserSiteRecognizer.recognize(pageUrl)
        tabSiteRecognitions[tabId] = rec
        if (_state.value.activeTabId == tabId) {
            _state.update { it.copy(activeSiteRecognition = rec) }
        }
        if (rec == null) return

        // Honest DRM-only disclosure: never pretend it's downloadable, never bypass DRM
        if (!rec.supportsDownloadViaExtractor && rec.kind == RecognizedSiteKind.DRM_PROTECTED_PLATFORM) {
            val drmCand = MediaCandidate(
                id = "drm_${rec.platformName.lowercase()}_${rec.canonicalUrl.hashCode()}",
                discoveryIndex = 0,
                url = rec.canonicalUrl,
                originalFilename = pageTitle?.ifBlank { rec.platformName } ?: rec.platformName,
                displayTitle = pageTitle?.ifBlank { rec.platformName } ?: rec.platformName,
                rawTechnicalName = rec.platformName,
                titleSource = TitleSource.ELEMENT_METADATA,
                isTitleEstimated = false,
                category = MediaCategory.VIDEO,
                containerExt = "mp4",
                source = "SiteRecognizer",
                sourcePage = pageUrl,
                metadataStatus = MetadataStatus.ENRICHED,
                eligibility = DownloadEligibility.DRM_PROTECTED,
                eligibilityReason = rec.restrictionReasonEn,
                streamType = StreamType.SITE_EXTRACTED,
                platformName = rec.platformName,
            )
            val updated = registry.record(tabId, drmCand, expectedGeneration = gen)
            if (_state.value.activeTabId == tabId) {
                _state.update { it.copy(detectedForActiveTab = updated) }
            }
            return
        }

        // For supported video pages, run the injected authorized extractor (NewPipe / yt-dlp) asynchronously
        val extractor = siteVideoExtractor ?: return
        if (!rec.supportsDownloadViaExtractor || rec.kind != RecognizedSiteKind.VIDEO_PAGE) return

        siteJobs[tabId] = scope.launch {
            val extracted = runCatching { extractor(rec.canonicalUrl) }.getOrNull() ?: return@launch
            if (registry.currentGeneration(tabId) != gen) return@launch
            val enriched = extracted.copy(
                sourcePage = pageUrl,
                platformName = extracted.platformName ?: rec.platformName,
                streamType = if (extracted.streamType == StreamType.DIRECT_FILE) StreamType.SITE_EXTRACTED else extracted.streamType,
                metadataStatus = MetadataStatus.ENRICHED,
            )
            val updated = registry.record(tabId, enriched, expectedGeneration = gen)
            if (_state.value.activeTabId == tabId) {
                _state.update { it.copy(detectedForActiveTab = updated) }
            }
        }
    }

    private inner class AdmMediaBridge(
        private val boundTabId: Int,
        private val boundSessionId: String,
    ) {
        @JavascriptInterface
        fun onLiveMediaResource(url: String?, mimeType: String?, pageTitle: String?, owner: String?) {
            val safeUrl = url?.trim()?.takeIf { it.isNotBlank() } ?: return
            scope.launch {
                val tab = _state.value.tabs.firstOrNull { it.id == boundTabId && it.sessionId == boundSessionId } ?: return@launch
                if (!safeDownloadUrl(safeUrl) || owner != tab.committedUrl || liveSlots[boundTabId]?.webView?.url != owner) return@launch
                val genSnap = registry.currentGeneration(boundTabId)
                val cand = MediaClassifier.classify(
                    rawUrl = safeUrl,
                    source = "LiveNet",
                    sourcePage = tab.committedUrl,
                    mimeType = mimeType?.trim()?.ifBlank { null },
                    domHint = pageTitle?.trim()?.takeIf { it.isNotBlank() }?.let {
                        DomMediaHint(url = safeUrl, elementKind = "video", pageTitle = it, isPrimaryMedia = true)
                    },
                ) ?: return@launch
                val updated = registry.record(boundTabId, cand, expectedGeneration = genSnap)
                if (_state.value.activeTabId == boundTabId) {
                    _state.update { it.copy(detectedForActiveTab = updated) }
                }
                if (cand.isVideoLike && (cand.sizeBytes == null || cand.category == MediaCategory.STREAM)) {
                    scheduleBoundedMetadataProbes(boundTabId, genSnap, listOf(cand))
                }
            }
        }

        @JavascriptInterface
        fun onSpaUrlChanged(newUrl: String?, pageTitle: String?) {
            val safeUrl = newUrl?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return
            scope.launch {
                val tab = _state.value.tabs.firstOrNull { it.id == boundTabId && it.sessionId == boundSessionId } ?: return@launch
                if (liveSlots[boundTabId]?.webView?.url != safeUrl || tab.committedUrl == safeUrl) return@launch
                pendingProbes.remove(boundTabId)
                probeJobs.remove(boundTabId)?.cancel()
                siteJobs.remove(boundTabId)?.cancel()
                livePlayScanJobs.remove(boundTabId)?.cancel()
                tabSiteRecognitions.remove(boundTabId)
                channels.remove(boundTabId)
                previews.remove(boundTabId)
                val newGen = registry.beginNavigation(boundTabId)
                updateTab(boundTabId) {
                    it.copy(
                        player = null, episode = "", compatibilityPage = null, pendingFile = null, pendingLink = null, heldLink = null,
                        blockedRequests = 0, blockedHosts = emptyMap(),
                        committedUrl = safeUrl,
                        title = pageTitle?.trim()?.takeIf { t -> t.isNotBlank() } ?: it.title,
                    )
                }
                if (_state.value.activeTabId == boundTabId) {
                    _state.update { it.copy(detectedForActiveTab = emptyList(), activeSiteRecognition = null, probingCount = 0) }
                }
                runSiteRecognition(boundTabId, newGen, safeUrl, pageTitle)
                // Delayed DOM scan to let SPA mount its new `<video>` player
                delay(450L)
                if (registry.currentGeneration(boundTabId) != newGen) return@launch
                liveSlots[boundTabId]?.webView?.evaluateJavascript(DOM_STRUCTURED_MEDIA_SCAN_JS) { rawJson ->
                    if (rawJson != null && registry.currentGeneration(boundTabId) == newGen) {
                        ingestDomScanJson(boundTabId, newGen, safeUrl, rawJson)
                        val found = registry.list(boundTabId)
                        if (found.isNotEmpty() && _state.value.activeTabId == boundTabId) {
                            scheduleBoundedMetadataProbes(boundTabId, newGen, found)
                        }
                    }
                }
            }
        }

        @JavascriptInterface
        fun onMediaPlaybackEvent(pageUrl: String?) {
            scope.launch {
                livePlayScanJobs.remove(boundTabId)?.cancel()
                livePlayScanJobs[boundTabId] = scope.launch {
                    delay(350L)
                    val tab = _state.value.tabs.firstOrNull { it.id == boundTabId && it.sessionId == boundSessionId } ?: return@launch
                    val genSnap = registry.currentGeneration(boundTabId)
                    val effectiveUrl = pageUrl?.trim()?.takeIf { it.startsWith("http") } ?: tab.committedUrl
                    if (effectiveUrl != tab.committedUrl || liveSlots[boundTabId]?.webView?.url != effectiveUrl) return@launch
                    val wv = liveSlots[boundTabId]?.webView ?: return@launch
                    wv.evaluateJavascript(DOM_STRUCTURED_MEDIA_SCAN_JS) { rawJson ->
                        if (rawJson != null && registry.currentGeneration(boundTabId) == genSnap) {
                            ingestDomScanJson(boundTabId, genSnap, effectiveUrl, rawJson)
                            val found = registry.list(boundTabId)
                            if (found.isNotEmpty() && _state.value.activeTabId == boundTabId) {
                                scheduleBoundedMetadataProbes(boundTabId, genSnap, found)
                            }
                        }
                    }
                    // If site wasn't extracted yet (e.g. player loaded late), re-run site recognition
                    if (tabSiteRecognitions[boundTabId] == null) {
                        runSiteRecognition(boundTabId, genSnap, effectiveUrl, tab.title)
                    }
                }
            }
        }
    }

    private fun ingestDomScanJson(tabId: Int, gen: Int, pageUrl: String, rawJson: String) {
        runCatching {
            val unquoted = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                org.json.JSONTokener(rawJson).nextValue().toString()
            } else rawJson
            val arr = JSONArray(unquoted)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url").takeIf { it.isNotBlank() } ?: continue
                val hint = DomMediaHint(
                    url = url,
                    elementKind = obj.optString("kind"),
                    title = obj.optString("title").ifBlank { null },
                    alt = obj.optString("alt").ifBlank { null },
                    downloadAttr = obj.optString("download").ifBlank { null },
                    poster = obj.optString("poster").ifBlank { null },
                    durationSec = obj.optLong("duration", 0L).takeIf { it > 0L },
                    widthPx = obj.optInt("width", 0).takeIf { it > 0 },
                    heightPx = obj.optInt("height", 0).takeIf { it > 0 },
                    pageTitle = obj.optString("pageTitle").ifBlank { null },
                    ogTitle = obj.optString("ogTitle").ifBlank { null },
                    jsonLdTitle = obj.optString("jsonLdTitle").ifBlank { null },
                    isPrimaryMedia = obj.optBoolean("isPrimary", false),
                    srclang = obj.optString("srclang").ifBlank { null },
                    isBlobMse = obj.optBoolean("isBlob", false),
                )
                val cand = MediaClassifier.classify(
                    rawUrl = url,
                    source = "DOM",
                    sourcePage = pageUrl,
                    domHint = hint,
                )
                if (cand != null) {
                    val updated = registry.record(tabId, cand, expectedGeneration = gen)
                    if (_state.value.activeTabId == tabId) {
                        _state.update { it.copy(detectedForActiveTab = updated) }
                    }
                }
            }
        }
    }

    private fun scheduleBoundedMetadataProbes(tabId: Int, gen: Int, candidates: List<MediaCandidate>) {
        val tab = _state.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tabId != _state.value.activeTabId || gen != registry.currentGeneration(tabId)) return
        val metered = appContext.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == true
        val toProbe = candidates
            .filter {
                !resourceBlocked(tab, Uri.parse(it.url).host, false, Uri.parse(it.url).path.orEmpty()) &&
                    (it.source != "Player" || it.category==MediaCategory.STREAM) &&
                    (!metered || it.isVideoLike || it.category == MediaCategory.AUDIO) &&
                    it.streamType != StreamType.MSE_BLOB_ONLY && !it.isDecorativeIcon &&
                    it.streamType != StreamType.SITE_EXTRACTED &&
                    it.eligibility != DownloadEligibility.DRM_PROTECTED &&
                    (it.sizeBytes == null || it.category == MediaCategory.STREAM)
            }
            .sortedByDescending { if(it.category==MediaCategory.STREAM) 2 else if (it.isVideoLike) 1 else 0 } // Always probe videos/streams before images!
            .take(if (metered) 5 else 18) // bounded batch so slow mobile networks stay responsive
        if (toProbe.isEmpty()) return

        val queue=pendingProbes.getOrPut(tabId){linkedMapOf()}
        for(item in toProbe) if(queue.size<32) queue[item.url]=item
        if(probeJobs[tabId]?.isActive==true) return
        probeJobs[tabId] = scope.launch {
            _state.update { it.copy(probingCount = toProbe.size) }
            var remaining = toProbe.size
            try {
                while(queue.isNotEmpty()){
                    val cand=queue.values.firstOrNull {it.category==MediaCategory.STREAM}?:queue.values.first()
                    queue.remove(cand.url)
                    if (_state.value.activeTabId != tabId || registry.currentGeneration(tabId) != gen) break
                    val outcome = probeScheduler.probe(cand)
                    remaining = queue.size
                    if (_state.value.activeTabId != tabId || registry.currentGeneration(tabId) != gen) break

                    val updatedList = if (outcome.isHtmlRejection) {
                        // Drop HTML pages masquerading as media
                        registry.updateCandidate(tabId, cand.url, gen) {
                            it.copy(
                                eligibility = DownloadEligibility.UNSUPPORTED,
                                eligibilityReason = outcome.eligibilityReason ?: "HTML response, not a media file",
                                metadataStatus = MetadataStatus.PROBE_FAILED,
                            )
                        }
                    } else {
                        registry.updateCandidate(tabId, cand.url, gen) { old ->
                            if (old.eligibility == DownloadEligibility.DRM_PROTECTED) return@updateCandidate old
                            val newTitle = if (outcome.contentDisposition != null && old.userEditedName == null) {
                                TitleResolver.resolve(
                                    url = old.url,
                                    category = old.category,
                                    contentDisposition = outcome.contentDisposition,
                                    sequenceNumber = old.discoveryIndex,
                                )
                            } else null
                            val shouldUseNewTitle = newTitle != null && newTitle.source.rank > old.titleSource.rank
                            val bestVariant = outcome.variants.firstOrNull { !it.isAudioOnly }
                            old.copy(
                                displayTitle = if (shouldUseNewTitle) newTitle!!.displayTitle else old.displayTitle,
                                titleSource = if (shouldUseNewTitle) newTitle!!.source else old.titleSource,
                                isTitleEstimated = if (shouldUseNewTitle) newTitle!!.isEstimated else old.isTitleEstimated,
                                mimeType = outcome.mimeType ?: old.mimeType,
                                contentDisposition = outcome.contentDisposition ?: old.contentDisposition,
                                sizeBytes = outcome.sizeBytes ?: old.sizeBytes,
                                sizeKind = if (outcome.sizeBytes != null) outcome.sizeKind else old.sizeKind,
                                estimateBasis = if (outcome.estimateBasis != SizeEstimateBasis.UNKNOWN) outcome.estimateBasis else old.estimateBasis,
                                segmentCount = outcome.segmentCount ?: old.segmentCount,
                                resumable = outcome.resumable ?: old.resumable,
                                resumeStatus = if (outcome.resumeStatus != ResumeStatus.UNKNOWN) outcome.resumeStatus else old.resumeStatus,
                                variants = if (outcome.variants.isNotEmpty()) outcome.variants else old.variants,
                                audioTracks = if (outcome.audioTracks.isNotEmpty()) outcome.audioTracks else old.audioTracks,
                                subtitleTracks = if (outcome.subtitleTracks.isNotEmpty()) outcome.subtitleTracks else old.subtitleTracks,
                                durationSec = outcome.durationSec ?: old.durationSec,
                                fps = bestVariant?.fps ?: old.fps,
                                videoCodec = bestVariant?.videoCodec ?: old.videoCodec,
                                audioCodec = bestVariant?.audioCodec ?: outcome.audioTracks.firstOrNull()?.codec ?: old.audioCodec,
                                streamType = outcome.streamType ?: old.streamType,
                                eligibility = outcome.eligibility,
                                eligibilityReason = outcome.eligibilityReason ?: old.eligibilityReason,
                                metadataStatus = MetadataStatus.ENRICHED,
                            )
                        }
                    }
                    if (_state.value.activeTabId == tabId) {
                        _state.update { it.copy(detectedForActiveTab = updatedList, probingCount = remaining) }
                    }
                }
            } finally {
                if (_state.value.activeTabId == tabId) {
                    _state.update { it.copy(probingCount = 0) }
                }
            }
        }
    }

    /** Clears detected media strictly for the active tab without affecting any other tab or history. */
    fun clearActiveTabMedia() {
        val tabId = _state.value.activeTabId
        probeJobs.remove(tabId)?.cancel()
        registry.clear(tabId)
        _state.update { it.copy(detectedForActiveTab = emptyList(), probingCount = 0) }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun createConfiguredWebView(tab: BrowserTabState): WebView {
        val boundTabId = tab.id
        val boundSessionId = tab.sessionId
        return WebView(appContext).apply {
            // Respect GPU Hardware Acceleration (NEVER force LAYER_TYPE_SOFTWARE!)
            settings.javaScriptEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(true)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            setTag(com.abdallahaler.admglass.R.id.adm_desktop_profile, DesktopProfile(this, desktopScript))
            applyPrivacySettings(this, tab.isPrivate, tab.desktopMode)

            installPlayer(this, boundTabId)
            val bridge = AdmMediaBridge(boundTabId, boundSessionId)
            addJavascriptInterface(bridge, "__admMediaBridge")

            var scrollJob: Job? = null
            var shownPage: String? = null
            var restoredPage: String? = null
            var restoring = false
            var restoreJob: Job? = null
            var anchorY=0
            setOnScrollChangeListener { _, _, y, _, _ ->
                if(!restoring && boundTabId==_state.value.activeTabId && (y==0 || kotlin.math.abs(y-anchorY)>96)){
                    val hide=y>160 && y>anchorY
                    anchorY=y
                    if(hide!=_state.value.chromeHidden) _state.update{it.copy(chromeHidden=hide)}
                }
                val key = restoredPage
                if (key != null && !restoring && url == key && !tab.isPrivate) {
                    scrollJob?.cancel()
                    scrollJob = scope.launch {
                        delay(280)
                        updateTab(boundTabId){ it.copy(trail=it.trail.atPosition(key,y)) }
                        savePages(_state.value.history.map { if (it.url == key) it.copy(y = y.coerceAtLeast(0)) else it })
                    }
                }
            }
            fun visit(key: String, title: String) {
                if (journalKey(key, tab.isPrivate) == null || url != key) return
                savePages(_state.value.history.visited(key, title))
                if (restoredPage == key) return
                restoredPage = key
                val old=_state.value.tabs.firstOrNull { it.id==boundTabId }?.trail.orEmpty()
                val target=old.lastOrNull{it.url==key}?.y?:_state.value.history.first().y
                updateTab(boundTabId){ it.copy(trail=it.trail.visitPage(key).atPosition(key,target)) }
                restoreJob?.cancel()
                restoring = target > 0
                if (!restoring) return
                restoreJob = scope.launch {
                    var last = scrollY
                    for (wait in listOf(120L, 350L, 700L, 1400L)) {
                        delay(wait)
                        if (url != key || last != scrollY || liveSlots[boundTabId]?.webView !== this@apply) break
                        scrollTo(scrollX, target)
                        last = scrollY
                        if (last >= target) break
                    }
                    restoring = false
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean,
                                            resultMsg: android.os.Message?): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    if (!isUserGesture || view == null || boundTabId != _state.value.activeTabId || dialogProbe != null) {
                        countBlocked(boundTabId, registry.currentGeneration(boundTabId))
                        return false
                    }
                    // Inspect the actual first URL, never hitTestResult (often the underlying play button).
                    val gen = registry.currentGeneration(boundTabId)
                    val probe = WebView(view.context)
                    dialogProbe = probe
                    probe.settings.apply {
                        javaScriptEnabled = false
                        allowFileAccess = false
                        allowContentAccess = false
                        blockNetworkLoads = true
                        domStorageEnabled = false
                    }
                    val main = android.os.Handler(android.os.Looper.getMainLooper())
                    var answered = false
                    fun finish(target: String?) {
                        if (answered || dialogProbe !== probe) return
                        answered = true
                        if (boundTabId == _state.value.activeTabId && registry.currentGeneration(boundTabId) == gen) {
                            if (target == null) countBlocked(boundTabId, gen)
                            else handleNavigation(boundTabId, target, true, true, false)
                        }
                        main.post {
                            if (dialogProbe === probe) {
                                dialogProbe = null
                                probe.destroy()
                            }
                        }
                    }
                    probe.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                            if (request?.isForMainFrame == true) finish(request.url.toString().takeIf { request.method == "GET" })
                            return true
                        }
                        override fun onPageStarted(v: WebView?, url: String?, icon: Bitmap?) {
                            if (url != "about:blank") finish(url)
                        }
                    }
                    transport.webView = probe
                    resultMsg.sendToTarget()
                    main.postDelayed({ finish(null) }, 2500)
                    return true
                }

                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    updateTab(boundTabId) {
                        it.copy(
                            progress = newProgress,
                            isLoading = newProgress in 1..99,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true,
                        )
                    }
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        updateTab(boundTabId) { it.copy(title = title) }
                    }
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    fullscreenView = view
                    fullscreenCallback = callback
                    _state.update { it.copy(hasFullscreenVideo = true) }
                }

                override fun onHideCustomView() {
                    fullscreenCallback = null
                    fullscreenView = null
                    _state.update { it.copy(hasFullscreenVideo = false) }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    if (request == null || !request.isForMainFrame) return false
                    val target = request.url.toString()
                    if (target == "about:blank") {
                        val owner = _state.value.tabs.firstOrNull { it.id == boundTabId } ?: return true
                        return owner.firstFrameCommitted && protectionEnabled(owner)
                    }
                    if (handleNavigation(boundTabId, target, false, request.hasGesture(), request.isRedirect)) return true
                    if (view !== liveSlots[boundTabId]?.webView || request.method != "GET" ||
                        !request.hasGesture() || request.isRedirect || !directFileLink(target)) return false
                    val page = view?.url ?: return false
                    val file = MediaClassifier.classify(target,"Link",page) ?: return false
                    if (file.eligibility != DownloadEligibility.READY) return false
                    offerFile(boundTabId,file)
                    return true
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    if (view == null || view !== liveSlots[boundTabId]?.webView || url == null) return
                    val current = _state.value.tabs.find { it.id == boundTabId }
                    if (current != null && !current.isLoading && !current.isStartPage && current.committedUrl != url)
                        bridge.onSpaUrlChanged(url, view.title)
                    scope.launch {
                        delay(500)
                        if (view === liveSlots[boundTabId]?.webView && view.url == url &&
                            _state.value.tabs.any { it.id == boundTabId && !it.isLoading && it.mainFrameError == null && it.blockedStatus == null && it.committedUrl == url }) {
                            visit(url, _state.value.tabs.find { it.id == boundTabId }?.episode.orEmpty().ifBlank { view.title.orEmpty() })
                        }
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (view !== liveSlots[boundTabId]?.webView) return
                    channels.remove(boundTabId)
                    previews.remove(boundTabId)
                    restoredPage = null
                    restoreJob?.cancel()
                    restoring = false
                    pendingProbes.remove(boundTabId)
                    probeJobs.remove(boundTabId)?.cancel()
                    siteJobs.remove(boundTabId)?.cancel()
                    livePlayScanJobs.remove(boundTabId)?.cancel()
                    tabSiteRecognitions.remove(boundTabId)
                    registry.beginNavigation(boundTabId)
                    val safeUrl = url.orEmpty()
                    if (view !== liveSlots[boundTabId]?.webView) return
                    view?.settings?.javaScriptEnabled = isJavaScriptEnabledFor(safeUrl)
                    updateTab(boundTabId) {
                        it.copy(
                            pendingLink = null, pendingFile = null, heldLink = null,
                            title = "",
                            compatibilityPage = it.compatibilityPage?.takeIf { p -> p == safeUrl },
                            player = null, episode = "",
                            blockedRequests = 0, blockedHosts = emptyMap(),
                            committedUrl = safeUrl.ifBlank { it.committedUrl },
                            isStartPage = false,
                            isLoading = true,
                            progress = 12,
                            blockedStatus = null,
                            mainFrameError = null,
                            firstFrameCommitted = false,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true,
                        )
                    }
                    if (_state.value.activeTabId == boundTabId) {
                        _state.update {
                            it.copy(
                                detectedForActiveTab = emptyList(),
                                activeSiteRecognition = null,
                                probingCount = 0,
                            )
                        }
                    }
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    if (view == null || liveSlots[boundTabId]?.webView !== view || view.url != url) return
                    shownPage = url
                    updateTab(boundTabId) { it.copy(firstFrameCommitted = true) }
                    _state.value.tabs.firstOrNull { it.id == boundTabId }?.let { owner ->
                        if (view != null) updateCosmetics(view, owner)
                    }
                    (view?.getTag(com.abdallahaler.admglass.R.id.adm_desktop_profile) as? DesktopProfile)?.commit()
                    view?.evaluateJavascript(LIVE_MEDIA_OBSERVER_JS, null)
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString()?.take(140) ?: "Network error"
                        updateTab(boundTabId) { it.copy(mainFrameError = desc, isLoading = false, progress = 100) }
                    }
                }

                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    if (request?.isForMainFrame == true && errorResponse?.statusCode == 403) {
                        updateTab(boundTabId) { it.copy(blockedStatus = 403) }
                    }
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    liveSlots.remove(boundTabId)
                    updateTab(boundTabId) { it.copy(rendererCrashed = true, isLoading = false) }
                    _state.update { it.copy(liveWebViewCount = liveSlots.size) }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (view == null || view !== liveSlots[boundTabId]?.webView ||
                        (view.url != null && view.url != url)) return
                    val genSnap = registry.currentGeneration(boundTabId)
                    val pageUrl = url.orEmpty()
                    if (replay.remove(boundTabId) != null) view.clearHistory()
                    val tabNow = _state.value.tabs.firstOrNull { it.id == boundTabId && it.sessionId == boundSessionId }
                    updateTab(boundTabId) {
                        it.copy(
                            committedUrl = pageUrl.ifBlank { it.committedUrl },
                            isLoading = false,
                            progress = 100,
                            firstFrameCommitted = true,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true,
                        )
                    }
                    if (tabNow != null && !tabNow.isPrivate && pageUrl.startsWith("http")) {
                        if (tabNow.mainFrameError == null && tabNow.blockedStatus == null) visit(pageUrl, tabNow.episode.ifBlank { view.title.orEmpty() })
                    }
                    // Install live read-only media & SPA observer
                    _state.value.tabs.firstOrNull { it.id == boundTabId }?.let { owner ->
                        if (view != null) {
                            updateCosmetics(view, owner)
                            if (_state.value.webDarkMode) applyWebDarkMode(view, true)
                        }
                    }
                    (view?.getTag(com.abdallahaler.admglass.R.id.adm_desktop_profile) as? DesktopProfile)?.commit()
                    view?.evaluateJavascript(LIVE_MEDIA_OBSERVER_JS, null)
                    // Run site-specific video & playlist recognizer (non-blocking)
                    if (pageUrl.startsWith("http")) {
                        runSiteRecognition(boundTabId, genSnap, pageUrl, view?.title)
                    }
                    // Safe read-only DOM scan bound strictly to (boundTabId, genSnap)
                    view?.evaluateJavascript(DOM_STRUCTURED_MEDIA_SCAN_JS) { rawJson ->
                        if (rawJson != null && registry.currentGeneration(boundTabId) == genSnap) {
                            ingestDomScanJson(boundTabId, genSnap, pageUrl, rawJson)
                            val found = registry.list(boundTabId)
                            if (found.isNotEmpty() && _state.value.activeTabId == boundTabId) {
                                scheduleBoundedMetadataProbes(boundTabId, genSnap, found)
                            }
                        }
                    }
                }

                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val u = request?.url?.toString() ?: return null
                    val genSnap = registry.currentGeneration(boundTabId)
                    val owner = _state.value.tabs.firstOrNull { it.id == boundTabId } ?: return null
                    val pageUrl = owner.committedUrl
                    if (request.url.scheme in setOf("http", "https") &&
                        resourceBlocked(owner, request.url.host, request.isForMainFrame, request.url.path.orEmpty())) {
                        val blocked = if (request.isForMainFrame) "" else BrowserShield.normalize(request.url.host)
                        view?.post { countBlocked(boundTabId, genSnap, blocked) }
                        return WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                            mapOf("Cache-Control" to "no-store"), java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                    if (request.method != "GET") return null
                    val cand = MediaClassifier.classify(u, source = "Network", sourcePage = pageUrl)
                    if (cand != null) {
                        view?.post {
                            if (registry.currentGeneration(boundTabId) == genSnap) {
                                val updated = registry.record(boundTabId, cand, expectedGeneration = genSnap)
                                if(cand.category==MediaCategory.STREAM)
                                    scheduleBoundedMetadataProbes(boundTabId,genSnap,listOf(cand))
                                if (_state.value.activeTabId == boundTabId) {
                                    _state.update { it.copy(detectedForActiveTab = updated) }
                                }
                            }
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }

            setOnLongClickListener {
                val hit = hitTestResult
                val generation = registry.currentGeneration(boundTabId)
                fun hold(value: String?) {
                    if (value != null && safeDownloadUrl(value) && value.length <= 8192 &&
                        generation == registry.currentGeneration(boundTabId) && this === liveSlots[boundTabId]?.webView)
                        updateTab(boundTabId) { it.copy(heldLink = value) }
                }
                when (hit.type) {
                    WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.IMAGE_TYPE -> {
                        if (!safeDownloadUrl(hit.extra.orEmpty())) false else { hold(hit.extra); true }
                    }
                    WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                        val handler = android.os.Handler(android.os.Looper.getMainLooper()) { msg ->
                            hold(msg.data.getString("url") ?: hit.extra)
                            true
                        }
                        requestFocusNodeHref(handler.obtainMessage())
                        true
                    }
                    else -> false
                }
            }

            setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
                if (!url.isNullOrBlank() && this === liveSlots[boundTabId]?.webView && safeDownloadUrl(url)) {
                    val owner = _state.value.tabs.firstOrNull { it.id == boundTabId } ?: return@setDownloadListener
                    val retained = retainedPage(owner.committedUrl,url,this.url,shownPage)
                    if (retained != null) {
                        registry.beginNavigation(boundTabId)
                        restoredPage = retained
                        updateTab(boundTabId) { it.copy(committedUrl = retained,title = title.orEmpty(),isLoading = false,
                            firstFrameCommitted = true, progress = 100) }
                        if (boundTabId == _state.value.activeTabId) scope.launch { scanActiveTabMedia() }
                    }
                    val pageUrl = retained ?: owner.committedUrl
                    val cand = MediaClassifier.classify(
                        rawUrl = url,
                        source = "DownloadListener",
                        sourcePage = pageUrl,
                        mimeType = mimeType,
                        contentDisposition = contentDisposition,
                        sizeBytes = contentLength.takeIf { it > 0L },
                    )
                    if (cand != null && cand.eligibility == DownloadEligibility.READY) offerFile(boundTabId,cand)
                }
            }
        }
    }

    fun releaseLink(file: Boolean = false) {
        val owner = _state.value.activeTab
        val link = owner.heldLink ?: return
        updateTab(owner.id) { it.copy(heldLink = null) }
        if (file && !resourceBlocked(owner, Uri.parse(link).host, false, Uri.parse(link).path.orEmpty())) {
            val candidate = MediaClassifier.classify(link,"Link",owner.committedUrl) ?: return
            if (candidate.eligibility == DownloadEligibility.READY) offerFile(owner.id,candidate)
        }
    }

    private fun offerFile(id: Int, candidate: MediaCandidate) {
        val owner = _state.value.tabs.firstOrNull { it.id == id } ?: return
        if (owner.committedUrl != candidate.sourcePage || owner.pendingFile != null ||
            !safeDownloadUrl(candidate.url) || id != _state.value.activeTabId) return
        val list = registry.record(id,candidate,registry.currentGeneration(id))
        val item = list.firstOrNull { it.url == candidate.url } ?: candidate
        if (item.eligibility != DownloadEligibility.READY) return
        updateTab(id) { it.copy(pendingFile = item) }
        _state.update { it.copy(detectedForActiveTab = list) }
    }

    fun takeFile(item: MediaCandidate, open: Boolean = false): BrowserDownloadRequest? {
        val tab = _state.value.activeTab
        if (tab.pendingFile != item || tab.committedUrl != item.sourcePage) return null
        updateTab(tab.id) { it.copy(pendingFile = null) }
        if (open) { navigateActive(item.url); return null }
        val current = registry.list(tab.id).firstOrNull { it.url == item.url } ?: return null
        return current.takeIf { it.eligibility == DownloadEligibility.READY }?.namedFor(tab)?.toDownloadRequest()
    }

    private fun applyPrivacySettings(wv: WebView, isPrivate: Boolean, desktopMode: Boolean) {
        // NOTE (BR-09): We NEVER call global CookieManager.removeSessionCookies() here because
        // System WebView shares one cookie store across tabs unless Multi-Profile is supported.
        // Private tabs isolate cache, DOM storage, form data, and local ADM browsing history cleanly.
        wv.settings.domStorageEnabled = !isPrivate
        wv.settings.cacheMode = if (isPrivate) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        (wv.getTag(com.abdallahaler.admglass.R.id.adm_desktop_profile) as DesktopProfile).apply(desktopMode)
        if (isPrivate) {
            wv.clearFormData()
        }
    }

    fun trimBackgroundTabs() {
        evictIfOverBudget(_state.value.activeTabId, 1)
        probeScheduler.clear()
        _state.update { it.copy(liveWebViewCount = liveSlots.size) }
    }

    private fun evictIfOverBudget(keepTabId: Int, limit: Int = maxLiveWebViews - 1) {
        while (liveSlots.size > limit) {
            val victimKey = liveSlots.keys.firstOrNull { it != keepTabId } ?: break
            suspendTab(victimKey)
            channels.remove(victimKey)
            val victim = liveSlots.remove(victimKey) ?: break
            val tabState = _state.value.tabs.firstOrNull { it.id == victimKey }
            if (tabState != null && !tabState.isPrivate) {
                val bundle = Bundle()
                if (runCatching { victim.webView.saveState(bundle) }.getOrNull() != null) {
                    if (savedBundles.size >= 12) savedBundles.remove(savedBundles.keys.first())
                    savedBundles[victimKey] = bundle
                }
            }
            detachFromParent(victim.webView)
            runCatching {
                victim.webView.stopLoading()
                victim.webView.onPause()
                victim.webView.destroy()
            }
        }
    }

    private fun updateTab(tabId: Int, block: (BrowserTabState) -> BrowserTabState) {
        _state.update { st ->
            st.copy(tabs = st.tabs.map { if (it.id == tabId) block(it) else it })
        }
    }

    private fun detachFromParent(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
    }
}
