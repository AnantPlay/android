package me.champdev.weblock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.http.SslCertificate;
import android.net.http.SslError;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;

import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * Calls Android 5.1 to 7 (Fire OS 5 and 6) do not have, each with what the app does there instead. From Android 8 on
 * every one of them is the plain call. The Media3 jars in libs/ call this too: tools/Api22.java patched them to.
 */
public final class Old {
    static final int SDK = Build.VERSION.SDK_INT == 0 ? 34 : Build.VERSION.SDK_INT;   // 0: the android.jar the Java tests run with

    /** Context.getSystemService(Class), API 23. */
    @SuppressWarnings("unchecked")
    static <T> T service(Context c, Class<T> type) {
        if (SDK >= 23) return c.getSystemService(type);
        String name = type == android.telephony.TelephonyManager.class ? Context.TELEPHONY_SERVICE
            : type == android.app.ActivityManager.class ? Context.ACTIVITY_SERVICE
            : type == android.app.UiModeManager.class ? Context.UI_MODE_SERVICE
            : type == android.net.nsd.NsdManager.class ? Context.NSD_SERVICE
            : type == NotificationManager.class ? Context.NOTIFICATION_SERVICE
            : type == android.app.job.JobScheduler.class ? Context.JOB_SCHEDULER_SERVICE
            : type == android.hardware.display.DisplayManager.class ? Context.DISPLAY_SERVICE : null;
        if (name == null) throw new IllegalArgumentException("add " + type + " to Old.service");
        return (T) c.getSystemService(name);
    }

    static void startForeground(Context c, Intent i) {
        if (SDK >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void channel(NotificationManager nm, String id, String name, int importance) {
        if (SDK >= 26) nm.createNotificationChannel(new NotificationChannel(id, name, importance));
    }

    static Notification.Builder notification(Context c, String channel) {
        return SDK >= 26 ? new Notification.Builder(c, channel) : new Notification.Builder(c);
    }

    /** No grey system highlight on a focused view: we draw our own. Before Android 8 there is none. */
    static void noHighlight(View v) {
        if (SDK >= 26) v.setDefaultFocusHighlightEnabled(false);
    }

    /** How much of the window the on-screen keyboard has taken from `v`, in pixels (0 before Android 6, which does not say). */
    static int keyboard(View v) {
        android.view.WindowInsets in = SDK < 23 ? null : v.getRootWindowInsets();
        if (in == null) return 0;
        return SDK >= 30 ? in.getInsets(android.view.WindowInsets.Type.ime()).bottom : Math.max(0, in.getSystemWindowInsetBottom() - in.getStableInsetBottom());
    }

    static void tooltip(View v, CharSequence text) {
        if (SDK >= 26) v.setTooltipText(text);
    }

    /** View.setForeground, API 23 (before it only a FrameLayout has one): the focus ring. Drawn in the view's overlay there. */
    static void foreground(View v, Drawable d) {
        if (SDK >= 23) { v.setForeground(d); return; }
        if (v instanceof FrameLayout) { ((FrameLayout) v).setForeground(d); return; }
        v.getOverlay().clear();   // nothing else of ours uses a view's overlay
        if (d != null) v.getOverlay().add(new Over(v, d));
        v.invalidate();
    }

    static long length(java.net.URLConnection c) {
        if (SDK >= 24) return c.getContentLengthLong();
        try { return Long.parseLong(c.getHeaderField("Content-Length")); } catch (NumberFormatException e) { return -1; }
    }

    // ---- called by the patched Media3 jars, with the names of the methods they stand in for ----

    public static int checkSelfPermission(Context c, String permission) {
        return SDK >= 23 ? c.checkSelfPermission(permission) : c.checkPermission(permission, android.os.Process.myPid(), android.os.Process.myUid());
    }

    public static boolean isStreamMute(AudioManager am, int stream) {
        return SDK >= 23 ? am.isStreamMute(stream) : am.getStreamVolume(stream) == 0;
    }

    public static int getBufferSizeInFrames(AudioTrack t) {
        if (SDK >= 23) return t.getBufferSizeInFrames();
        return Track.lastFrames;
    }

    public static void displaySize(android.view.Display d, android.graphics.Point p) { d.getRealSize(p); }

    /** AudioTrack.Builder (API 23) for the player: the plain constructor before it. */
    public static final class Track {
        static volatile int lastFrames;   // ponytail: the size of the newest track; one player at a time has sound
        private final AudioTrack.Builder b = SDK >= 23 ? new AudioTrack.Builder() : null;
        private AudioAttributes attributes;
        private AudioFormat format;
        private int bytes, session = AudioManager.AUDIO_SESSION_ID_GENERATE, mode = AudioTrack.MODE_STREAM;

        public Track setAudioAttributes(AudioAttributes a) { attributes = a; if (b != null) b.setAudioAttributes(a); return this; }
        public Track setAudioFormat(AudioFormat f) { format = f; if (b != null) b.setAudioFormat(f); return this; }
        public Track setBufferSizeInBytes(int n) { bytes = n; if (b != null) b.setBufferSizeInBytes(n); return this; }
        public Track setSessionId(int id) { session = id; if (b != null) b.setSessionId(id); return this; }
        public Track setTransferMode(int m) { mode = m; if (b != null) b.setTransferMode(m); return this; }
        public Track setOffloadedPlayback(boolean on) { b.setOffloadedPlayback(on); return this; }   // asked for on API 29+ only
        public Track setContext(Context c) { b.setContext(c); return this; }                          // API 34+

        public AudioTrack build() {
            if (b != null) return b.build();
            int sample = format.getEncoding() == AudioFormat.ENCODING_PCM_FLOAT ? 4 : format.getEncoding() == AudioFormat.ENCODING_PCM_8BIT ? 1 : 2;
            lastFrames = bytes / (sample * Integer.bitCount(format.getChannelMask()));
            return new AudioTrack(attributes, format, bytes, mode, session);
        }
    }

    // ---- certificates: the list of Android 7.0 and older misses the roots most sites use today (Let's Encrypt, Google) ----

    /** The device's own list and assets/roots.pem, for every connection of the app. Android 7.1.1 has them. */
    static void roots(Context c) {
        if (SDK >= 25) return;
        try {
            KeyStore all = KeyStore.getInstance(KeyStore.getDefaultType());
            all.load(null);
            int n = 0;
            java.io.File own = rootsFile(c);
            if (!own.exists() || own.lastModified() < c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime)
                try (java.io.InputStream in = c.getAssets().open("roots.pem"); java.io.OutputStream out = new java.io.FileOutputStream(own)) {
                    byte[] b = new byte[8192];
                    for (int k; (k = in.read(b)) > 0; ) out.write(b, 0, k);
                }
            try (java.io.InputStream in = new java.io.FileInputStream(own)) {
                for (Certificate x : CertificateFactory.getInstance("X.509").generateCertificates(in)) all.setCertificateEntry("own" + n++, x);
            }
            KeyStore device = KeyStore.getInstance("AndroidCAStore");
            device.load(null);
            for (String a : java.util.Collections.list(device.aliases())) all.setCertificateEntry(a, device.getCertificate(a));
            TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tm.init(all);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, tm.getTrustManagers(), null);
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
        } catch (java.security.GeneralSecurityException | java.io.IOException | android.content.pm.PackageManager.NameNotFoundException e) { android.util.Log.w("AnantPlay", "own roots not used", e); }
    }

    /** assets/roots.pem as a file: the WARP helper reads it too (Warp.start). */
    static java.io.File rootsFile(Context c) { return new java.io.File(c.getFilesDir(), "roots.pem"); }

    /**
     * The route of the pages (0 = direct) on a WebView without ProxyController: its engine listens for the system's "the proxy
     * changed" message, so we hand it that message with our own proxy. Android forbids the lookup from 9 on; used below 8 only.
     * False when it cannot be done: then WARP must not say it is on. The engine must be running, WebActivity sets the route after making its WebView.
     */
    static boolean webProxy(Context app, int port) {
        try {
            boolean told = false;
            android.net.ProxyInfo to = android.net.ProxyInfo.buildDirectProxy(port == 0 ? "" : "127.0.0.1", port,
                java.util.Arrays.asList("localhost", "127.*", "10.*", "192.168.*", "169.254.*", "*.local"));
            Intent say = new Intent(android.net.Proxy.PROXY_CHANGE_ACTION).putExtra("android.intent.extra.PROXY_INFO", to);
            java.lang.reflect.Field f = android.app.Application.class.getField("mLoadedApk");
            f.setAccessible(true);
            Object apk = f.get(app);
            f = apk.getClass().getDeclaredField("mReceivers");
            f.setAccessible(true);
            for (Object perContext : ((java.util.Map<?, ?>) f.get(apk)).values())
                for (Object r : new java.util.ArrayList<>(((java.util.Map<?, ?>) perContext).keySet()))
                    if (r.getClass().getName().contains("ProxyChangeListener")) { ((android.content.BroadcastReceiver) r).onReceive(app, say); told = true; }
            return told;
        } catch (ReflectiveOperationException | RuntimeException e) {
            android.util.Log.w("AnantPlay", "no page proxy", e);
            return false;
        }
    }

    private static final java.util.Map<String, Boolean> checked = new java.util.concurrent.ConcurrentHashMap<>();   // host + certificate -> good

    /**
     * The page's own check knows only the device's list. When all it says is "unknown issuer", the app connects to the same
     * host with the full list (chain, name and dates checked) and the page goes on only if that is good and shows the very
     * same certificate. Anything else is refused, as always.
     */
    static void sslError(android.webkit.SslErrorHandler h, SslError e) {
        if (SDK >= 25 || e.getPrimaryError() != SslError.SSL_UNTRUSTED) { h.cancel(); return; }
        byte[] shown = SslCertificate.saveState(e.getCertificate()).getByteArray("x509-certificate");
        java.net.URL url;
        try { url = new java.net.URL(e.getUrl()); } catch (java.net.MalformedURLException x) { h.cancel(); return; }
        if (shown == null) { h.cancel(); return; }
        String key = url.getAuthority() + " " + java.util.Arrays.hashCode(shown);
        App.io.execute(() -> {
            Boolean good = checked.get(key);
            if (good == null) {
                good = false;
                try {
                    HttpsURLConnection c = (HttpsURLConnection) Warp.open(new java.net.URL(url, "/").toString());
                    c.setRequestMethod("HEAD");
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    c.connect();
                    good = java.util.Arrays.equals(shown, c.getServerCertificates()[0].getEncoded());
                    c.disconnect();
                    checked.put(key, good);
                } catch (java.io.IOException | java.security.cert.CertificateException | RuntimeException x) { android.util.Log.w("AnantPlay", "certificate of " + url.getHost() + ": " + x); }
            }
            boolean go = good;
            App.main.post(() -> { if (go) h.proceed(); else h.cancel(); });
        });
    }

    /** `d` over all of `v`, in the state `v` is in when it draws. */
    private static final class Over extends Drawable {
        final View v;
        final Drawable d;

        Over(View v, Drawable d) { this.v = v; this.d = d; setBounds(0, 0, 1 << 14, 1 << 14); }

        @Override public void draw(Canvas c) {
            d.setBounds(0, 0, v.getWidth(), v.getHeight());
            d.setState(v.getDrawableState());
            d.draw(c);
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
