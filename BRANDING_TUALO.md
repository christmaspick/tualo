# tualo 品牌资源更新

- 应用显示名称：tualo
- 启动图标：`app/src/main/res/drawable-nodpi/tualo_icon.png`
- 吉祥物静态动作：idle、downloading、success、error、retry、batch、paused、link
- 下载动画：`mascot_animation.gif`，由首页 `GifMascotView` 播放
- 媒体保存目录：`Movies/tualo` 与 `Pictures/tualo`

本次只更新品牌、图标和首页下载动画资源；GIF 吉祥物动画已加入 Android 首页。其余动作以 PNG 资源提供，后续可根据解析、成功、失败、暂停等任务状态切换展示。
