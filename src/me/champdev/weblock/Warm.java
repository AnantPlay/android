package me.champdev.weblock;

import android.net.Uri;
import android.os.SystemClock;
import android.webkit.CookieManager;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist;
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist;
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * The start of a film, fetched as soon as its stream is seen on the page (while you read the title page, or while the player opens):
 * the playlists and the first piece of picture and sound. The player asked for them one after the other, each a trip over the
 * network, which was half of the wait on a slow TV. It takes them from here instead, each once; anything not here it fetches as ever.
 */
final class Warm {
    private static final long KEEP_MS = 4 * 60000;   // a signed address runs out
    private static final int MAX_PIECE = 4 << 20;
    private static final ExecutorService pool = Executors.newFixedThreadPool(3);
    private static volatile Warm now;

    private static final class Body {
        final byte[] data;
        final Uri uri;   // after redirects: a playlist's own addresses count from here
        final Map<String, List<String>> headers;

        Body(byte[] data, Uri uri, Map<String, List<String>> headers) { this.data = data; this.uri = uri; this.headers = headers; }
    }

    private final String url;
    private final long at = SystemClock.elapsedRealtime();
    private final DataSource.Factory web;
    private final int maxHeight;
    private final String[] languages;
    private final Map<String, FutureTask<Body>> bodies = new ConcurrentHashMap<>();

    private Warm(String url, Map<String, String> headers, int maxHeight, String[] languages) {
        this.languages = languages;
        this.url = url;
        this.maxHeight = maxHeight;
        web = web(headers, null);
    }

    /** What the player (and this) downloads with: the page's own headers, and the WebView's cookie for each request's own host. */
    static DataSource.Factory web(Map<String, String> headers, TransferListener count) {
        Map<String, String> h = new HashMap<>(headers);
        String ua = null;
        for (String k : headers.keySet()) if (k.equalsIgnoreCase("User-Agent")) ua = h.remove(k);
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent(ua).setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000).setReadTimeoutMs(30000).setDefaultRequestProperties(h).setTransferListener(count);
        return new ResolvingDataSource.Factory(http, spec -> {   // never one site's session sent to another
            String cookie = CookieManager.getInstance().getCookie(spec.uri.toString());
            return cookie == null || cookie.isEmpty() ? spec : spec.withAdditionalHeaders(Collections.singletonMap("Cookie", cookie));
        });
    }

    /** Films as HLS only: a plain .mp4 is one file (and some of its hosts refuse a second reader), DASH hardly occurs. */
    static void start(String url, Map<String, String> headers, int maxHeight, String[] languages) {
        Warm w = now;
        if (w != null && w.url.equals(url) && w.fresh()) return;
        String p = Sniffer.path(url);
        if (p.endsWith(".mp4") || p.endsWith(".flv") || p.endsWith(".mpd")) { now = null; return; }
        Warm n = now = new Warm(url, headers, maxHeight, languages);
        n.fetch(url, n::top);
    }

    static void drop() { now = null; }

    private boolean fresh() { return SystemClock.elapsedRealtime() - at < KEEP_MS; }

    /** The stream's own address: when it lists several qualities, the one the player will pick is put first and fetched too. */
    private Body top() throws Exception {
        Body top = get(url, 1 << 20);
        Object list = new HlsPlaylistParser().parse(top.uri, new ByteArrayInputStream(top.data));
        if (list instanceof HlsMediaPlaylist) { piece((HlsMediaPlaylist) list); return top; }
        HlsMultivariantPlaylist m = (HlsMultivariantPlaylist) list;
        if (m.variants.isEmpty()) return top;
        // the best that fits the screen and the line, as the player chooses
        long line = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(App.app).getBitrateEstimate() * 7 / 10;
        int pick = -1, low = 0;
        for (int i = 0; i < m.variants.size(); i++) {
            Format f = m.variants.get(i).format;
            if (f.bitrate < m.variants.get(low).format.bitrate) low = i;
            if (f.height <= maxHeight && f.bitrate <= line && (pick < 0 || f.bitrate > m.variants.get(pick).format.bitrate)) pick = i;
        }
        HlsMultivariantPlaylist.Variant v = m.variants.get(pick < 0 ? pick = low : pick);
        String own = v.url.toString();
        fetch(own, () -> { Body b = get(own, 2 << 20); piece(media(b)); return b; });
        HlsMultivariantPlaylist.Rendition sound = null;   // your language, else the stream's own first choice
        int best = Integer.MAX_VALUE;
        for (HlsMultivariantPlaylist.Rendition a : m.audios) {
            if (a.url == null || !a.groupId.equals(v.audioGroupId)) continue;
            int rank = a.format.language == null ? -1 : java.util.Arrays.asList(languages).indexOf(a.format.language);
            if (rank < 0) rank = (a.format.selectionFlags & C.SELECTION_FLAG_DEFAULT) != 0 ? 100 : 101;
            if (rank < best) { best = rank; sound = a; }
        }
        if (sound != null) {
            String u = sound.url.toString();
            fetch(u, () -> { Body b = get(u, 2 << 20); piece(media(b)); return b; });
        }
        // the player reads the first in the list as well, for the film's length: a second long playlist takes a slow TV a second to read
        return new Body(first(new String(top.data, java.nio.charset.StandardCharsets.UTF_8), pick).getBytes(java.nio.charset.StandardCharsets.UTF_8), top.uri, top.headers);
    }

    /** A master playlist with its variant number `n` moved to the front; as it was when it is not laid out as expected. */
    static String first(String master, int n) {
        String[] lines = master.split("\\r?\\n");
        int at = -1, from = -1, seen = 0;
        for (int i = 0; i < lines.length; i++) if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
            if (at < 0) at = i;
            if (seen++ == n) from = i;
        }
        int to = from + 1;
        while (to < lines.length && (lines[to].trim().isEmpty() || lines[to].startsWith("#"))) to++;
        if (n == 0 || from < 0 || to >= lines.length) return master;
        List<String> out = new ArrayList<>(java.util.Arrays.asList(lines));
        List<String> block = new ArrayList<>(out.subList(from, to + 1));
        out.subList(from, to + 1).clear();
        out.addAll(at, block);
        return String.join("\n", out) + "\n";
    }

    private static HlsMediaPlaylist media(Body b) throws IOException {
        return (HlsMediaPlaylist) new HlsPlaylistParser().parse(b.uri, new ByteArrayInputStream(b.data));
    }

    /** The first piece of the picture. Not of a live stream (it starts at the end), a file read in ranges, or in little memory. */
    private void piece(HlsMediaPlaylist l) {
        if (!l.hasEndTag) { bodies.clear(); now = now == this ? null : now; return; }   // live: its playlist must be read anew
        if (l.segments.isEmpty() || App.lowRam()) return;
        HlsMediaPlaylist.Segment s = l.segments.get(0);
        if (s.byteRangeLength != C.LENGTH_UNSET) return;
        if (s.initializationSegment != null) {
            if (s.initializationSegment.byteRangeLength != C.LENGTH_UNSET) return;
            part(full(l, s.initializationSegment.url), MAX_PIECE);
        }
        if (s.fullSegmentEncryptionKeyUri != null) part(full(l, s.fullSegmentEncryptionKeyUri), 1 << 16);
        part(full(l, s.url), MAX_PIECE);
    }

    private static String full(HlsMediaPlaylist l, String u) {
        return androidx.media3.common.util.UriUtil.resolveToUri(l.baseUri, u).toString();
    }

    private void fetch(String u, Callable<Body> how) {
        FutureTask<Body> t = new FutureTask<>(how);
        if (bodies.putIfAbsent(u, t) == null) pool.execute(t);
    }

    private void part(String u, int max) { fetch(u, () -> get(u, max)); }

    private Body get(String u, int max) throws IOException {
        DataSource d = web.createDataSource();
        try {
            d.open(new DataSpec.Builder().setUri(u).setFlags(DataSpec.FLAG_ALLOW_GZIP).build());
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
            byte[] b = new byte[1 << 15];
            for (int n; (n = d.read(b, 0, b.length)) != C.RESULT_END_OF_INPUT; ) {
                out.write(b, 0, n);
                if (out.size() > max || now != this) throw new IOException("not kept");
            }
            return new Body(out.toByteArray(), d.getUri(), d.getResponseHeaders());
        } finally { d.close(); }
    }

    /** `up`, with what is here answered from memory. A fetch still under way is waited for: asking twice would take longer. */
    static DataSource.Factory over(DataSource.Factory up) {
        return () -> new Source(up.createDataSource());
    }

    private static final class Source implements DataSource {
        final DataSource up;
        Body body;
        int pos;

        Source(DataSource up) { this.up = up; }

        @Override public long open(DataSpec spec) throws IOException {
            body = null;
            Warm w = now;
            FutureTask<Body> t = w == null || !w.fresh() || spec.position != 0 || spec.length != C.LENGTH_UNSET ? null : w.bodies.remove(spec.uri.toString());   // once: a playlist asked for again is wanted new
            if (t != null) try {
                body = t.get(10, TimeUnit.SECONDS);
                pos = 0;
                return body.data.length;
            } catch (InterruptedException e) {
                throw new java.io.InterruptedIOException();
            } catch (Exception e) {
                body = null;
            }
            return up.open(spec);
        }

        @Override public int read(byte[] to, int offset, int length) throws IOException {
            if (body == null) return up.read(to, offset, length);
            if (length == 0) return 0;
            int n = Math.min(length, body.data.length - pos);
            if (n <= 0) return C.RESULT_END_OF_INPUT;
            System.arraycopy(body.data, pos, to, offset, n);
            pos += n;
            return n;
        }

        @Override public void addTransferListener(TransferListener l) { up.addTransferListener(l); }
        @Override public Uri getUri() { return body != null ? body.uri : up.getUri(); }
        @Override public Map<String, List<String>> getResponseHeaders() { return body != null ? body.headers : up.getResponseHeaders(); }
        @Override public void close() throws IOException { body = null; up.close(); }
    }
}
