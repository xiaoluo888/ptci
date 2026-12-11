# 轻记 iOS

iOS 客户端，开发中。

## 和 Android 版的关系

Android 版在 `android/`，功能与交互已经定型（见根目录 `README.md`）。iOS 版沿用同一套产品逻辑，但**不能照搬实现**——iOS 没有悬浮球、不允许第三方 App 读取其他 App 的屏幕内容，两条主力识别通道在 iOS 上都不存在。

## 需要重新设计的部分

| Android 的做法 | iOS 上的限制 | 可能的替代 |
| --- | --- | --- |
| 悬浮球 + 无障碍读屏 | iOS 不允许跨 App 悬浮窗，也不开放读屏 | 快捷指令（Shortcuts）、手动记账、剪贴板识别 |
| 通知监听 | 没有通知读取权限 | 无替代，只能靠手动 |
| 本地 SQLite | 无限制 | SwiftData / Core Data / SQLite |

## 可以复用的部分

解析引擎（`PayParser`、`CategoryRules`）和分类配色是纯逻辑，不依赖 Android API。用 Kotlin Multiplatform 可以把这部分直接搬到 iOS；用 Swift 重写也可以，但规则要一条条对着测试用例校对。

## 约定

- 代码只放 `ios/`，不要污染 `android/` 或仓库根
- 分支走 `ios/develop` → `ios/master`，与 Android 的 `android/develop` → `android/master` 平行
- 具体技术栈（SwiftUI / KMP）尚未确定，定了之后补到这里
