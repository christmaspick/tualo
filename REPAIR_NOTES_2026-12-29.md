# tualo 工程修复记录（2026-12-29）

## 本轮已修复
- Pixiv AJAX 元数据中的 `error` 是布尔字段，改用 `optBoolean` 检查，避免把有效响应误判为失败。
- Pixiv 图片保存目录从旧的 `Pictures/X player` 改为 `Pictures/tualo`。
- 主界面水獭资源由始终播放下载 GIF 改为按状态切换静态动作：待机、解析、批量、下载中、成功、失败。
- 视频先下载到应用私有缓存目录，再复制到 `Movies/tualo`，避免把临时文件直接暴露到相册。
- 单条和批量下载均只选择本次任务新生成的文件，不再在本次下载失败时误把旧文件当作成功结果。
- 相册写入失败时删除已创建的 MediaStore 空记录。
- Manifest 增加 `extractNativeLibs=true`，符合 youtubedl-android 文档的打包要求。

## 尚未完成 / 未验证
- Pixiv Ugoira 目前仍只能下载 ZIP/帧及时间清单；GIF/MP4 编码尚未接入。
- 批量任务仍在 Activity 的单线程执行器中运行，尚未迁移到 WorkManager/前台服务；应用被系统杀进程时不能保证继续。
- 暂停、恢复、取消、失败单项重试尚未实现。
- yt-dlp 下载进度回调尚未接入，水獭当前在“下载中”显示静态下载动作，而非真实进度动画。
- X、Bilibili、Pixiv 均未做真实网络/真机回归测试。
- 当前环境没有 Gradle/Android SDK，因此没有编译 APK；Android 17 (API 37) 兼容性仍待 Android Studio 构建与真机验证。

## 构建前提示
工程使用 JDK 17、Android Gradle Plugin 8.9.1、Kotlin 2.1.10、compileSdk/targetSdk 37。请在 Android Studio 安装 Android 17 (API 37) SDK 后执行 Gradle Sync，再 Build APK。
