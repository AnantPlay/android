package me.champdev.weblock;

final class Warp {
    static java.net.Proxy proxyFor(String host) { return java.net.Proxy.NO_PROXY; }

    static java.net.HttpURLConnection connect(String url, java.net.Proxy p, int connectMs, int readMs) throws java.io.IOException {
        throw new java.io.IOException("no network in tests");
    }
}
