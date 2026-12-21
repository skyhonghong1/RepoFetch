# 安卓GitHub下载

Android 端的 GitHub Release 资源下载工具。**只提供 Android APK，不适配 iOS、Windows、macOS。**

## 功能

- **只识别 Release 资源直链**：
  - `https://github.com/{owner}/{repo}/releases/download/{tag}/{file}`
  - `https://github.com/{owner}/{repo}/releases/latest/download/{file}`
  - `https://release-assets.githubusercontent.com/github-production-release-asset/...`（浏览器下载地址，带临时签名；文件名从 `response-content-disposition` / `rscd` 参数解析）
  - 仓库链接、`/blob/`、`/raw/`、`raw.githubusercontent.com`、Release 页面（`/releases/tag/…`）都不再支持，会直接提示原因
- **分享导入**：从浏览器或聊天软件把 Release 链接分享进来，自动解析下载；应用只在 `/releases/download/` 等 Release 路径上响应链接打开
- **剪切板导入**：主界面读取剪切板，非 Release 链接不会填入并提示原因
- **原样下载**：不二次打包、不改后缀，按原始文件名、原始格式保存
- **下载位置自定义**：没有默认目录，首次启动提示手动选择，通过系统目录选择器（SAF）授权，之后一直使用；设置里可随时更改
- **下载记录**：记录持久保留，每一条都带「打开文件」「打开文件夹」「删除」按钮；删除时可选择只删记录或连文件一起删
- **打开文件夹**：用系统文件管理器直接定位到该文件所在目录
- **主题**：跟随系统（默认）/ 深色 / 浅色；在设置页点击后只重建设置页、不退出设置，立即生效；返回主页时主页自动按新主题重建
- **镜像源**：
  - 常用加速代理（前缀式）：gh-proxy.com、gh-proxy.org、ghproxy.net、githubproxy.cc
  - 大厂 / 高校 Release 镜像：DaoCloud（`files.m.daocloud.io`，前缀式）、阿里云（`mirrors.aliyun.com/github/releases/`）、清华 TUNA（`mirrors.tuna.tsinghua.edu.cn/github-release/`）、中科大（`mirrors.ustc.edu.cn/github-release/`）
  - 阿里云 / 清华 / 中科大属于收录制镜像：只收录热门项目，未收录时自动改直连 GitHub
  - 腾讯云镜像站没有 GitHub Release 镜像（实测 `/github-release/` 404），未加入
  - 支持切换、添加自定义前缀镜像、删除
  - 「同时测试全部延迟」：线程池并发同时测速（最多 8 个并发），不再按顺序等待；汇总最快镜像与可用数量
- **网络代理**：HTTP 代理开关 + host/port，作用于本应用全部请求
- **GitHub Token**：1.2 中**暂未启用**（仅保存到本机，不会随任何请求发送）；接入方案确认后再实现

## 构建

纯 Android SDK 手动构建，不依赖 Gradle：

```bash
ANDROID_SDK=$HOME/Android/Sdk bash build.sh   # 需要 JDK 17 + android-35 platform + build-tools 35.0.0
```

## 说明

- 镜像规则：
  - 前缀代理：`前缀 + 原始 GitHub 链接`
  - DaoCloud：`https://files.m.daocloud.io/` + 去掉 `https://` 的 GitHub 链接
  - 收录制镜像：`前缀 + owner/repo/tag/file`（再试一次展平的 `owner/repo/file`）
  - `release-assets.githubusercontent.com` 临时签名链接是 GitHub 302 后的下载地址，直接下载、不拼接镜像前缀
- 镜像失败或未收录时自动回退直连 GitHub；`Content-Type: text/html` 的错误页会被拒绝，不会留下坏文件
- 部分系统文件提供器会按 MIME 给文件自动加后缀，下载后会自动改回原始文件名
- 「打开文件夹」会依次尝试 `vnd.android.document/directory`、`resource/folder`、`inode/directory` 三种目录 MIME 唤起系统文件管理器；极少数老旧系统（如 Android 7.1 原生）没有文件管理器响应目录意图，会给出提示
- 1.1 升级到 1.2 时自动迁移镜像列表：去掉旧的 ghfast.top / gh.ddlc.top，换成新的默认列表，同时保留用户自己添加的镜像
- 已在 Android 7.1 (API 25) 模拟器上实测：升级迁移镜像列表、Release 直链下载、release-assets 签名链接下载、没有 release 链接被拒绝、阿里云 Release 镜像下载（checksum 一致）、未收录自动改直连、DaoCloud 镜像下载、通知栏记录元数据、深色/浅色/跟随系统主题在设置内切换、同时批量测速
- Android 11 起系统不允许把 `Download` 目录或存储根目录直接授权给应用，选择位置时若被拦截，先新建一个文件夹再选它