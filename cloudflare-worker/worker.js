// RepoFetch 私有镜像。应用中添加前缀：https://你的域名/你的密钥/
const API_PATH = /^\/(search\/repositories|repos\/[^/]+\/[^/]+\/releases)$/;

function allowed(url) {
  if (url.protocol !== 'https:') return false;
  if (url.hostname === 'github.com')
    return /^\/[^/]+\/[^/]+\/releases\/(download\/.+|latest\/download\/.+)$/.test(url.pathname);
  return url.hostname === 'api.github.com' && API_PATH.test(url.pathname);
}

export default {
  async fetch(request, env) {
    if (request.method !== 'GET' && request.method !== 'HEAD') return new Response('method not allowed', { status: 405 });
    const incoming = new URL(request.url);
    const prefix = `/${env.SECRET}/`;
    if (!env.SECRET || !incoming.pathname.startsWith(prefix)) return new Response('not found', { status: 404 });

    // 路径里的 // 可能被合并成 /，这里一并兼容
    const raw = incoming.pathname.slice(prefix.length).replace(/^https?:\/+/i, 'https://');
    let target;
    try { target = new URL(raw + incoming.search); } catch { return new Response('bad url', { status: 400 }); }
    if (!allowed(target)) return new Response('forbidden', { status: 403 });

    // 只转发下载需要的请求头，绝不转发 Authorization / Cookie
    const headers = new Headers();
    for (const name of ['Range', 'User-Agent', 'Accept']) {
      const value = request.headers.get(name);
      if (value) headers.set(name, value);
    }
    return fetch(target, { method: request.method, headers, redirect: 'follow' });
  },
};
