package com.skyler.repofetch;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * GitHub REST API。
 * 公开查询（搜索、公开仓库、Release 列表）在选中非直连镜像时优先通过所选镜像前缀转发，且不携带 Token；
 * 镜像不支持 API 或临时失败时自动回退到 api.github.com。
 * Token 只会出现在发往 api.github.com 的请求头里，绝不传给任何镜像站。
 */
public class GitHubApi {

    private static final String BASE = "https://api.github.com";
    private static final String UA = "RepoFetch/1.9.2 (Android)";

    public static class ApiException extends Exception {
        public int code;

        public ApiException(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    public static class UserInfo {
        public String login = "";
        public String name = "";
        public String scopes = "";
        public int remaining = -1;
        public int limit = -1;
    }

    public static class Repo {
        public String owner = "";
        public String name = "";
        public String fullName = "";
        public String description = "";
        public String htmlUrl = "";
        public String language = "";
        public String updatedAt = "";
        public int stars;
        public int forks;
        public boolean privateRepo;
        public boolean fork;
    }

    public static class Asset {
        public String name = "";
        public String downloadUrl = "";
        public String contentType = "";
        public long size;
    }

    public static class Release {
        public String tagName = "";
        public String name = "";
        public String publishedAt = "";
        public String htmlUrl = "";
        public boolean prerelease;
        public boolean draft;
        public List<Asset> assets = new ArrayList<Asset>();
    }

    public static class SearchResult {
        public int totalCount;
        public int rawCount;
        public List<Repo> repos = new ArrayList<Repo>();
    }

    public static class RepoPage {
        public int rawCount;
        public List<Repo> repos = new ArrayList<Repo>();
    }

    private static HttpURLConnection openApi(String url, Context ctx, String token, Proxy proxy) throws Exception {
        HttpURLConnection c = Net.open(url, proxy, 15000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        c.setRequestProperty("User-Agent", UA);
        if (token != null && token.length() > 0) {
            c.setRequestProperty("Authorization", "Bearer " + token);
        }
        return c;
    }

    /** 镜像转发公开 API：不携带任何 Token，且不走 HTTP 代理（代理只绑定直连）。 */
    private static HttpURLConnection openMirrorApi(String url) throws Exception {
        HttpURLConnection c = Net.open(url, Proxy.NO_PROXY, 12000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        c.setRequestProperty("User-Agent", UA);
        return c;
    }

    private static String networkMessage(Exception e) {
        if (e instanceof UnknownHostException) return "无法连接 api.github.com（域名解析失败），请检查网络或代理";
        if (e instanceof SocketTimeoutException) return "连接 api.github.com 超时，请检查网络或代理";
        String m = e.getMessage();
        return "网络错误" + (m != null && m.length() > 0 ? "：" + m : "：" + e.getClass().getSimpleName());
    }

    private static ApiException makeError(HttpURLConnection conn, int code) {
        String msg = "";
        try {
            InputStream es = conn.getErrorStream();
            if (es != null) {
                String body = Net.readAll(es);
                try {
                    JSONObject o = new JSONObject(body);
                    msg = o.optString("message", "");
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        String rem = conn.getHeaderField("X-RateLimit-Remaining");
        String lower = msg == null ? "" : msg.toLowerCase(Locale.US);
        if (code == 401) {
            return new ApiException(code, "Token 无效或已过期（401），请到设置重新验证");
        }
        if (code == 403) {
            if ("0".equals(rem) || lower.contains("rate limit")) {
                return new ApiException(code, "GitHub API 查询次数用尽（已限流），请稍后再试或配置 Token");
            }
            return new ApiException(code, "GitHub 拒绝访问（403）" + (msg.length() > 0 ? "：" + msg : ""));
        }
        if (code == 404) {
            return new ApiException(code, "仓库不存在或不是公开仓库（404）");
        }
        if (code == 429) {
            return new ApiException(code, "请求过于频繁（429），请稍后再试");
        }
        return new ApiException(code, "GitHub 返回 HTTP " + code + (msg.length() > 0 ? "：" + msg : ""));
    }

    /** 直连 api.github.com 请求 API；publicFallback=true 时，如果本地 Token 失效（401）则去掉 Token 重试一次。 */
    private static Object getJsonWithProxy(String url, Context ctx, boolean publicFallback, Proxy proxy)
            throws ApiException {
        HttpURLConnection conn = null;
        try {
            String token = TokenStore.getToken(ctx);
            conn = openApi(url, ctx, token, proxy);
            int code = conn.getResponseCode();
            if (code == 401 && publicFallback && token.length() > 0) {
                conn.disconnect();
                conn = openApi(url, ctx, "", proxy);
                code = conn.getResponseCode();
            }
            if (code != 200) throw makeError(conn, code);
            String body = Net.readAll(conn.getInputStream());
            return new JSONTokener(body).nextValue();
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(0, networkMessage(e));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 镜像站有时会以 200 返回自己的 HTML/错误 JSON；这类响应不当作 API 成功结果。 */
    private static boolean looksLikeApiErrorPayload(Object parsed) {
        if (parsed instanceof JSONArray) return false;
        if (!(parsed instanceof JSONObject)) return true;
        JSONObject o = (JSONObject) parsed;
        return o.has("message") && !o.has("total_count") && !o.has("full_name") && !o.has("id");
    }

    /**
     * 公开数据 API 请求：
     * 1) 选中非直连镜像源时，先去「镜像前缀 + api.github.com 地址」请求（不带 Token、不走 HTTP 代理）；
     * 2) 镜像不支持 API、返回错误页或不可用时，回退直连 api.github.com；
     * 3) 选中镜像时若本地 HTTP 代理不可用导致直连失败，再尝试一次不走代理的直连 API。
     */
    private static Object getPublicJson(String url, Context ctx, boolean publicFallback) throws ApiException {
        MirrorStore.Mirror mirror = MirrorStore.findSelected(ctx);
        boolean usingMirror = mirror != null && !mirror.isDirect()
                && mirror.prefix != null && mirror.prefix.length() > 0;
        if (usingMirror) {
            String mirrorUrl = MirrorStore.apply(mirror, url);
            if (mirrorUrl != null && mirrorUrl.length() > 0 && !mirrorUrl.equals(url)) {
                HttpURLConnection conn = null;
                try {
                    conn = openMirrorApi(mirrorUrl);
                    int code = conn.getResponseCode();
                    if (code == 200) {
                        String body = Net.readAll(conn.getInputStream());
                        Object parsed = new JSONTokener(body).nextValue();
                        if (!looksLikeApiErrorPayload(parsed)) return parsed;
                    }
                } catch (Exception ignored) {
                    // 镜像不支持 API / 返回 HTML / 网络异常：回退直连 API
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }
        try {
            return getJsonWithProxy(url, ctx, publicFallback, Net.proxy(ctx));
        } catch (ApiException first) {
            if (usingMirror && first.code == 0 && Net.proxyEnabled(ctx)) {
                try {
                    return getJsonWithProxy(url, ctx, publicFallback, Proxy.NO_PROXY);
                } catch (ApiException fallback) {
                    throw fallback;
                }
            }
            throw first;
        }
    }

    /** 验证 Token：GET /user，读取账号名、权限（X-OAuth-Scopes）与 API 配额。 */
    public static UserInfo verifyToken(Context ctx, String token) throws ApiException {
        HttpURLConnection conn = null;
        try {
            conn = openApi(BASE + "/user", ctx, token, Net.proxy(ctx));
            int code = conn.getResponseCode();
            if (code != 200) throw makeError(conn, code);
            JSONObject o = new JSONObject(Net.readAll(conn.getInputStream()));
            UserInfo u = new UserInfo();
            u.login = o.optString("login", "");
            u.name = o.isNull("name") ? "" : o.optString("name", "");
            String sc = conn.getHeaderField("X-OAuth-Scopes");
            u.scopes = sc == null ? "" : sc.trim();
            u.remaining = parseInt(conn.getHeaderField("X-RateLimit-Remaining"), -1);
            u.limit = parseInt(conn.getHeaderField("X-RateLimit-Limit"), -1);
            if (u.login.length() == 0) throw new ApiException(0, "GitHub 返回的用户信息不完整");
            return u;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(0, networkMessage(e));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static Repo parseRepo(JSONObject o) {
        Repo r = new Repo();
        JSONObject ow = o.optJSONObject("owner");
        r.owner = ow != null ? ow.optString("login", "") : "";
        r.name = o.optString("name", "");
        r.fullName = o.optString("full_name", r.owner + "/" + r.name);
        r.description = o.isNull("description") ? "" : o.optString("description", "");
        r.htmlUrl = o.optString("html_url", "https://github.com/" + r.fullName);
        r.language = o.isNull("language") ? "" : o.optString("language", "");
        r.updatedAt = o.optString("pushed_at", o.optString("updated_at", ""));
        r.stars = o.optInt("stargazers_count", 0);
        r.forks = o.optInt("forks_count", 0);
        r.privateRepo = o.optBoolean("private", false);
        r.fork = o.optBoolean("fork", false);
        return r;
    }

    /** 我 Star 过的仓库（只保留公开仓库；需要登录名，由 /user 验证时获得）。 */
    public static RepoPage listStarred(Context ctx, String login, int page) throws ApiException {
        String url = BASE + "/users/" + Uri.encode(login) + "/starred?per_page=100&page=" + page
                + "&sort=created&direction=desc";
        Object v = getPublicJson(url, ctx, false);
        if (!(v instanceof JSONArray)) throw new ApiException(0, "GitHub 返回的数据格式不对");
        JSONArray arr = (JSONArray) v;
        RepoPage result = new RepoPage();
        result.rawCount = arr.length();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (o.optBoolean("private", false)) continue; // 双保险：私有仓库不显示
            result.repos.add(parseRepo(o));
        }
        return result;
    }

    /** 我创建的仓库（/users/{login}/repos 只返回公开仓库，私有仓库拿不到也不显示）。 */
    public static RepoPage listOwned(Context ctx, String login, int page) throws ApiException {
        String url = BASE + "/users/" + Uri.encode(login) + "/repos?per_page=100&page=" + page
                + "&type=owner&sort=updated&direction=desc";
        Object v = getPublicJson(url, ctx, false);
        if (!(v instanceof JSONArray)) throw new ApiException(0, "GitHub 返回的数据格式不对");
        JSONArray arr = (JSONArray) v;
        RepoPage result = new RepoPage();
        result.rawCount = arr.length();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (o.optBoolean("private", false)) continue;
            result.repos.add(parseRepo(o));
        }
        return result;
    }

    /** 任意公开仓库详情。 */
    public static Repo getRepo(Context ctx, String owner, String repo) throws ApiException {
        String url = BASE + "/repos/" + Uri.encode(owner) + "/" + Uri.encode(repo);
        Object v = getPublicJson(url, ctx, true);
        if (!(v instanceof JSONObject)) throw new ApiException(0, "GitHub 返回的数据格式不对");
        Repo r = parseRepo((JSONObject) v);
        if (r.privateRepo) throw new ApiException(404, "这个仓库是私有仓库，本应用只浏览公开仓库");
        return r;
    }

    /**
     * 搜索仓库：输入什么就原样作为关键词，不添加命令/斜杠，不要求完全匹配。
     * 不传 sort，使用 GitHub 默认 best match（匹配度高的排在前面）。只保留公开仓库。
     */
    public static SearchResult searchRepos(Context ctx, String keyword, int page) throws ApiException {
        String q = keyword == null ? "" : keyword.trim();
        // 让 GitHub 只返回公开仓库，避免私有结果占用分页名额，总数也只统计公开仓库
        q = q.length() == 0 ? "is:public" : (q + " is:public");
        String url = BASE + "/search/repositories?q=" + Uri.encode(q)
                + "&per_page=30&page=" + page;
        Object v = getPublicJson(url, ctx, true);
        if (!(v instanceof JSONObject)) throw new ApiException(0, "GitHub 返回的数据格式不对");
        JSONObject root = (JSONObject) v;
        SearchResult res = new SearchResult();
        res.totalCount = root.optInt("total_count", 0);
        JSONArray arr = root.optJSONArray("items");
        if (arr != null) {
            res.rawCount = arr.length();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (o.optBoolean("private", false)) continue;
                res.repos.add(parseRepo(o));
            }
        }
        return res;
    }

    private static Release parseRelease(JSONObject o) {
        if (o == null) return null;
        Release rel = new Release();
        rel.tagName = o.optString("tag_name", "");
        rel.name = o.isNull("name") ? "" : o.optString("name", "");
        rel.publishedAt = o.isNull("published_at") ? "" : o.optString("published_at", "");
        if (rel.publishedAt.length() == 0) {
            rel.publishedAt = o.isNull("created_at") ? "" : o.optString("created_at", "");
        }
        rel.htmlUrl = o.optString("html_url", "");
        rel.prerelease = o.optBoolean("prerelease", false);
        rel.draft = o.optBoolean("draft", false);
        if (rel.draft) return null;
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) {
            for (int j = 0; j < assets.length(); j++) {
                JSONObject a = assets.optJSONObject(j);
                if (a == null) continue;
                Asset as = new Asset();
                as.name = a.optString("name", "");
                as.size = a.optLong("size", 0);
                as.downloadUrl = a.optString("browser_download_url", "");
                as.contentType = a.optString("content_type", "");
                if (as.name.length() > 0 && as.downloadUrl.length() > 0) rel.assets.add(as);
            }
        }
        return rel;
    }

    /** 某个仓库的全部 Release 版本（自动翻页取完），按发布日期从新到旧排序。 */
    public static List<Release> listAllReleases(Context ctx, String owner, String repo) throws ApiException {
        List<Release> list = new ArrayList<Release>();
        int page = 1;
        while (true) {
            String url = BASE + "/repos/" + Uri.encode(owner) + "/" + Uri.encode(repo)
                    + "/releases?per_page=100&page=" + page;
            Object v = getPublicJson(url, ctx, true);
            if (!(v instanceof JSONArray)) throw new ApiException(0, "GitHub 返回的数据格式不对");
            JSONArray arr = (JSONArray) v;
            for (int i = 0; i < arr.length(); i++) {
                Release rel = parseRelease(arr.optJSONObject(i));
                if (rel != null) list.add(rel);
            }
            if (arr.length() < 100) break;
            page++;
        }
        Collections.sort(list, new Comparator<Release>() {
            public int compare(Release a, Release b) {
                String da = a.publishedAt == null ? "" : a.publishedAt;
                String db = b.publishedAt == null ? "" : b.publishedAt;
                return db.compareTo(da);
            }
        });
        return list;
    }
}