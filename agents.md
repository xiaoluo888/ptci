# 开发规范（agents.md）

本文件是本仓库的协作约定，所有改动（人或 AI）都必须遵守。
**改动仓库结构的流程本身也要改这里，不要只在口头说明。**

---

## 0. 仓库结构

```
android/     Android 客户端（Kotlin + Compose），已发布，1.x 版本线
ios/         iOS 客户端，开发中
```

**所有 Android 的 gradle 命令都要先 `cd android`**，在仓库根目录执行会报找不到工程。
签名文件、`local.properties`、`build/` 都在 `android/` 下，不在仓库根。

iOS 端的代码只允许出现在 `ios/`，不要把 Swift 文件或 Xcode 工程放到根目录或 `android/`。

---

## 1. 分支模型

| 分支 | 定位 | 允许直接提交 |
| --- | --- | --- |
| `android/master` | Android 稳定分支，也是仓库默认分支。只接受验证过的改动，随时可发版 | ❌ 禁止 |
| `android/develop` | Android 集成分支。日常合并到这里，允许不稳定 | ❌ 禁止直接开发 |
| `hotfix/*` | Android 修复分支，从 `android/master` 拉出 | ✅ |
| `feature/*` | Android 新功能分支，从 `android/develop` 拉出 | ✅ |
| `ios/master` | iOS 稳定分支，规则同 `android/master` | ❌ 禁止 |
| `ios/develop` | iOS 集成分支，规则同 `android/develop` | ❌ 禁止直接开发 |

> 四个长期分支都通过临时分支合入改动。
>
> iOS 两条分支从当时的 Android 分支创建，共享 Android 代码作为参考。
> `android/` 和 `ios/` 已是分支名前缀，单独创建 `android` 或 `ios` 分支会与现有引用冲突。

## 2. 开发流程

### 2.1 修 Bug（hotfix）

```bash
git checkout android/master
git pull origin android/master
git checkout -b hotfix/<简短英文描述>

# 开发 + 自测
cd android && ./gradlew :app:testDebugUnitTest :app:assembleDev

# 1) 先合到 android/develop 验证
git checkout android/develop
git pull origin android/develop
git merge --no-ff hotfix/<描述>
git push origin android/develop

# 2) android/develop 上验证没问题后，再合回 android/master
git checkout android/master
git merge --no-ff hotfix/<描述>
git push origin android/master
```

### 2.2 做新功能（feature）

```bash
git checkout android/develop
git pull origin android/develop
git checkout -b feature/<简短英文描述>
# 开发 → 合并回 android/develop → 验证稳定后再由 android/develop 合入 android/master
```

### 2.3 合并硬性要求

合并前必须全部通过，任何一项失败都不许合：

```bash
cd android && ./gradlew :app:testDebugUnitTest :app:assembleDev
```

- 单元测试：`0 failures`
- 编译：`BUILD SUCCESSFUL`
- 涉及解析规则（`PayParser` / `CategoryRules`）的改动，**必须补回归用例**，不允许只改实现

### 2.4 提交信息

中文、动宾结构、说清「修了什么现象」，不要写 "update" / "fix bug"。

```
修复收入短信被当成支出：收支方向改为独立判定
新增确认倒计时可配置：设置页滑块 1–10 秒
```

---

## 3. 版本号与构建变体

### 3.1 变体

| 变体 | 命令 | applicationId | 版本名 | 用途 |
| --- | --- | --- | --- | --- |
| `dev` | `cd android && ./gradlew :app:assembleDev` | `com.qingji.app.dev` | `x.y.z-DEV` | 日常开发自测，**可与稳定版共存** |
| `debug` | `cd android && ./gradlew :app:assembleDebug` | `com.qingji.app` | `x.y.z` | 调试稳定版 |
| `release` | `cd android && ./gradlew :app:assembleRelease` | `com.qingji.app` | `x.y.z` | 发版 |

- `dev` 与稳定版是**两个独立应用**，桌面图标分别叫「轻记 DEV」和「轻记」，账本数据互不影响。
- 想在不碰真实账本的前提下试新功能，一律装 `dev` 版。
- `dev` 版的数据库是空的，这是设计如此：稳定版数据不会被开发过程污染。

### 3.2 版本号

- 稳定版：语义化版本 `主.次.修`，同时 `versionCode` 递增（每次发版 +1）
- dev 版：由 `versionNameSuffix` 自动加 `-DEV`，不用手动改
- 版本号在 `android/app/build.gradle.kts` 的 `defaultConfig` 里统一维护
- 升级版本时同步更新 `update/WhatsNew.kt` 中的版本名和中文说明，供升级后首次打开和「设置 → 关于 → 本次更新」离线展示。

---

## 4. 签名（两台电脑开发的关键）

**签名文件放在 `android/app/local.keystore`，被 `.gitignore` 忽略、从不跟踪。密码也不入库。** 两台电脑各自持有同一份文件与同一个密码，靠 OneDrive 做一次性搬运。

| 项 | 值 |
| --- | --- |
| 文件 | `android/app/local.keystore`（在仓库目录内，但被忽略，`git ls-files` 里不应出现） |
| 别名 | `qingji` |
| 密码来源 | `local.properties` 的 `qingji.storePassword`，或环境变量 `QINGJI_STORE_PASSWORD` |
| 算法 | RSA 2048，有效期 30 年 |
| SHA-1 指纹 | `BF:99:54:06:E5:92:67:6F:BD:75:6F:84:0E:5B:E8:A9:AC:6A:B4:13` |
| SHA-256 指纹 | `2D:8E:2C:BC:9F:8C:84:08:7D:F5:B0:58:1D:A1:1E:29:18:E5:EE:B8:05:26:20:AA:80:D8:65:CD:22:7B:73:7A` |

构建前核对签名是不是同一份：

```bash
keytool -list -v -keystore android/app/local.keystore -alias qingji | grep SHA1
```

指纹与上表不一致说明文件被换过，**不要继续构建发版**，否则又要卸载重装。

规则：

1. **绝对不要在各自电脑上重新生成 keystore。** 签名不同的包无法覆盖安装，只能卸载重装，等于丢数据。
2. 新机器接入：从 OneDrive（`临时传输/local.keystore`）把文件拷到 `android/app/local.keystore`，再在 `local.properties` 补一行 `qingji.storePassword=<密码>`。之后**不再依赖 OneDrive**，构建走相对路径 `file("local.keystore")`。
3. OneDrive 只承担「一次性搬运 + 异地备份」两个角色，不参与日常构建。别把它设成密钥的唯一副本，网盘不可用时你会连包都打不出来。
4. **永远不要 `git add -f android/app/local.keystore`。** 一旦误提交，历史里的私钥就删不干净了，只能换密钥重装。提交前用 `git ls-files | grep keystore` 确认输出为空。
5. 若哪天发现 `git check-ignore android/app/local.keystore` 没有输出，说明 `.gitignore` 里的 `*.keystore` 被改坏了，先修规则再动代码。
6. 换电脑 / 重装系统后，先确认指纹与上表一致，再开始构建。
7. 密码只存在于 `local.properties` 与环境变量里。它已被 `.gitignore` 忽略，任何人都不该把它贴进聊天记录、issue 或提交信息。
8. 若签名文件丢失，只能生成新密钥并卸载重装一次（历史账目会丢）。**OneDrive 里那份是最后一道保险，别删。**

无可用签名时 `release` 会回退到 debug 签名，仅作应急，**不要用它发版**。

> 历史提醒：v1.1.0 及之前的版本使用过一份指纹为 `8C:69:20:44...5E:89` 的旧密钥，该密钥连同密码曾进入公开仓库，已作废。用旧密钥签的包不能再用于发布；已安装旧版的设备需要卸载后重装新签名版本。

---

## 5. 不入库的文件

| 文件 | 原因 |
| --- | --- |
| `local.properties`（在 `android/` 下） | 各机器的 Android SDK 路径不同，且存放签名密码 |
| `build/`、`.gradle/`、`.idea/` | 构建产物与 IDE 缓存 |
| `*.apk`、`*.aab` | 产物 |
| `android/app/local.keystore`、`*.jks` | 签名私钥，泄露即可伪造发版，绝不入库 |
| `.config`（仓库根目录） | 本地临时放 API Key 用，已加进 `.gitignore`；正式 key 只存在手机上 |

---

## 6. 代码约定

- Kotlin + Compose，包结构：`data`（Room/仓库/偏好）、`parse`（本地解析引擎）、`recognize`（截图 → 视觉模型识别）、`ai`（只读查账、模型对话、语音转写）、`service`（无障碍/通知/悬浮球/截屏）、`ui`（界面，助手在 `ui/chat`）
- 解析引擎的原则是**宁可放弃也不猜**：语境不成立时返回 `null`，让用户手动记，不允许硬凑一笔错账
- 悬浮球优先用无障碍截取单张截图并交给视觉模型（`service/ScreenCapture`），也支持无障碍读文字。用户可把系统截图分享到轻记或从相册选图，两者共用 `ScreenshotIntake`，无需无障碍。轻记不发起屏幕共享或录屏
- 轻记取得截图后只在内存里处理：取帧 → 压成 JPEG → 发给你自己配的模型服务商 → 解析 → 立刻丢弃。**不要落盘、不要写相册**，也不要在识别完再删文件
- 发出去的图统一**长边 1600、JPEG 82**：悬浮球 `ScreenCapture.grab` 和相册、系统分享 `ScreenshotIntake.shrink` 统一调用 `recognize/ScreenshotJpeg.encode`。相册那条别用 `inSampleSize` 按 2 的幂砍到 1600 以下——1220×2712 会被砍成 610×1356，金额和时间这些小字糊掉，模型就开始漏字段
- 模型清单与提示词只有一份（`recognize/VisionModel`、`recognize/VisionPrompt`），与 iOS 端保持一致；改分类口径要同时改 `CategoryRules`
- 自定义供应商（`recognize/VisionModel` 的 `CustomProvider`）只允许 OpenAI 兼容接口：请求体只发 `model` / `max_tokens` / `messages` / `tools` / `tool_choice`，**不许塞任何厂商私有参数**（`enable_thinking`、`thinking`、`reasoning_effort` 这类字段名各家不统一，中转网关对多余字段直接 400），也一律非流式。思考由服务端自己决定，客户端只负责把 token 上限和超时给够
- 用户自己填的 Key 按供应商存（`key_<supplierKey>`）。自定义供应商的标识是 `custom:<id>`，与内置模型 id 不会撞；删供应商时那条 Key 一起清掉
- 视觉模型的返回值必须过 `VisionMapping` 校验：字段多了少了、分类不在表里、金额为 0，一律当识别失败，不许兜底猜
- 红包、优惠券、立减这类**没有实际走账**的抵扣，由模型分别填 `amount_cents`（页面总额）和 `deduct_cents`（抵扣合计），客户端做减法。别指望模型自己判断「这个数是不是已经扣过了」；净额 ≤ 0 或抵扣出现在收入、转账上，整笔作废
- **查重只有一套口径**（`data/Dedup`）：方向 + 金额 + 归一后的商户相同，两笔都有确切交易时间就比到秒；手动补记、改选账单日或截图只有日期时按账单所在的本地自然日提醒，包含没有指纹的旧账。**不要用「记录时刻」冒充交易时间**；识别不到交易日期时才退化成滚动 30 分钟窗口
- 撞上重复不许直接插库，也不许直接丢掉：弹提示让用户选「跳过」还是「仍然记一笔」。**用户不表态就按不记录处理**（倒计时走完即跳过），落库一律走 `Repo.add(tx, allowDuplicate)`
- 悬浮球和相册两条路的重复提示共用 `ConfirmCard.DuplicateBody`，别各写一份，改文案要两边一起变
- 新增可配置项：默认值放 `Prefs`，界面写回后立即生效，不要求重启
- 界面文案用中文、口语化；金额一律走 `Fmt.money`，不要手工拼 `¥`
- 账本助手用有时间边界的只读查询，金额在本机按分计算。仅在用户明确确认时，由客户端给选中的支出保存标签，模型工具不能写入。只有用户主动勾选才应用到同名商户历史和未来支出。取消商户规则时保留手动标签。数据库变更须提供保留旧账单的迁移。不要向模型传原始流水，语音转写只回填输入框，录音不落盘。对话模型与截图模型的选择独立，语音单独选择百炼模型。
