# tualo 1.1.0-phase3

Android 7.0 及以上的公开媒体下载工具。仅用于保存自己拥有或已获授权的内容。本版是调试构建，保留包名 com.example.xvideodownloader。早期修复记录描述旧版本。

## 使用

1. 从其他应用分享文字，或粘贴 HTTPS 作品链接。多条链接建议每行一条，最多 100 条，完全相同的链接只处理一次。
2. 单条链接可以先解析。视频画质为上限，自动模式选择可用的高画质音视频组合。平台没有符合上限的格式时可能失败。批量模式使用同一组设置。
3. 点击下载到相册。X 和 Bilibili 视频存入 Movies/tualo。Pixiv 多页作品只保存第一页原图，图片及 GIF 存入 Pictures/tualo。动图可选择 GIF 或 MP4，按帧时序合成。解析依赖平台公开接口，不提供登录、付费访问或地域限制处理。
4. 下载期间可从通知返回应用。暂停和取消在当前作品完成后生效，等待间隔内也可操作。系统仍可能终止前台服务。下次打开时可恢复中断的链接，核对后重新提交，当前文件会从头下载。新队列会覆盖旧的中断记录。
5. 历史保留最近 500 项成功记录。点击记录可打开文件、填入来源或删除记录。清空记录会保留相册文件。失败链接和取消项分别保存，供重试或重新填入。

## 构建和检查

使用 JDK 17、Android SDK Platform 37、Build Tools 35.0.0，配置 ANDROID_HOME 或 local.properties。工程包含 Gradle 8.11.1 Wrapper，第一次构建需联网。Windows 使用 gradlew.bat。

    ./gradlew clean testDebugUnitTest lintDebug assembleDebug

APK 在 app/build/outputs/apk/debug 下。arm64-v8a 适用于大多数新手机，universal 包含全部四种架构。此处的 APK 使用本次构建环境的调试签名。应用签名不同时无法直接覆盖安装，卸载会删除本地记录。发布前需配置自己的签名并审查第三方分发许可。

沿用 AGP 8.9.1，该版本官方测试到 API 36。云端使用 Gradle 8.11.1 本地发行版构建。手动解压的 Platform 37.0 r02 缺少 SDK Manager 生成的 package.xml，旧插件无法识别小数形式的 API 级别。本次仅在本地 SDK 的 source.properties 中将 AndroidVersion.ApiLevel 从 37.0 规范为 37，使用原始 android.jar。建议用 SDK Manager 安装平台。构建 SDK 和签名文件不在源码包内。

## 验证范围

单元测试覆盖链接提取、域名、数量上限、清晰度、取消统计和动图时序。编码测试在 /usr/bin 下存在 ffmpeg 和 ffprobe 时，生成三张测试图并检查两种输出的时间戳和总时长，其他环境会跳过该项。

尚待真机验证的项目如下。

- 分别使用授权的 X、B站、b23.tv 链接，检查清晰度、音画同步和相册可见性。
- 验证 Pixiv 单图、多页首图、动图两种输出及受限作品的错误提示。Android 端编码依赖 youtubedl-android 0.18.1 中的原生程序和库目录。
- 用混合队列检查通知、旋转屏幕、切换主题、暂停、取消、失败重试和中断恢复。
- Android 7 至 9 检查存储权限允许和拒绝分支。Android 13 及以上检查关闭通知后的下载行为。
