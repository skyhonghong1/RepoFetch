# 安卓GitHub下载

Android 端的 GitHub 链接抓取 / 下载工具。**只提供 Android APK，不适配 iOS、Windows、macOS。**

## 功能

- **链接导入**：仓库链接、单文件链接（`/blob/`、`/raw/`、`raw.githubusercontent.com`）、Release 资源链接（`/releases/download/…`）都能识别；也认 `owner/repo`、`git@github.com:owner/repo.git`、带 `/tree/分支` 的链接
- **分享导入**：从浏览器或聊天软件把 GitHub 链接分享进来，自动解析下载
- **剪切板导入**：主界面一键读取剪切板
- **原样下载**：不二次打包、不改后缀。仓库链接下载 GitHub 自己生成的 `仓库-分支.zip`；单文件和 Release 资源按原始文件名、原始格式保存
- **下载位置自定义**：没有默认目录，首次启动提示手动选择，通过系统目录选择器（SAF）授权，之后一直使用；设置里可随时更改
- **下载记录**：记录持久保留，每一条都带「打开文件」「打开文件夹」「删除」按钮；删除时可选择只删记录或连文件一起删
- **打开文件夹**：用系统文件管理器直接定位到该文件所在目录
- **主题**：跟随系统 / 深色 / 浅色，可随时切换（切换后立即生效）
- **镜像源**：内置直连、gh-proxy.com、ghproxy.net、gh.ddlc.top、ghfast.top，支持切换、添加自定义前缀镜像、删除、一键测试全部延迟
- **网络代理**：HTTP 代理开关 + host/port，作用于本应用全部请求
- **GitHub Token（可选）**：填入后读取仓库信息不再受匿名 API 限流影响

## 构建

纯 Android SDK 手动构建，不依赖 Gradle：

```bash
ANDROID_SDK=$HOME/Android/Sdk bash build.sh   # 需要 JDK 17 + android-35 platform + build-tools 35.0.0
```

## 说明

- 镜像前缀规则：`前缀 + 原始 GitHub 链接`，前缀留空表示直连。
- 默认分支：先读 `api.github.com`，失败时从仓库网页里取，再不行按 URL 分支 → main → master 依次尝试。
- 仓库下载会校验 zip 魔数、单文件下载会校验 Content-Type，镜像返回错误页时自动换分支或报错，不会留下坏文件。
- 部分系统文件提供器会按 MIME 给文件自动加后缀（如 `README.md` 变 `README.md.txt`），下载后会自动改回原始文件名。
- 「打开文件夹」会依次尝试 `vnd.android.document/directory`、`resource/folder`、`inode/directory` 三种目录 MIME 唤起系统文件管理器；极少数老旧系统（如 Android 7.1 原生）没有文件管理器响应目录意图，会给出提示。
- 已在 Android 7.1 (API 25) 模拟器上实测：首次选目录、仓库下载、单文件下载、打开文件、删除记录/删文件、深色/浅色/跟随系统主题切换、一键测速。
- Android 11 起系统不允许把 `Download` 目录或存储根目录直接授权给应用，选择位置时若被拦截，先新建一个文件夹再选它。
