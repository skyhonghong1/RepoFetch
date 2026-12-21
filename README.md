# 安卓GitHub下载

Android 端的 GitHub Release 资源下载工具。**只提供 Android APK，不适配 iOS、Windows、macOS。**

## 功能

- **只识别 Release 资源直链**：
  - `https://github.com/{owner}/{repo}/releases/download/{tag}/{file}`
  - `https://github.com/{owner}/{repo}/releases/latest/download/{file}`
  - `https://release-assets.githubusercontent.com/github-production-release-asset/...`（浏览器下载地址，带临时签名；文件名从 `response-content-disposition` / `rscd` 参数解析）
  - 仓库链接、`/blob/`、`/raw/`、`raw.githubusercontent.com`、Release 页面（`/releases/tag/…`）都不支持，会直接提示原因
- **分享导入 / 剪切板导入**：从浏览器或聊天软件把 Release 链接分享进来，自动解析下载；主界面「剪切板粘贴」只接受 Release 直链
- **搜索 GitHub 仓库**：
  - 输入关键词原样搜索（不用加 `repo:`、`/` 等前缀，不要求完全匹配），包含关键词的公开仓库都会列出，按 GitHub 默认相关度排序
  - 没有结果时显示「无」
  - 「我 STAR 的」「我创建的」通过 GitHub Token 读取，只显示公开仓库、不显示私有仓库
  - 点仓库弹出 Release 弹窗：显示全部版本（最新在前，带版本号、日期、预发布标记），**只筛选显示 `.apk` 文件，其他类型资产一律不显示**；没有 APK 的版本显示「该版本没有 APK 文件」；点 APK 直接创建下载任务
- **原样下载**：不二次打包、不改 zip、不改后缀；按原始文件名保存，同名文件由系统自动生成不重名副本（如 `xxx (1).apk`），不会覆盖已有文件
- **下载位置自定义**：没有默认目录，首次启动提示手动选择，通过系统目录选择器（SAF）授权，之后一直使用；设置里可随时更改
- **多任务下载**：
  - 多个任务可同时下载，每个任务独立 8 线程分段（文件 ≥ 1 MB 且镜像支持 Range 时；否则单线程）
  - 支持暂停（旁边显示「删除」）、继续、失败后重试
  - 未完成任务数量不设上限，全部持久化保存；App 重启后未完成任务保留为「已暂停」，不自动开跑
  - 继续 / 重试优先按 `.part` 临时文件和分段进度续传；`.part` 被删除、改名、移动或远端文件总大小变化时重新下载
  - 镜像失败后**不会自动回退直连、不会自动重试、不会自动换源**，保留任务和 `.part`，由用户切换镜像或检查网络后手动点「重试」
  - 删除任务时可选择「只删除任务（保留未完成文件）」或「删除任务和未完成文件」
- **下载记录**：记录持久保留，每一条都带「打开文件」「打开文件夹」「删除」按钮；删除时可选择只删记录或连文件一起删
- **打开文件夹**：优先用系统文件管理器直接定位到所在目录；原生 Android 7 等不支持目录 VIEW 的系统自动改用系统文件选择器打开所在目录
- **主题**：跟随系统（默认）/ 深色 / 浅色；在设置页点击后只重建设置页、不退出设置，立即生效且不跳滚动位置
- **镜像源**：
  - 默认只保留通用前缀镜像和直连：`gh-proxy.org`、`gh-proxy.com`、`githubproxy.cc`、`ghproxy.net`、DaoCloud（`files.m.daocloud.io`，去掉 `https://` 拼接）、直连 GitHub
  - 已移除阿里云、清华、中科大等收录制 Release 镜像（只收录热门项目，未收录会 404）
  - 支持切换、添加自定义前缀镜像、删除；前缀留空表示直连
  - 「同时测试全部延迟」：所有镜像并发同时测速（不是按顺序等待），显示每个延迟并汇总最快源和可用数量
  - `release-assets.githubusercontent.com` 临时签名直链固定直连，不拼接镜像前缀
- **网络代理**：HTTP 代理开关 + host/port，作用于本应用全部请求
- **GitHub Token**：粘贴后先向 `api.github.com` 验证，验证通过才保存；Keystore 加密存储在本机，只发给 `api.github.com`，绝不发给镜像站；用于提升 API 查询额度（带 Token 5000 次/小时，匿名 60 次/小时）、读取 Star 的公开仓库和自己创建的公开仓库（搜索公开仓库不需要 Token）。推荐使用不勾任何权限的 Classic Token；带 `repo` 等权限的 Token 也能用但会提示风险，App 仍只显示公开仓库

## 构建

纯 Android SDK 手动构建，不依赖 Gradle：

```bash
ANDROID_SDK=$HOME/Android/Sdk bash build.sh   # 需要 JDK 17 + android-35 platform + build-tools 35.0.0
```

## 说明

- 镜像规则：
  - 前缀代理：`前缀 + 原始 GitHub 链接`
  - DaoCloud：`https://files.m.daocloud.io/` + 去掉 `https://` 的 GitHub 链接
  - `release-assets.githubusercontent.com` 临时签名链接直接下载、不拼接镜像前缀
- 链接校验：只接受 Release 直链；`Content-Type: text/html` 的错误页会被拒绝，不会留下坏文件
- 部分系统文件提供器会按 MIME 给文件自动加后缀，下载完成后自动改回原始文件名
- 从 1.2 升级到 1.3 时自动重建默认镜像列表（移除旧收录制源），保留用户自己添加的通用前缀源
- 已在 Android 7.1 (API 25) 模拟器上实测：首次下载位置选择、搜索与空结果、Star/我创建的列表（公开仓库）、Release 弹窗按版本倒序且仅显示 APK、8 线程下载与 SHA-256 校验一致、暂停/继续续传、失败重试续传、`.part` 被删除后重新下载、多任务同时下载（每个 8 线程）、App 重启保留暂停任务、镜像源并发测速、镜像失败不回退直连、切换主题不退出设置、下载记录打开文件/打开文件夹/删除（保留或删除文件）
- Android 11 起系统不允许把 `Download` 目录或存储根目录直接授权给应用，选择位置时若被拦截，先新建一个文件夹再选它