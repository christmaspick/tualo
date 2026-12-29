# X player Android 工程（多平台适配预览版）

- 应用名：X player
- applicationId：com.example.xvideodownloader
- Android：minSdk 24，compileSdk/targetSdk 37（Android 17）
- 技术：Kotlin + Android Views + youtubedl-android 0.18.1 + FFmpeg

## 当前版本功能状态

- X（x.com / twitter.com）：接入 yt-dlp 解析与下载流程，公开视频能否下载取决于上游页面可访问性。
- Bilibili（bilibili.com / b23.tv）：接入同一 yt-dlp 解析与下载流程，支持读取实际可用格式；部分视频可能因登录、会员、地区或平台限制无法访问。
- Pixiv：目前仅识别链接并提示未接入。当前工程使用的 yt-dlp Android 引擎没有 Pixiv 普通作品/Ugoira 的完整提取流程；Pixiv Ugoira 通常需要 gallery-dl 获取帧压缩包及帧时序，再用 FFmpeg 合成为 GIF/MP4。此版本没有把 Pixiv 标记为已支持。
- 视频保存位置：系统媒体库 Movies/X player，正常情况下会显示在相册视频中。
- 历史记录：本地保存下载链接、标题、清晰度、大小和媒体库 URI。

## 构建 APK

1. 安装 Android Studio、JDK 17。
2. 在 SDK Manager 安装 Android 17 / API 37 和对应 Build Tools。
3. 用 Android Studio 打开本项目根目录（包含 settings.gradle.kts 的 XVideoDownloader 文件夹）。
4. 等待 Gradle 同步完成。
5. 选择 Build > Build Bundle(s) / APK(s) > Build APK(s)。
6. APK 输出通常位于 app/build/outputs/apk/debug/app-debug.apk。

## 注意

- 本工程尚未在本环境完成 Android SDK 编译及真机验证。
- 下载仅用于你拥有或获得授权保存的内容；请遵守各平台服务条款和著作权规定。
- X / Bilibili 提取能力依赖上游 yt-dlp 版本与平台变化。

## Pixiv 实装进度（开发版）

- 普通公开插画：通过作品页 OpenGraph 图片地址获取原图，写入系统相册 `Pictures/X player`。
- Ugoira：调用公开 AJAX 元数据接口读取帧文件名与每帧 delay，下载原始 ZIP、按安全路径解压，并写出 `frames_timing.txt`。
- GIF/MP4：本次仍未完成编码输出。工程会明确显示“GIF/MP4 编码器仍需完成”，不会把 ZIP 或帧目录伪称为 GIF/MP4。下一步需将已打包 FFmpeg 的可调用接口接入并验证 GIF palette 与 MP4 编码参数。
- Pixiv 仅尝试公开且无需登录可访问的作品；Pixiv 服务端可能对 AJAX 元数据接口要求授权，遇到这种情况会提示失败，不绕过登录或访问控制。

## 批量下载（新增）
- 首页链接框支持多行输入；每行粘贴一个公开视频链接，也支持空格、逗号或分号分隔。
- 点击“批量解析并下载”，应用按输入顺序逐一处理 X / Bilibili 视频。
- “批量下载间隔（秒）”设置每个任务完成后、下一个任务开始前的等待时间；范围 0–3600 秒，默认 5 秒。
- 单批最多 100 个链接；重复链接会去重；Pixiv 图片/Ugoira 不属于视频批量队列，会提示用户移除。
- 每个成功下载的视频会保存到系统相册 `Movies/X player` 并写入本地历史；单条失败不会中断后续链接，结束时汇总成功和失败数量。
- 当前批量任务使用应用内单线程执行器，应用进程被系统终止时任务不会保证继续；正式发布版建议迁移到前台服务或 Android 用户发起的数据传输任务，并补充暂停/取消和逐项进度。
