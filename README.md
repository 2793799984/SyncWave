<div align="center">

# SyncWave

**局域网跨设备同步听歌 · Android / iOS / Windows 组队播放器**

<p>
  <a href="https://github.com/2793799984/SyncWave/releases/latest">
    <img src="https://img.shields.io/badge/Android-10%2B%20(.apk)-6DB33F?style=flat-square&logo=android&logoColor=white" alt="Android 10+ (.apk)" />
  </a>
  <a href="https://github.com/2793799984/SyncWave/releases/latest">
    <img src="https://img.shields.io/badge/iOS-Safari%20%2F%2016%2B%20(.ipa)-0098E6?style=flat-square&logo=apple&logoColor=white" alt="iOS Safari / 16+ (.ipa)" />
  </a>
  <a href="https://github.com/2793799984/SyncWave/releases/latest">
    <img src="https://img.shields.io/badge/Windows-10%2F11%20x64%20(.exe)-0078D4?style=flat-square" alt="Windows 10/11 x64 (.exe)" />
  </a>
</p>
<p>
  <a href="https://github.com/2793799984/SyncWave/releases/latest">
    <img src="https://img.shields.io/github/v/release/2793799984/SyncWave?style=flat-square&label=Release&color=7C3AED" alt="Latest Release" />
  </a>
  <img src="https://img.shields.io/badge/Sync-LAN%20HTTP%20%C2%B7%20WS%20%C2%B7%20UDP-3B5998?style=flat-square" alt="LAN HTTP WS UDP" />
  <a href="ui/README.md">
    <img src="https://img.shields.io/badge/UI-React%20%2B%20shadcn%2Fui-475569?style=flat-square" alt="React + shadcn/ui" />
  </a>
  <a href="https://github.com/2793799984/SyncWave/actions/workflows/ios-ipa.yml">
    <img src="https://img.shields.io/github/actions/workflow/status/2793799984/SyncWave/ios-ipa.yml?style=flat-square&label=iOS%20IPA&logo=githubactions&logoColor=white" alt="Build iOS IPA" />
  </a>
</p>

</div>

在同一个 Wi-Fi 局域网下组队同步听歌。Android 手机（如一加等）可独立建房，iPhone 通过 Safari 扫码即听，Windows 电脑同样支持建房或加入房间。全程中文界面，涵盖播放控制、多源点歌、同步音量、自动对时与声学校准。

## 核心特性

- **跨平台局域网同步**：支持 Android、Windows 独立建房，iPhone（Safari 或原生 iOS 工程）与各端浏览器扫码加入，无需公网服务器。
- **多音源支持**：本地音频文件、公开音频直链、DLNA 投放、主流音乐 App 分享点歌，以及建房端在线音乐（含汽水音乐抖音扫码登录与本机加密凭据恢复）。
- **精准对时与校准**：默认开启「自动调节出声时间」，支持 Windows / Android 建房端短时麦克风声学校准与手动微调；实时转播支持原生 UDP 低延迟接收。
- **现代房间界面与轻量分流**：Windows 浏览器与 Android WebView 采用基于 React + Tailwind CSS + shadcn/ui (Radix Rhea) 的现代仪表盘，支持 6 种配色预设与自定义调色板、背景染色、字体/字号调节、专注模式、实时网络测量图表及歌单/网络 CSV 导出；iOS 保留轻量原生网页布局，详见 [ui/README.md](ui/README.md)。
- **签名自动更新**：Windows 与 Android 支持校验 RSA 签名与 SHA-256 的 GitHub Release 自动更新。

---

## 快速上手（两部手机直接听）

1. 在 Android 手机安装 `SyncWave-Android.apk`，打开后点击右上角「邀请设备」。请连接可信的家庭 Wi-Fi，避免访客网络和 AP/设备隔离。
2. 用 iPhone 相机扫码，在 Safari 中点击「加入并开启声音」。若不便扫码，可打开邀请页显示的地址并输入六位房间码。
3. 确认两台设备均在线后，先调低两台设备的系统音量，点击播放试听内置《潮汐序曲》，再体验「同步音量」。两台手机可完全独立运行，无需电脑开机。
4. 点击「添加歌曲」选择本地音频，或点击「分享点歌」粘贴音乐 App 分享文案。下滑浏览长队列时，迷你播放器可直接暂停、点歌和调校，点击歌名即可返回封面。

---

## 选歌与音源方式

| 方式 | 操作说明 | 适用情况与限制 |
| --- | --- | --- |
| **添加歌曲 / 音频直链** | 在任意设备选择本地文件，或输入可下载的公开音频地址 | **优先推荐**。各端预先解码再定时起播，同步精度最高；支持格式取决于各端解码器 |
| **DLNA 投放** | 建房端「音源」开启投放，同网手机用兼容 App 选择 SyncWave，再返回 Safari | 需普通可读取的音频流；专用 QPlay、AirPlay 和加密流不通用 |
| **分享点歌** | 从网易云音乐、QQ 音乐或汽水音乐复制分享链接，回网页粘贴发送；Android 建房端收到后开启「实时转播」并点击「打开原 App」播放 | 分享页用于传递点歌请求，原 App 必须允许系统音频采集；转播接收端会有额外缓冲延迟 |
| **建房端在线音乐（实验）** | 在建房端「音源」进入在线音乐，粘贴公开链接或浏览歌单 | 仅建房设备可操作，接口与账号权限可能随平台变化。汽水音乐支持抖音 App 扫码确认 PC 端登录，登录后自动加载个人与收藏歌单；Windows/Android 会在建房设备本机加密保存登录凭据，重启、重建房间或覆盖更新后自动恢复（授权失效需重新扫码）。仅平台返回可直接播放的完整音频时播放整曲，否则尝试公开试听 |

> **提示**：Android 收到网易云或汽水点歌后，也可先尝试「解析点歌」再从列表选曲。Safari 无法直接转播其他 iPhone App 的系统声音；网页播放请保持前台，来电、锁屏或切换蓝牙后可能需要返回页面恢复发声。请仅共享自己有权使用的内容。参考：[Apple 录制说明](https://support.apple.com/zh-cn/102653) · [Android 音频采集政策](https://developer.android.com/media/platform/av-capture)

---

## 调音、对时与实时转播

- **同步音量与本机比例**：同步音量调节房间内各播放器的增益。不同设备的系统音量和扬声器响度存在差异，可在「调校本机」微调本机音量比例。Android 实时转播支持单独授权控制建房手机的系统媒体音量和当前播放器按键，请仅向可信成员开放。
- **自动调节出声时间**：在「调校本机」中默认开启。同步播放期间，本机会持续估算输出延迟，通过微调播放速度或重新对齐进度保持同步，无需麦克风；关闭后仍会在起播和跳转时对齐。开关状态与手动微调值分别保存在本机浏览器中。
- **声学校准（Windows / Android 建房端）**：
  - 电脑建房时，先让手机扫码加入，两端开启外放并保持页面在前台。将手机置于电脑麦克风附近，在电脑播放器「调校本机」点击「声学校准」，随后在 SyncWave 窗口确认。
  - 校准期间音乐会暂停，每台手机与建房端交替发声约 4 秒，完成后点击播放即可。更换音箱、蓝牙设备或耳机后建议重新校准。
  - 建房端仅在用户确认后短时使用麦克风，录音数据仅在本机内存中分析，不落盘、不上传。
- **手动微调校准音**：无麦克风时，在「调校本机」点击「播放校准音」，只调节其中一台设备的「出声时间微调」——本机先响调正值，后响调负值。
- **排障建议**：网络往返（RTT）、进度偏差与硬件音频延迟是不同指标；真实扬声器时差需实测，建议先使用内置扬声器。若出现回声，请先用本地歌曲排查；实时转播卡顿可适当增大接收端缓冲。转播仅采集允许录制的媒体音频，不上传屏幕画面。
- **Windows 端与防火墙**：Windows 解压后直接运行 `SyncWave.exe`，房间窗口可最小化，默认浏览器自动打开播放器；邀请页同时提供同版本 Android APK 下载。Windows 防火墙仅放行受信任的专用网络。
- **原生 UDP 接收**：用于实时转播的低延迟接收。可在 Android「音源」底部、Windows 房间窗口或 iOS 原生工程接收页填写建房地址和房间码（或粘贴完整邀请链接）。请勿在同一设备同时启用网页播放与原生 UDP 接收。iOS 原生工程需自行签名安装，网页加入则无需安装。

## 界面与个性化设置

- **桌面端与 Android WebView**：采用基于 shadcn/ui（Radix Rhea）的现代化房间仪表盘，宽屏下四卡片分栏展示，小屏自动切换为选项卡视图；侧栏支持专注播放、全屏、歌单文本导出与网络测量 CSV 导出。
- **外观定制**：在「设置」中可切换浅色/深色/跟随系统、选择六种主题配色或自定义 HSL/HEX 配色与背景染色强度、切换内置或本机字体、调整字号（85%–125%）、加粗文字及减少动画。偏好按房间服务地址保存在本机浏览器 `localStorage` 中，重置外观不影响音频调校。
- **iOS 分流**：iOS 设备自动使用轻量化原生网页界面（`web/index.html` 与 `web/style.css`），不加载 React、仪表盘组件与内置字体包。更多前端架构细节见 [ui/README.md](ui/README.md)。

## 隐私与容量限制

- **仅限可信局域网**：HTTP、WebSocket 与音频流传输未加密，请勿向公网转发端口或公开房间二维码。房间成员可控制播放、添加并获取队列音频。
- **队列与文件上限**：单文件上限 64 MiB，单个房间总计上限 256 MiB、最多 40 首曲目；超长音频同时受终端解码内存限制。结束房间时自动清理临时队列。
- **第三方平台账号**：在线音乐功能会按需连接第三方平台。断开平台可清除本机该平台的加密登录状态，外部服务端的授权绑定需在对应平台另行解除。

---

## 从源码运行与构建

### 环境要求

- **基础环境**：Node.js 20+、JDK 21（配置 `JAVA_HOME`）、`curl`。首次构建会自动下载并校验 SHA-256 的 Maven 依赖。
- **Android 构建**：Android 10+（minSdk 29）、Android SDK Platform 36、Build Tools 36.0.0（配置 `ANDROID_HOME`）。
- **Windows 打包**：Windows x64 环境，使用包含 `jpackage` 的 x64 JDK。
- **iOS 原生工程**：macOS + Xcode + XcodeGen（支持 iOS 16+）。

### 本地开发与启动

```sh
npm ci
npm run build
npm start
```

仅需本机无头测试时可运行：

```sh
npm start -- --headless --local --port=0
```

> **安全提示**：终端输出包含房主邀请凭证，切勿公开分享。

### 各平台打包

- **Android APK**：配置 `ANDROID_HOME` 后运行 `npm run android`，产物位于 `build/SyncWave-Android.apk`。默认本地签名存储在 `.local/`（覆盖更新需保留相同签名并妥善备份），也可通过环境变量 `SW_KEYSTORE`、`SW_KEY_ALIAS`、`SW_KEY_PASSWORD` 指定签名材料。
- **Windows 应用包**：运行 `npm run windows`，生成 `build/SyncWave-Windows-x64.zip`。先构建 Android APK 可自动将其一并打包至 Windows 邀请页供局域网扫码下载。
- **Windows 本地一键构建并更新**：可直接运行 `build-and-update.bat` 或 `.\build-and-update.ps1 [-TargetDir D:\SyncWave] [-SkipAndroid] [-Launch]`，自动完成构建并原子替换本地安装目录（失败自动回滚）。
- **iOS 原生工程**：在 macOS 进入 `ios/` 目录运行 `xcodegen generate`，用 Xcode 打开 `SyncWaveiOS.xcodeproj`，选择开发团队与可用 Bundle ID 后签名安装。仓库亦配置了 GitHub Actions（`.github/workflows/ios-ipa.yml`）在推送或发布时自动构建未签名的 `SyncWave-iOS.ipa`（需自行重签名后安装）。

---

## 自动更新与发布流程

### 自动更新机制

从 `1.1.0` 开始，Windows 与 Android 客户端默认在启动时检查 GitHub 最新正式版，运行期间每 12 小时复查一次。检查仅发起公开的发布清单请求，不携带房间密钥、歌单或音乐账号；无外网时仍可正常进行局域网播放。

- **Windows**：在主窗口切换「自动更新」或点击「检查更新」。下载完成后关闭窗口即在后台安装，也可点击「安装并退出」等待数秒后重启。请将程序解压到有写入权限的独立目录；覆盖安装会在应用目录下保留 `.syncwave-update-*/previous` 备份，遇文件占用时尝试自动回滚。更新缓存与安装日志位于用户主目录 `.syncwave/updates`。
- **Android**：在「使用帮助 → 版本与自动更新」中配置。下载完成后点击「安装更新」并按系统提示授权确认。安装会中断当前房间，可选择稍后再装。
- **Safari / 原生 iOS**：网页端在建房端升级后刷新或重新加入即可；原生 iOS 启动时检测新版 IPA，需使用重新签名后的安装包手动更新。

### 发布新版本

1. 更新 `package.json` 与 `package-lock.json` 版本号（例如 `npm version patch --no-git-tag-version`）。版本号须为三段数字，且次版本与修订号均小于 100。若同步发布原生 iOS，请一并更新 `ios/project.yml` 的版本与构建号。
2. 在签名用的 Windows 主机运行 `npm run release`。请离线妥善备份 Android 签名文件与更新私钥 `.local/update-signing.pem`，严禁提交至仓库。也可通过 `SW_UPDATE_KEY` 指定私钥（须与 `scripts/update-public.pem` 配对）。独立分支自行发布前需替换公钥与仓库地址。
3. 在 `2793799984/SyncWave` 创建标签为 `v版本号` 的 GitHub Release 草稿，从 `build/` 上传 `SyncWave-Android.apk`、`SyncWave-Windows-x64.zip` 和 `syncwave-update.json`（保持文件名不变）；如有对应 iOS 构建，可附带 IPA 或由工作流自动附加。全部文件就绪后发布为正式版（构建命令不会自动上传）。

> 客户端会严格校验清单的 RSA 签名、平台、版本号、文件大小与 SHA-256。更新包一经签名不得重新打包。`1.0.0` 旧版需先手动升级一次。

---

## 测试与验证

```sh
npm test
npm run build
npx playwright install chromium
npm run test:browser
node tests/dashboard.mjs
npm run test:load
```

- `npm test`：运行 Java 核心单元测试（房间、在线音乐凭据、更新校验）与 Node 对时/房间逻辑测试。
- `npm run test:browser`：使用 Playwright 验证音频节点信号、暂停、跳转、同步音量、断线恢复、长标题、迷你播放器及多屏宽适配。可在 Linux 安装 Playwright WebKit 后设置 `SW_BROWSERS=chromium,webkit`。
- `node tests/dashboard.mjs`：模拟在线音乐接口，验证新版仪表盘的登录反馈、批量添加、账号断开、主题配色、侧栏导出、字体加载与 iOS 分流。
- `npm run test:load`：房间并发与负载测试。
- 专项工具：`tests/dlna.mjs` 仅在隔离测试网络中运行；`tests/probe` 为 Android 模拟器专用音源，用于验证允许与禁止采集的差异。合成音、模拟器与浏览器测试无法替代实体设备的真实声学时差测试。

---

## 项目目录结构

```text
SyncWave/
├── core/                 # 核心房间服务、HTTP/WebSocket/UDP 同步协议、音频重采样、DLNA、在线音乐与更新校验
├── web/                  # 网页播放器核心逻辑、对时算法与 iOS 轻量原生页面
├── ui/                   # Windows 浏览器与 Android WebView 仪表盘（React + Tailwind + shadcn/ui Radix Rhea）
├── android/              # Android 原生壳、房间前台服务、原生 UDP 接收与凭据存储
├── desktop/              # Windows 桌面入口、原生 UDP 接收、扬声器/麦克风声学校准与自动更新脚本
├── ios/                  # iOS 16+ 原生 Swift 工程与 XcodeGen 配置
├── scripts/              # 跨平台构建、仪表盘打包、依赖校验与更新签名脚本
├── tests/                # Java 单元测试、Playwright 浏览器测试、仪表盘测试与负载测试
├── build-and-update.ps1  # Windows 本地一键构建并原子更新安装目录脚本（附 .bat 入口）
└── THIRD_PARTY.md        # 第三方组件与开源许可声明
```

## 第三方许可

项目所引用的第三方库与字体许可声明见 [THIRD_PARTY.md](THIRD_PARTY.md) 及 [ui/LICENSE.md](ui/LICENSE.md)。
