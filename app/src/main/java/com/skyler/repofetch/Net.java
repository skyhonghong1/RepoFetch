package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;


/** 网络基础：代理、统一 UA、简易读取。 */
public class Net {

    private static SharedPreferences cfg(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    public static boolean proxyEnabled(Context c) {
        return cfg(c).getBoolean("proxy_on", false);
    }

    public static Proxy proxy(Context c) {
        SharedPreferences sp = cfg(c);
        if (!sp.getBoolean("proxy_on", false)) return Proxy.NO_PROXY;
        String host = sp.getString("proxy_host", "").trim();
        int port;
        try {
            port = Integer.parseInt(sp.getString("proxy_port", "").trim());
        } catch (Exception e) {
            return Proxy.NO_PROXY;
        }
        if (host.length() == 0 || port <= 0 || port > 65535) return Proxy.NO_PROXY;
        return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(host, port));
    }

    public static String token(Context c) {
        return TokenStore.getToken(c);
    }

    public static HttpURLConnection open(String url, Proxy p, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(p);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "RepoFetch/1.9.0 (Android)");
        c.setRequestProperty("Accept", "*/*");
        return c;
    }

    public static String readAll(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** 测速：返回毫秒，失败返回 -1。 */
    public static long latency(Context c, String url) {
        return latencyWithProxy(url, proxy(c));
    }

    /** 只走直连（不经过 HTTP 代理）的测速，用于镜像前缀源。 */
    public static long latencyNoProxy(String url) {
        return latencyWithProxy(url, Proxy.NO_PROXY);
    }

    /** 镜像测速：HTTP 代理只绑定「直连 GitHub」，其他镜像源始终不走 HTTP 代理。 */
    public static long latencyForMirror(Context c, MirrorStore.Mirror m) {
        String url = MirrorStore.probeUrl(m);
        if (m != null && m.prefix != null && m.prefix.length() > 0) {
            return latencyNoProxy(url);
        }
        return latency(c, url);
    }

    private static long latencyWithProxy(String url, Proxy p) {
        long t0 = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            conn = open(url, p, 8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Range", "bytes=0-0");
            int code = conn.getResponseCode();
            // 只有 2xx / 3xx 才算可用；403/404 等说明站点拒绝或路径无效
            if (code >= 200 && code < 400) return System.currentTimeMillis() - t0;
            return -1;
        } catch (Exception e) {
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
