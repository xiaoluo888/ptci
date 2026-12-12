# 轻记 iOS

iOS 客户端使用 SwiftUI，支持 iOS 17 及以上。账本首页聚合月度收支与结余、分类统计和按日明细。支持按分类或备注搜索当月记录，以及新增、编辑和删除账目。账目以整数分保存在设备本地。

## 开发和运行

用 Xcode 打开 `ios/Qingji.xcodeproj`，选择 `Qingji` 方案。运行到 iPhone 前，在 Signing & Capabilities 为目标选择本机的开发团队。

在仓库根目录执行以下命令可构建模拟器版本。

```sh
xcodebuild -project ios/Qingji.xcodeproj -scheme Qingji -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

在仓库根目录运行支付截图与账本回归测试。

```sh
qa_dir="$(mktemp -d)"
xcrun swiftc ios/Qingji/{LedgerEntry,LedgerStore,PaymentRecognition}.swift \
  ios/Tests/PaymentRecognitionTests.swift -o "$qa_dir/payment-tests" &&
  "$qa_dir/payment-tests"
```

## 支付截图记账

轻记将选定的支付结果或账单详情截图发送给当前选中的模型，提取实付金额、商户和明确的支付时间。快捷指令在后台保存识别出的支出，保留付款界面。账本里的截图按钮也支持从相册选图，核对后手动保存。

在账本右上角点齿轮打开「识别模型」，选择 DeepSeek 或阿里云百炼，再保存对应的 API Key。两家的 Key 分别存入设备钥匙串。百炼使用北京地域的兼容接口。识别默认关闭思考，百炼的 `glm-5.4` 仅支持思考模式，选择它时需要主动开启。

DeepSeek 使用 `deepseek-flash`。百炼可选 `qwen4-max`、`glm-5.4`、`kimi-k3.1-pro`、`deepseek-v4.1-flash-1017`、`deepseek-v4.1-flash` 和 `qwen4-35b-a3b`。

在 iOS 18 或更新版本上，可以把这个流程绑定到辅助触控的小圆点。

1. 在「快捷指令」里新建一个快捷指令，命名为「轻记支付记账」。
2. 先添加系统的「截屏」操作，再添加轻记的「识别支付截图」操作。把「截图」输入设为上一步的截屏结果。
3. 打开「设置 → 辅助功能 → 触控 → 辅助触控 → 自定操作 → 轻点两下」，选「轻记支付记账」。
4. 在微信或支付宝的支付成功页或账单详情页双击小圆点。快捷指令显示识别进度，并在保存后显示商户、金额和时间。点「知道了」留在支付页面。iOS 18.2 及以上可点「查看这笔」进入轻记。账单详情里的支付时间会作为记账日期。
5. 遇到重复账单或近期同商户同金额的疑似重复支出时，选择「跳过」或「仍要记一笔」。金额不明确时会提示重试。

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
- 临时功能分支从 `ios/develop` 创建，验证后合入 `ios/develop`，稳定版本再合入 `ios/master`
- Android 分支使用 `android/develop` → `android/master`
