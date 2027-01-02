# 私有加速镜像

1. 域名需已托管在你的 Cloudflare 账号。把 `wrangler.toml` 里的 `dl.example.com` 改成你的子域名。
2. 在本目录执行 `npx wrangler login`、`npx wrangler deploy`。
3. `npx wrangler secret put SECRET`，输入一串长随机字符（字母和数字）。
4. 在应用“设置 → 添加镜像”填前缀 `https://你的子域名/密钥/`，选中后测速。

密钥就是访问凭证，只发给信任的朋友；泄露后重新执行第 3 步。
免费版每天 10 万次请求，32 线程下一个文件会用掉几十次。
速度取决于你所在网络到 Cloudflare 的线路，可能不如公共镜像，请实测比较。
