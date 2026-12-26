package me.champdev.weblock;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.SystemClock;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.Collections;

/**
 * The picked site's page, opened while its title page is still being read: on a slow TV loading a site takes 10 seconds and more,
 * nearly all of it the site's own scripts, which no setting makes faster. Watch takes this very page over (WebActivity), so its
 * servers, languages and qualities are read from it like from one opened on the spot. Until then it is silent and its videos do not
 * play. One at a time, main thread only.
 */
final class Ahead {
    private static final long KEEP_MS = 4 * 60000;   // a stream's signed address runs out: an older page is opened anew
    private static Ahead now;

    final WebView web;
    final Sniffer sniffer = new Sniffer(() -> { }, this::found);
    final Relay relay = new Relay(this);
    final String key, siteUrl;
    final long at = SystemClock.uptimeMillis();
    String spatnav;
    boolean finished, taken;

    private Ahead(Context c, String key, String siteUrl) {
        this.key = key;
        this.siteUrl = siteUrl;
        web = WebActivity.newWeb(c, false);
    }

    /** What makes two opens the same: the site and the address, or the site, the show and its episode (its address is worked out later). */
    static String key(String siteUrl, String url, String id, int season, int episode) {
        return episode > 0 ? siteUrl + " " + id + " " + season + " " + episode : siteUrl + " " + url;
    }

    /** Opens `url` for `key` unless it is open already. Not on a metered network, nor on a site that checks for humans first. */
    static void open(Activity a, String key, String siteUrl, String url) {
        if (now != null && now.key.equals(key) && now.fresh()) return;
        drop();
        if (url == null || !WebActivity.handsOver() || !Scripts.ready() || Sites.cloudflare(siteUrl) || Sites.adultSite(siteUrl) || WebActivity.active != null || App.mac
            || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) || !WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)
            || ((ConnectivityManager) a.getSystemService(Context.CONNECTIVITY_SERVICE)).isActiveNetworkMetered()) return;
        Ahead p = now = new Ahead(a, key, siteUrl);
        Warp.whenSettled(8000, () -> {
            if (now != p) return;
            Warp.route(!Warp.bypassed(WebActivity.siteOf(String.valueOf(Uri.parse(siteUrl).getHost()))), () -> { if (now == p) p.load(a, url); });
        });
    }

    private boolean fresh() {
        return SystemClock.uptimeMillis() - at < KEEP_MS;
    }

    /** The page opened for `key`, now the caller's; null when there is none (whatever else was open is closed). */
    static Ahead take(String key) {
        Ahead p = now;
        if (p == null || !p.key.equals(key) || !p.fresh() || p.web.getUrl() == null) { drop(); return null; }   // no address yet: it had hardly begun
        now = null;
        return p;
    }

    /** The caller has put its own clients on the page: sound is allowed and the videos that waited may play. */
    void release() {
        WebViewCompat.setAudioMuted(web, false);
        taken = true;
    }

    /** Its stream is known: its servers, languages and qualities are read now, while there is time. */
    private void found() {
        if (now != this || relay.asked) return;
        relay.asked = true;
        android.util.Log.i("open", "ahead has its stream");
        web.evaluateJavascript("postMessage({fp:'servers',gen:1},'*')", null);
        WebActivity.warm(sniffer, web);
        App.main.postDelayed(this::rest, 8000);
    }

    /** Nothing more to do until it is taken: its player would go on filling its buffer. */
    private void rest() {
        if (now != this) return;
        web.onPause();
        web.pauseTimers();
    }

    static void drop() {
        if (now == null) return;
        WebView w = now.web;
        now = null;
        Warm.drop();
        w.stopLoading();
        w.removeJavascriptInterface("AnantPlay");
        w.setWebViewClient(new WebViewClient());
        w.destroy();
    }

    // Videos wait until the page is taken: play() is answered late instead of refused (a player that is refused shows an error)
    private static final String WAIT = "(()=>{const A=window.AnantPlay;if(!A||!A.ahead||!A.ahead())return;const play=HTMLMediaElement.prototype.play,held=new Map();"
        + "const hold=v=>held.get(v)||held.set(v,new Promise((ok,no)=>{const t=setInterval(()=>{if(A.ahead())return;clearInterval(t);held.delete(v);play.call(v).then(ok,no)},150)})).get(v);"
        + "HTMLMediaElement.prototype.play=function(){return A.ahead()?hold(this):play.apply(this,arguments)};"
        + "document.addEventListener('play',e=>{const v=e.target;if(v instanceof HTMLMediaElement&&A.ahead()){v.pause();hold(v).catch(()=>{})}},true)})();";

    private void load(Activity a, String url) {
        WebViewCompat.setAudioMuted(web, true);
        WebViewCompat.addDocumentStartJavaScript(web, WAIT, Collections.singleton("*"));
        web.addJavascriptInterface(relay, "AnantPlay");
        spatnav = WebActivity.injectScripts(web);
        web.setWebChromeClient(new WebChromeClient() {   // nothing it asks reaches the screen, and it opens no windows
            @Override public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }
            @Override public boolean onJsAlert(WebView v, String u, String m, JsResult r) { r.cancel(); return true; }
            @Override public boolean onJsConfirm(WebView v, String u, String m, JsResult r) { r.cancel(); return true; }
            @Override public boolean onJsPrompt(WebView v, String u, String m, String d, JsPromptResult r) { r.cancel(); return true; }
            @Override public boolean onJsBeforeUnload(WebView v, String u, String m, JsResult r) { r.confirm(); return true; }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return WebActivity.answer(sniffer, siteUrl, r); }
            // it stays on its site: nobody pressed anything
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return r.isForMainFrame() && !r.isRedirect() && !WebActivity.sameSite(r.getUrl().toString(), siteUrl);
            }
            @Override public void doUpdateVisitedHistory(WebView v, String u, boolean reload) { sniffer.page(u); }
            @Override public void onPageFinished(WebView v, String u) {
                String title = String.valueOf(v.getTitle());
                if (title.startsWith("Attention Required") || title.startsWith("Just a moment")) gone();   // opened on the spot, where you see it
                else finished = true;
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, android.webkit.WebResourceError e) { if (r.isForMainFrame()) gone(); }
            @Override public void onReceivedSslError(WebView v, android.webkit.SslErrorHandler h, android.net.http.SslError e) { Old.sslError(h, e); }
            void gone() { App.main.post(() -> { if (now == Ahead.this) drop(); }); }
        });
        // not on any screen: it is given one's size, so the page lays itself out as it will be shown
        android.util.DisplayMetrics m = a.getResources().getDisplayMetrics();
        web.layout(0, 0, m.widthPixels, m.heightPixels);
        web.onResume();
        web.resumeTimers();   // a site closed before stopped them for every page
        android.util.Log.i("open", "ahead " + url);
        web.loadUrl(url);
    }

    /**
     * The object pages call. A page keeps the one it was loaded with, so a page opened ahead is given this one, and the calls go on
     * to the screen that takes it. Before that only what the page has to know is answered and its streams are noted.
     */
    static final class Relay {
        private final Ahead page;
        volatile WebActivity.Bridge to;
        private final java.util.List<String> lists = new java.util.ArrayList<>();   // what the scan found, frame by frame; main thread
        private boolean asked, scanned;

        Relay(Ahead page) { this.page = page; }

        @JavascriptInterface public boolean ahead() { return !page.taken; }
        /** Its lists are read, or being read; false when there was no scan yet or it found nothing. */
        boolean read() {
            if (!asked) return false;
            if (!scanned) return true;
            for (String l : lists) if (l.length() > 2) return true;
            return false;
        }

        /** Gives the screen that took the page what the scan found, now or when it ends; false when there was none or it found nothing (it looks itself then). */
        boolean handOn() {
            boolean any = !scanned;
            for (String l : lists) any |= l.length() > 2;   // "[]": a frame with nothing
            if (!asked || !any) return false;
            if (scanned) give();
            return true;
        }

        private void give() {
            for (String l : lists) to.servers(l, 1);
            App.main.post(to::ready);   // after the lists, which are put in place the same way
        }

        @JavascriptInterface public void servers(String json, int gen) { if (to != null) to.servers(json, gen); else App.main.post(() -> lists.add(json)); }
        @JavascriptInterface public void subtitle(String url, String label, String at) { if (url.matches("(?i)https?://.+")) page.sniffer.subtitle(url, label); }
        @JavascriptInterface public void stream(String url, boolean dash, String referer, String origin) { WebActivity.stream(page.sniffer, url, dash, referer, origin); }
        @JavascriptInterface public void episodeFound() { if (to != null) to.episodeFound(); }
        @JavascriptInterface public void scanDone() {
            if (to != null) { to.scanDone(); return; }
            App.main.postDelayed(() -> {   // the frames answer a moment after the page
                scanned = true;
                android.util.Log.i("open", "ahead scanned " + lists.size());
                if (to != null) give(); else page.rest();   // taken while it was looking
            }, 1500);
        }
        @JavascriptInterface public void openNative() { if (to != null) to.openNative(); }
        @JavascriptInterface public void searched() { if (to != null) to.searched(); }
        @JavascriptInterface public void picked() { if (to != null) to.picked(); }
        @JavascriptInterface public void save(String dataUrl, String name) { if (to != null) to.save(dataUrl, name); }
        @JavascriptInterface public void poster(String src) { if (to != null) to.poster(src); }
        @JavascriptInterface public void videoPlaying() { if (to != null) to.videoPlaying(); }
        @JavascriptInterface public boolean adultSite() { return false; }
        @JavascriptInterface public boolean lightPages() { return WebActivity.light(); }
        @JavascriptInterface public boolean cleanVideo() { return App.prefs.getBoolean("cleanvideo", true); }
        @JavascriptInterface public void ownPlayer() { if (to != null) to.ownPlayer(); }
        @JavascriptInterface public void keys(boolean on) { if (to != null) to.keys(on); }
        @JavascriptInterface public boolean pointer() { return to != null ? to.pointer() : App.tv && App.prefs.getBoolean("pointer", true); }
        @JavascriptInterface public void clicked(String href) { if (to != null) to.clicked(href); }
    }
}
