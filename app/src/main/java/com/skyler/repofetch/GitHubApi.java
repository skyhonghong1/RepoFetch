package com.skyler.repofetch;

import com.skyler.repofetch.core.Engine;
import com.skyler.repofetch.core.Mirror;
import com.skyler.repofetch.core.Repo;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** 所有方法阻塞，请在后台线程调用。Token 只发往 api.github.com。 */
public final class GitHubApi {
    private static final String BASE = "https://api.github.com";
    private final App app;

    GitHubApi(App app) { this.app = app; }

    private static final class Reply {
        int code;
        String body = "", scopes = "";
    }

    private Reply request(String url, Proxy proxy, String token, int timeout) throws IOException {
        URL u = new URL(url);
        HttpURLConnection c = (HttpURLConnection) u.openConnection(proxy);
        try {
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setRequestProperty("User-Agent", app.userAgent);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            boolean official = u.getProtocol().equals("https") && u.getHost().equalsIgnoreCase("api.github.com");
            if (token != null && !token.isEmpty() && official) {
                c.setRequestProperty("Authorization", "Bearer " + token);
                c.setInstanceFollowRedirects(false); // 避免 Token 随跳转外泄
            }
            Reply r = new Reply();
            r.code = c.getResponseCode();
            String s = c.getHeaderField("X-OAuth-Scopes");
            if (s != null) r.scopes = s;
            InputStream in = r.code < 400 ? c.getInputStream() : c.getErrorStream();
            if (in != null) {
                try (InputStream stream = in) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] b = new byte[16384];
                    for (int n; (n = stream.read(b)) > 0; ) out.write(b, 0, n);
                    r.body = out.toString("UTF-8");
                }
            }
            return r;
        } finally {
            c.disconnect();
        }
    }

    private static String error(int code) {
        if (code == 401) return "Token 无效（401）";
        if (code == 403) return "请求受限或被拒绝（403），匿名额度有限，可在设置中添加 Token";
        if (code == 404) return "仓库不存在或非公开（404）";
        if (code == 429) return "请求过于频繁（429），请稍后再试";
        return Engine.httpError(code);
    }

    /** 直连 api.github.com；代理不可用且当前选的是镜像时，绕过代理再试一次。 */
    private Reply direct(String path, String token, boolean anonymousFallback) throws Exception {
        Proxy proxy = app.store.proxy();
        Reply r;
        try {
            r = request(BASE + path, proxy, token, 15000);
        } catch (IOException e) {
            if (proxy == Proxy.NO_PROXY || app.store.selected().direct()) throw new IOException(Engine.explain(e));
            proxy = Proxy.NO_PROXY;
            try {
                r = request(BASE + path, proxy, token, 15000);
            } catch (IOException again) {
                throw new IOException(Engine.explain(again));
            }
        }
        if (r.code == 401 && anonymousFallback && !token.isEmpty()) r = request(BASE + path, proxy, "", 15000);
        if (r.code != 200) throw new IOException(error(r.code));
        return r;
    }

    /** 公开请求：非直连时先走镜像（不带 Token、不走代理），失败回退直连。 */
    private Object publicJson(String path, boolean array, String requiredKey) throws Exception {
        Mirror m = app.store.selected();
        if (!m.direct()) {
            try {
                Reply r = request(m.apply(BASE + path), Proxy.NO_PROXY, null, 12000);
                if (r.code == 200) {
                    Object v = new JSONTokener(r.body).nextValue();
                    if (array && v instanceof JSONArray) return v;
                    if (!array && v instanceof JSONObject && ((JSONObject) v).has(requiredKey)) return v;
                }
            } catch (Exception ignored) { /* 回退直连 */ }
        }
        String body = direct(path, app.vault.load(), true).body;
        return array ? new JSONArray(body) : new JSONObject(body);
    }

    public void verifyAndSave(String token) throws Exception {
        Reply r = direct("/user", token.trim(), false);
        String login = new JSONObject(r.body).optString("login");
        if (login.isEmpty()) throw new IOException("未能获取登录名");
        app.vault.save(token.trim());
        app.store.put("login", login);
        app.store.put("scopes", r.scopes);
    }

    private static Repo repo(JSONObject o) {
        JSONObject owner = o.optJSONObject("owner");
        return new Repo(owner == null ? "" : owner.optString("login"), o.optString("name"),
                o.isNull("description") ? "" : o.optString("description"),
                o.isNull("language") ? "" : o.optString("language"), o.optInt("stargazers_count"));
    }

    private static List<Repo> publicRepos(JSONArray a) {
        List<Repo> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !o.optBoolean("private")) out.add(repo(o));
        }
        return out;
    }

    public static final class Page {
        public List<Repo> repos;
        public int total;
    }

    public Page search(String keyword, int page) throws Exception {
        JSONObject o = (JSONObject) publicJson("/search/repositories?q="
                + URLEncoder.encode(keyword + " is:public", "UTF-8") + "&per_page=30&page=" + page, false, "items");
        Page p = new Page();
        p.total = o.optInt("total_count");
        p.repos = publicRepos(o.getJSONArray("items"));
        return p;
    }

    /** 读取账号的一页仓库；rawCount[0] 返回过滤前数量，用于判断是否还有下一页。 */
    public List<Repo> accountPage(boolean starred, int page, int[] rawCount) throws Exception {
        String login = app.store.get("login");
        String path = "/users/" + URLEncoder.encode(login, "UTF-8") + (starred ? "/starred?" : "/repos?type=owner&")
                + "per_page=100&page=" + page;
        JSONArray a = new JSONArray(direct(path, app.vault.load(), true).body);
        rawCount[0] = a.length();
        return publicRepos(a);
    }

    public List<JSONObject> releases(String owner, String repo) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        for (int page = 1; ; page++) {
            JSONArray a = (JSONArray) publicJson("/repos/" + owner + "/" + repo + "/releases?per_page=100&page=" + page,
                    true, "");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !o.optBoolean("draft")) out.add(o);
            }
            if (a.length() < 100) break;
            if (Thread.currentThread().isInterrupted()) break;
        }
        // ISO-8601 字符串可直接比较
        java.util.Collections.sort(out, (x, y) -> y.optString("published_at").compareTo(x.optString("published_at")));
        return out;
    }
}
