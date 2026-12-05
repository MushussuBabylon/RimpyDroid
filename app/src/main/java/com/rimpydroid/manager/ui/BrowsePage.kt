package com.rimpydroid.manager.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.rimpydroid.manager.AppLog
import com.rimpydroid.manager.core.DownloadList
import com.rimpydroid.manager.service.TaskStatus
import org.json.JSONObject
import java.util.UUID

private const val BROWSE_HOME = "https://steamcommunity.com/app/294100/workshop/"
private const val BROWSE_POPULAR =
    "https://steamcommunity.com/workshop/browse/?appid=294100&browsesort=trend&section=readytouseitems&actualsort=trend&p=1&days=7"
private const val BROWSE_NEWEST =
    "https://steamcommunity.com/workshop/browse/?appid=294100&browsesort=mostrecent&section=readytouseitems&actualsort=mostrecent&p=1"
private const val BROWSE_COLLECTIONS =
    "https://steamcommunity.com/workshop/browse/?appid=294100&browsesort=trend&section=collections&actualsort=trend&p=1&days=7"

private val itemPage = Regex("""/(?:sharedfiles|workshop)/filedetails/?\?(?:[^#]*&)?id=(\d{6,12})""")

/** The Workshop id of the item whose page is [url], or null when the page is something else. */
private fun itemIdOf(url: String): Long? = itemPage.find(url)?.groupValues?.get(1)?.toLongOrNull()

/**
 * What a page of the Workshop may call: it hands over the id of a mod, nothing else. Android offers this object to
 * every frame of the page, also to other sites embedded in it, so a call only counts when it carries [secret], which
 * only the script of this app (see [buttonScript]) knows.
 */
class BrowseBridge(
    private val secret: String,
    private val onDownload: (Long) -> Unit,
    private val onQueue: (Long, Boolean) -> Unit,
) {
    @JavascriptInterface
    fun download(id: String?, key: String?) {
        if (key == null || key != secret) return
        val value = id?.trim()?.toLongOrNull() ?: return
        if (value > 0) onDownload(value)
    }

    /** The "+" on the picture of a mod was switched on or off: the mod goes on the download list, or off it. */
    @JavascriptInterface
    fun queue(id: String?, key: String?, on: Boolean) {
        if (key == null || key != secret) return
        val value = id?.trim()?.toLongOrNull() ?: return
        if (DownloadList.valid(value)) onQueue(value, on)
    }
}

/**
 * Puts a round "+" on the upper right corner of the picture of every mod on a Workshop page (also of the ones that load later),
 * so that a mod can be marked for download without opening its page. The mod is found by the link to its page that holds its
 * picture, not by the markup around it, so a change of the layout of Steam does not take the buttons away; the button is put
 * inside the parent of the picture and placed over its corner, so it follows the card when the page is moved around. A tap on it
 * only marks the mod (the page does not open): "+" becomes a tick, a second tap takes the mark off. The app is the owner of the
 * list: it answers every change by sending the whole list back through `__rimpySet`, so the buttons always show what is on it
 * (after Download, Clear, a refused "+" or another page).
 */
private fun plusScript(add: String, remove: String, secret: String): String {
    return """
(function () {
  try {
    if (window.__rimpyPlus) return;
    window.__rimpyPlus = true;
    var ADD = ${JSONObject.quote(add)};
    var REMOVE = ${JSONObject.quote(remove)};
    var KEY = ${JSONObject.quote(secret)};
    var SIZE = 36;
    var queued = {};
    var buttons = [];

    var idOf = function (a) {
      var h = a.getAttribute('href') || '';
      if (h.indexOf('filedetails') < 0) return null;
      var m = /[?&]id=(\d{6,12})(?:[&#]|${'$'})/.exec(h);
      return m ? m[1] : null;
    };
    var look = function (b) {
      var on = queued[b.__id] === true;
      b.textContent = on ? '\u2713' : '+';
      b.setAttribute('aria-label', on ? REMOVE : ADD);
      b.setAttribute('aria-pressed', on ? 'true' : 'false');
      b.style.background = on ? '#1565c0' : '#1b7f3b';
    };
    var place = function (b) {
      var img = b.__img;
      if (!img || !b.parentElement) return;
      var w = img.offsetWidth;
      if (!w) return;
      b.style.left = Math.max(0, img.offsetLeft + w - SIZE - 4) + 'px';
      b.style.top = (img.offsetTop + 4) + 'px';
    };
    var make = function (id) {
      var b = document.createElement('button');
      b.type = 'button';
      b.__id = id;
      b.setAttribute('data-rimpy-plus', id);
      b.style.cssText = 'position:absolute;z-index:5;width:' + SIZE + 'px;height:' + SIZE + 'px;padding:0;margin:0;' +
        'border:2px solid #fff;border-radius:50%;color:#fff;font:700 22px/1 sans-serif;text-align:center;' +
        'box-shadow:0 1px 4px rgba(0,0,0,.6);-webkit-tap-highlight-color:transparent;cursor:pointer;';
      b.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        if (e.stopImmediatePropagation) e.stopImmediatePropagation();
        var want = queued[id] !== true;
        queued[id] = want;
        for (var i = 0; i < buttons.length; i++) if (buttons[i].__id === id) look(buttons[i]);
        RimpyDroid.queue(id, KEY, want);
      }, true);
      return b;
    };
    var scan = function () {
      buttons = buttons.filter(function (b) { return b.isConnected; });
      var links = document.querySelectorAll('a[href*="filedetails"]');
      for (var i = 0; i < links.length; i++) {
        var a = links[i];
        var id = idOf(a);
        if (!id) continue;
        // the picture of the mod: the biggest image inside the link (links with no picture, like titles, get nothing)
        var imgs = a.querySelectorAll('img');
        var img = null, area = 0;
        for (var j = 0; j < imgs.length; j++) {
          var s = imgs[j].offsetWidth * imgs[j].offsetHeight;
          if (s > area) { area = s; img = imgs[j]; }
        }
        if (!img || img.offsetWidth < 48 || img.offsetHeight < 48) continue;
        var p = img.parentElement;
        while (p && p !== document.body && getComputedStyle(p).display === 'inline') p = p.parentElement;
        if (!p) continue;
        var b = p.querySelector('button[data-rimpy-plus="' + id + '"]');
        if (!b) {
          if (getComputedStyle(p).position === 'static') p.style.position = 'relative';
          b = make(id);
          p.appendChild(b);
          buttons.push(b);
          look(b);
        }
        b.__img = img;
        place(b);
      }
    };
    window.__rimpySet = function (ids) {
      queued = {};
      for (var i = 0; i < ids.length; i++) queued[String(ids[i])] = true;
      for (var j = 0; j < buttons.length; j++) look(buttons[j]);
    };
    scan();
    setInterval(scan, 1000);
    window.addEventListener('resize', scan);
  } catch (e) {}
})();
"""
}

/** What is on the download list, sent to the page so that its "+" buttons show it. */
private fun listScript(queue: List<Long>): String = "window.__rimpySet && window.__rimpySet(" + DownloadList.toScriptArray(queue) + ");"

/** Adds a Download button under every mod and collection on a Workshop page (also to the ones that load later). */
private fun buttonScript(label: String, secret: String): String {
    val text = label.replace("'", "").replace("\\", "")
    return """
(function () {
  try {
    if (window.__rimpy) return;
    window.__rimpy = true;
    var add = function () {
      var nodes = document.querySelectorAll('[data-publishedfileid]');
      for (var i = 0; i < nodes.length; i++) {
        var node = nodes[i];
        var id = node.getAttribute('data-publishedfileid');
        var host = node.closest('.workshopItem, .workshopItemCollection, .collectionItem') || node.parentElement;
        if (!id || !host || host.getAttribute('data-rimpy') === '1') continue;
        host.setAttribute('data-rimpy', '1');
        var b = document.createElement('button');
        b.textContent = '\u2B07 ' + '$text';
        b.style.cssText = 'display:block;margin:6px auto;padding:6px 14px;border:0;border-radius:14px;background:#1b7f3b;color:#fff;font-size:13px;font-weight:600;';
        (function (btn, fileId) {
          btn.addEventListener('click', function (e) {
            e.preventDefault();
            e.stopPropagation();
            RimpyDroid.download(fileId, '$secret');
            btn.textContent = '\u2713';
          }, true);
        })(b, id);
        host.appendChild(b);
      }
    };
    add();
    setInterval(add, 1500);
  } catch (e) {}
})();
"""
}

@SuppressLint("SetJavaScriptEnabled")
private fun createBrowser(
    context: Context,
    label: () -> String,
    addLabel: () -> String,
    removeLabel: () -> String,
    queue: () -> List<Long>,
    onUrl: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onDownload: (Long) -> Unit,
    onQueue: (Long, Boolean) -> Unit,
    onGone: () -> Unit,
): WebView {
    // Steam asks for a birth date before it shows some mods; these cookies answer it, and keep the page in English.
    val cookies = CookieManager.getInstance()
    cookies.setAcceptCookie(true)
    for (c in listOf("birthtime=-2208988799", "lastagecheckage=1-January-1900", "wants_mature_content=1", "Steam_Language=english")) {
        cookies.setCookie("https://steamcommunity.com", "$c; Path=/; Secure")
    }
    val secret = UUID.randomUUID().toString()
    return WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // a Workshop page needs nothing from the phone's files, other apps' content or the location
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setGeolocationEnabled(false)
        addJavascriptInterface(BrowseBridge(secret, onDownload, onQueue), "RimpyDroid")
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgress(newProgress)
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url ?: return false
                val scheme = target.scheme.orEmpty()
                val host = target.host.orEmpty()
                val onSteam = host == "steamcommunity.com" || host.endsWith(".steamcommunity.com")
                if (scheme == "https" && onSteam) return false
                if (scheme == "http" && onSteam) {
                    // Steam is only browsed over its secure address
                    view?.loadUrl(target.buildUpon().scheme("https").build().toString())
                    return true
                }
                if (scheme == "https" || scheme == "http") {
                    // other sites open in the phone's browser, not in this page
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        // nothing can open it
                    }
                }
                // everything else (steam://, intent:, file:, ...) is not opened at all
                return true
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // the page's process died: close the browser instead of letting Android stop the whole app
                view?.destroy()
                onGone()
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (url != null) onUrl(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                view?.evaluateJavascript(buttonScript(label(), secret), null)
                // the "+" on the pictures, then what is on the download list (a new page starts with nothing marked)
                view?.evaluateJavascript(plusScript(addLabel(), removeLabel(), secret) + listScript(queue()), null)
            }
        }
        loadUrl(BROWSE_HOME)
    }
}

/** The Steam Workshop inside the app, like a browser. A Download button appears under every mod, and on the page of a mod. */
@Composable
fun BrowsePage(vm: AppViewModel) {
    val tasks by vm.downloads.collectAsState()
    val queue by vm.workshopQueue.collectAsState()
    var web by remember { mutableStateOf<WebView?>(null) }
    var url by remember { mutableStateOf(BROWSE_HOME) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    val label = tr("Download")
    val addLabel = tr("Add to the download list")
    val removeLabel = tr("Remove from the download list")
    val itemId = itemIdOf(url)
    val busy = tasks.count { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED }
    // what Download downloads: the marked mods, and the mod whose page is open
    val toDownload = DownloadList.toDownload(queue, itemId)

    // the "+" buttons of the page show what is on the list: it is sent whenever the list changes
    LaunchedEffect(queue, web) { web?.evaluateJavascript(listScript(queue), null) }

    // Back goes to the previous Workshop page first, and closes the browser when there is none.
    BackHandler(enabled = canGoBack) { web?.goBack() }
    DisposableEffect(Unit) {
        onDispose {
            web?.let {
                it.stopLoading()
                it.destroy()
            }
        }
    }

    PageScaffold(
        title = tr("Steam Workshop"),
        onBack = { vm.closePage() },
        actions = {
            IconButton(onClick = { web?.reload() }) { Icon(Icons.Default.Refresh, contentDescription = tr("Refresh")) }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(onClick = { web?.loadUrl(BROWSE_POPULAR) }, label = { Text(tr("Popular")) })
                AssistChip(onClick = { web?.loadUrl(BROWSE_NEWEST) }, label = { Text(tr("Newest")) })
                AssistChip(onClick = { web?.loadUrl(BROWSE_COLLECTIONS) }, label = { Text(tr("Collections")) })
            }
            if (progress in 1..99) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            } else {
                Spacer(Modifier.height(4.dp))
            }
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    try {
                        createBrowser(
                            context = ctx,
                            label = { label },
                            addLabel = { addLabel },
                            removeLabel = { removeLabel },
                            queue = { vm.workshopQueue.value },
                            onUrl = { next ->
                                url = next
                                canGoBack = web?.canGoBack() == true
                            },
                            onProgress = { progress = it },
                            onDownload = { id -> vm.downloadMissing(listOf(id)) },
                            onQueue = { id, on ->
                                // called from a thread of the page: the list changes here, the page is told on the main thread
                                vm.queueWorkshop(id, on)
                                Handler(Looper.getMainLooper()).post { web?.evaluateJavascript(listScript(vm.workshopQueue.value), null) }
                            },
                            onGone = {
                                web = null
                                vm.closePage()
                            },
                        ).also { web = it }
                    } catch (e: Throwable) {
                        // Android's WebView is missing, switched off or being updated: the page closes instead of the app crashing
                        AppLog.w("Browser", "The Steam browser could not be created", e)
                        Handler(Looper.getMainLooper()).post { vm.browserUnavailable() }
                        View(ctx)
                    }
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        when {
                            queue.isEmpty() && itemId != null -> tr("Download this mod")
                            queue.isEmpty() -> tr("Tap + on a mod to add it to the download list, or open a mod to download it.")
                            itemId != null && itemId !in queue -> tr("Download list: {0}, and this mod", queue.size)
                            else -> tr("Download list: {0}", queue.size)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (busy > 0) {
                        Text(tr("{0} downloading", busy), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (queue.isNotEmpty()) {
                        TextButton(onClick = { vm.clearWorkshopQueue() }) { Text(tr("Clear")) }
                    }
                    if (toDownload.isNotEmpty()) {
                        Button(onClick = { vm.downloadWorkshopQueue(itemId) }) {
                            Text(if (toDownload.size > 1) tr("Download ({0})", toDownload.size) else label)
                        }
                    }
                }
            }
        }
    }
}
