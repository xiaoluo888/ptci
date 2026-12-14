# 轻记 iOS

iOS 客户端使用 SwiftUI，支持 iOS 17 及以上。账本首页默认显示本月支出。切换「今日 / 本周 / 本月」时，金额、笔数、分类占比和按日明细一起更新。本周按手机本地时间从周一零点算到下周一零点（不含），跨月、跨年也包含整周。点支出标题可选择历史月份。

圆环中心显示全部支出，图例按金额从高到低展示前五类，百分比按全部支出向下取整。超过五类时，其余支出保留为浅色底环。点图表或底部「统计」可查看完整分类、收入和结余。支持按分类或备注搜索，以及新增、编辑和删除账目。账目以整数分保存在设备本地。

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

## 用 SideStore 给自己和朋友安装

在 Mac 的仓库根目录运行：

```sh
./ios/package-sidestore.sh
```

命令会构建 iPhone 的 Release 版本，将未签名的 IPA 放到 `ios/build/`，并打印文件路径。文件名包含 App 版本和构建号。打包时无需连接 iPhone，也无需登录 Apple 账号。把这个 `.ipa` 文件发给朋友即可。

SideStore 会用安装包的显示名注册 App ID。为避免 Apple 拒绝中文 `appIdName`，脚本只给这个安装包使用英文显示名 `Qingji`。Xcode 直接安装的版本仍叫「轻记」。SideStore 默认可能在 Bundle ID 后追加团队标识，新安装的 Qingji 会有独立的本地账本。确认账目已迁移前，请保留原来的「轻记」。

1. 每个人第一次用自己的电脑和 Apple 账号，按 [SideStore 安装指南](https://docs.sidestore.io/docs/installation/install) 在 iPhone 上安装并刷新 SideStore。轻记要求 iOS 17 或更新版本。
2. 在 iPhone 上把轻记的 IPA 存到「文件」。连上 Wi-Fi，打开 LocalDevVPN，然后在 SideStore 的 **My Apps** 点左上角的 **＋**，选择轻记 IPA，等待签名和安装完成。
3. 免费账号的签名有效期为 7 天。到期前在 **My Apps** 分别刷新轻记和 SideStore。常规续签可以直接在手机上完成。更新轻记时，用原来的 Apple 账号在 SideStore 导入新版 IPA 覆盖安装。手机上已有账本时，先保留原 App 并确认能覆盖安装。

模拟器可以验证轻记功能。导入 IPA、安装和续签都在 iPhone 真机上验证。首次安装后可先手动刷新轻记，再打开确认账本仍在。

## 支付截图记账

轻记将单笔交易截图发送给当前选中的模型，识别金额、交易对方、发生时间和分类。DeepSeek、阿里云百炼和中转站都用严格工具调用返回账单字段，共用一份 JSON Schema。客户端再次校验交易类型、整数分和分类，通过后才会自动入账。分类沿用 Android 的收支列表。已确认的他人转账固定记为「转账」收入。快捷指令在后台保存明确的收支，保留当前界面。相册选图可在保存前核对。

金额取页面上的原始数字，抵扣另算：`amount_cents` 填总额、原价或退款金额，`deduct_cents` 填红包、优惠券、立减合计，客户端做减法后才入账。一共 7.50 元、其中 0.20 元是红包时，账本只记实际退回的 7.30 元。`deduct_cents` 大于 `amount_cents`、或两个字段不是整数分，整条结果按识别失败处理，不入账。

方向看完整的收款短语，不看裸词：「收款方」「收款人」「转账给」「已转账」只是支出页的标签，判支出；只有「你已收款」「已领取对方转账」「转账到账」才是收入。

查重只有一套口径（与 Android 一致）：方向 + 金额 + 归一后的商户 + 截图上的交易时间。相册选图和快捷指令两条路都走 `LedgerStore.saveRecognized`，同一笔被识别两次会认成同一笔；截图没有确切交易时间时退化成 30 分钟窗口。撞上重复不直接入库也不丢弃，弹卡片让用户选「跳过」还是「仍然记一笔」，不表态（倒计时走完）按不记录处理。

快捷指令在另一个进程里写盘，所以回到前台时会重读账本；「查看这笔」要打开的记录 id 也另存一份，避免前后台进程之间递丢。

在账本底部点「设置」打开「识别模型」，选择 DeepSeek、阿里云百炼或中转站，再保存对应的 API Key。三家的 Key 分别存入设备钥匙串，互不复用。百炼使用北京地域的兼容接口。识别默认关闭思考，百炼的 `glm-5.4` 仅支持思考模式，选择它时需要主动开启。

DeepSeek 使用 `deepseek-flash`。百炼可选 `qwen4-max`、`glm-5.4`、`kimi-k3.1-pro`、`deepseek-v4.1-flash-1017`、`deepseek-v4.1-flash` 和 `qwen4-35b-a3b`。中转站走 `https://www.codeok.cc/v1` 的兼容接口，请求 `deepseek-v4.1-flash`（中转站不接受 `-1017` 后缀，实测返回 404 `model_not_found`）。中转站转发的是同一个 1017 模型，配置标识另起为 `relay/deepseek-v4.1-flash-1017`，请求体里的 `model` 字段与实际 `modelID` 分开维护，避免和百炼那条撞值。

在 iOS 18 或更新版本上，可以把这个流程绑定到辅助触控的小圆点。

1. 在「快捷指令」里新建一个快捷指令，命名为「轻记支付记账」。
2. 先添加系统的「截屏」操作，再添加轻记的「识别支付截图」操作。把「截图」输入设为上一步的截屏结果。
3. 打开「设置 → 辅助功能 → 触控 → 辅助触控 → 自定操作 → 轻点两下」，选「轻记支付记账」。
4. 在微信或支付宝的付款、收款或退款详情页双击小圆点。快捷指令会显示识别进度，保存结果含金额和分类。系统显示账单卡片时，点「知道了」留在原页面，iOS 18.2 及以上可点「查看这笔」进入轻记。如果系统没有显示完成提示，可以在快捷指令末尾添加「显示通知」，内容选「识别支付截图」的结果。
5. 已到账的收款记为收入。成功退款另记一笔「退款」收入，保留原支出，部分退款按本次退款金额记录。本人账户之间的划转会提示已识别，不计入收支。
6. 遇到疑似重复交易时，可选择「跳过」或「仍然记一笔」。待处理交易、金额或方向不明确的页面会提示重试。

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
