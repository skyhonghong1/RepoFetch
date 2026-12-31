# RepoFetch · 安卓GitHub下载

GitHub Release 资源下载器（Android 7.0+）。原生 Java，零第三方依赖。

![设计稿](design/preview.png)

*上图为设计稿与示例数据，不是真机截图。*

## 功能
- 识别 Release 直链（含 latest、临时签名直链），支持分享/打开链接/剪切板
- 8 线程分段下载、断点续传、自动重试 3 次
- 多镜像线路、并发测速、拖动排序；HTTP 代理仅作用于直连
- 搜索公开仓库、我 Star 的、我创建的；Release 中只列 APK
- SAF 自选下载目录；下载记录、APK 安装

## 从 v1.9.2 升级
v2.0.0 使用相同包名与原签名密钥，可直接覆盖安装。首次启动会自动迁移旧版的下载目录、镜像与选中线路、HTTP 代理、下载记录、未完成任务/分段进度以及已保存的 Token；旧版偏好文件会保留，迁移只执行一次。详见 [RELEASE_NOTES.md](RELEASE_NOTES.md)。

## 安全提示
第三方镜像能看到并理论上可以篡改经它下载的文件。安装敏感应用时请使用“直连 GitHub”。
镜像站与本项目无关联。

## 构建
JDK 17 + Android SDK 34：`./gradlew assembleDebug`；核心测试：`./run-tests.sh`。

## 许可证
MIT
