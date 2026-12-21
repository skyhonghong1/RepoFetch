# RepoFetch

Android 端 GitHub 仓库链接抓取 / 下载工具。**只做 Android APK，不支持 iOS、Windows、macOS。**

## 功能

- **链接导入**：粘贴 GitHub 仓库链接（`https://github.com/owner/repo`、`owner/repo`、`git@github.com:owner/repo.git`、带 `/tree/branch` 的链接都能识别）
- **系统分享导入**：在浏览器 / 聊天软件里分享 GitHub 链接到本应用，自动开始解析下载
- **剪切板导入**：主界面一键读取剪切板
- **仓库读取与下载**：下载当前分支 zip 到 `内部存储/Download/RepoFetch`，完成后可打开 / 分享 / 复制仓库链接
- **镜像源**：内置直连、gh-proxy.com、ghproxy.net、gh.ddlc.top、ghfast.top，可在设置里切换、添加自定义前缀镜像、删除
- **一键测速**：设置页一次性测试全部镜像延迟，标注最快项；主界面可单独测当前镜像
- **网络代理**：设置里开启 HTTP 代理（host + port），作用于本应用全部请求
- **GitHub Token（可选）**：填入后读取仓库信息不再受匿名 API 限流影响

## 构建

纯 Android SDK 手动构建，不依赖 Gradle：

```bash
bash build/build.sh   # 需要 JDK 17 + android-35 platform + build-tools 35
```

## 说明

- 镜像前缀规则：`前缀 + 原始 GitHub 链接`，留空前缀表示直连。
- 仓库信息（默认分支）通过 `api.github.com` 读取；读取失败时按 URL 分支 → main → master 依次尝试，不影响下载。
- 下载成功判定会校验 zip 魔数，镜像返回错误页时自动换下一个分支 / 报错，不会保存坏文件。
