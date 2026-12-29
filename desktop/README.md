# 图捞 Windows 便携版 1.0.0

适用于 64 位 Windows 10 / 11。请完整解压 ZIP 后双击 Tualo.exe，保留同目录下的 runtime、lib、工具和 app.jar。首次启动会在当前目录解压并校验媒体工具，请保留至少 250 MB 空间。无需安装 Java 或 Python。本版没有 Windows 代码签名。若启动器无法运行，可在解压目录的命令提示符中执行以下命令查看错误。

    runtime\bin\java.exe -Dfile.encoding=UTF-8 -cp "app.jar;lib/*" com.example.xvideodownloader.DesktopKt

- 下载支持单条公开媒体链接和从分享文本提取网址。粘贴并下载会读取剪贴板，默认选择最高画质，分辨率选项表示上限。实际支持范围由 yt-dlp、网站权限和网络决定。请只下载有权保存的内容。
- 默认输出到用户目录下的 Downloads\Tualo。可更改保存位置，任务日志仅在当前会话内显示。
- 搜图沿用安卓端的关键词匹配和引擎解析。双击打开来源。授权接口默认关闭。在引擎设置中申请密钥、填写并勾选对应接口，每次查询可能产生费用。搜索设置和密钥仅在本次运行中保留。关键词会发送至启用的来源。以图搜图需确认上传 JPEG 副本，第三方按各自政策处理数据。引擎报告的匹配不证明首发来源。
- 文件转换支持本地视频转 GIF，宽度不超过原图，可调帧率。Word 转 PDF 需要将 LibreOffice 安装到默认目录。建议仅转换可信文档。
- 查看新版会打开 GitHub Releases。桌面版使用独立版本号，未包含安卓端的账户登录、图集选择、桌面组件或后台自动升级。

## 构建与验证

在源码目录使用 Linux x64、JDK 17、ImageMagick、curl、zip、unzip 和 Bash，执行 bash desktop/build.sh。默认输出到 desktop/build。构建脚本下载依赖并核对运行时与媒体工具的 SHA-256，编译共享 Kotlin 代码和桌面 UI，通过 Launch4j 生成启动器。
在解压目录中使用上述 java 命令，末尾加 --test 可检查链接提取、格式选择和图片压缩。加 --smoke 可联网测试关键词搜索，需要图形环境。

## 随附组件与源代码

运行时和媒体工具均为独立的上游发行文件。许可证见包内 LICENSE、runtime/legal、各组件的许可文件和上游项目。

- Eclipse Temurin JRE 17.0.21.1+2，GPLv2 + Classpath Exception，https://github.com/adoptium/temurin17-binaries/releases/tag/jdk-17.0.21.1%2B2
- yt-dlp 2026.12.12，独立 Windows 构建包含 GPLv3+ 组件，https://github.com/yt-dlp/yt-dlp/releases/tag/2026.12.12
- FFmpeg / FFprobe 9.1 essentials，GPLv3，https://github.com/GyanD/codexffmpeg/releases/tag/9.1 和 https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz
- Launch4j 3.50，启动器许可见 launch4j-license.txt，https://launch4j.sourceforge.net/
- Kotlin 2.2.10 和 FlatLaf 3.6.1，Apache 2.0，https://github.com/JetBrains/kotlin 和 https://github.com/JFormDesigner/FlatLaf
- jsoup 1.18.3，MIT，https://jsoup.org/
- JSON-java 20240303，https://github.com/stleary/JSON-java
