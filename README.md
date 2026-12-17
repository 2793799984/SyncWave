# SyncWave

在同一个 Wi-Fi 下组队听歌。一加等 Android 手机可以独立建房，iPhone 用 Safari 加入，Windows 也可以建房或加入。播放器、点歌、音量和调校使用中文界面。
<img width="1365" height="855" alt="image" src="https://github.com/user-attachments/assets/122354a4-778a-4488-954a-f5acecfbb843" />


## 两部手机直接听

1. 在一加上安装 SyncWave-Android.apk，打开后点右上角「邀请设备」。连接可信的家庭 Wi-Fi，避免访客网络和设备隔离。
2. 用 iPhone 相机扫码，在 Safari 里点「加入并开启声音」。扫码不便时，打开邀请页列出的地址，输入六位房间码。
3. 确认两台设备均在线，先把两台系统音量调低，点播放试听《潮汐序曲》，再试「同步音量」。两台手机可以独立使用，电脑无需开机。
4. 点「添加歌曲」从文件中选择音频。点「分享点歌」可以发送音乐 App 的分享文案。下滑浏览长队列时，迷你播放器可暂停、点歌和调校，点歌名回到封面。

### 从 iPhone 上的音乐 App 选歌

| 方式 | 操作 | 适用情况 |
| --- | --- | --- |
| 添加歌曲 / 音频直链 | 在任意设备选文件或提供可下载的公开音频地址 | 各端预先解码再定时播放，优先推荐。格式取决于各端解码器 |
| DLNA | 建房端「音源」开启投放，已配对手机用兼容 App 选择 SyncWave，再回 Safari | 需要普通可读取的音频资源。专用 QPlay、AirPlay 和加密流不通用 |
| 分享点歌 | 从网易云音乐、QQ 音乐或汽水音乐复制链接，回 Safari 粘贴发送。一加收到后，开启「实时转播」，点「打开原 App」播放 | 分享页用于传递请求。原 App 必须允许采集。转播接收端会有额外延迟 |
| 建房端在线音乐（实验） | 「音源」进入在线音乐，尝试公开链接或歌单 | 仅建房设备可操作，平台接口及账号权限可能变化。汽水使用抖音 App 扫码确认 PC 端登录，登录后自动加载个人歌单，也可查看收藏歌单。凭据仅留在建房端内存，结束房间或断开后清除。仅当平台提供可直接播放的完整音频时才播放整曲，否则尝试公开试听 |

一加收到网易云或汽水点歌后，也可先试「解析点歌」，再从列表选曲。Safari 不能直接转播其他 iPhone App 的系统声音。网页请保持前台，来电、锁屏或切换蓝牙后可能要返回页面恢复声音。仅使用自己有权共享的内容。[Apple 录制说明](https://support.apple.com/zh-cn/102653) · [Android 音频采集政策](https://developer.android.com/media/platform/av-capture)

### 调音与转播

- 同步音量调节房间内各播放器的增益。系统音量和扬声器响度各不相同，可到「调校」调节本机音量比例。Android 实时转播允许单独授权控制建房手机系统媒体音量和当前播放器按键。请只授权可信成员。
- 「调校」中可播放校准音。本机先响调正值，后响调负值。自动声学校准需要建房手机同意短时麦克风采样，采样在本机分析。转播只请求允许采集的媒体声音，不上传屏幕画面。
- 网络往返、进度偏差和硬件延迟是不同指标。真实扬声器时差需实测，建议先用内置扬声器。发现回声先试本地歌曲，转播卡顿可增大接收端缓冲。
- Windows 程序解压后运行 SyncWave.exe，房间窗口可最小化。默认浏览器打开播放器，邀请页也能提供同包安卓版下载。防火墙仅放行受信任的专用网络。
- 原生 UDP 接收用于实时转播。在 Android「音源」底部、Windows 房间窗口或 iOS 工程的接收页填写建房地址和房间码，或粘贴完整邀请链接。避免在同一设备同时启用网页和原生接收。iOS 原生工程需自行签名安装，网页加入无需安装。

### 隐私和容量

仅在可信局域网使用。HTTP、WebSocket 与音频传输未加密，请勿向公网转发端口或公开二维码。成员能控制播放、添加和获取队列音频。单文件上限 64 MiB，房间总计 256 MiB、40 首，长音频还受设备解码内存限制。结束房间时清理临时队列。在线功能会连接第三方平台，按需使用。断开平台可清除本房间登录状态，外部服务的绑定需另行解除。

## 从源码运行

安装 Node.js 20+、JDK 21 和 curl，设置 JAVA_HOME。首次构建会下载校验过 SHA-256 的 Maven 依赖。

```sh
npm ci
npm run build
npm start
```

只在本机测试可运行 `npm start -- --headless --local --port=0`。终端输出包含房主邀请凭证，切勿公开。

- Android 10+，使用 Android SDK Platform 36、Build Tools 36.0.0，设置 ANDROID_HOME 后运行 `npm run android`。输出 build/SyncWave-Android.apk。默认签名存放于 .local，更新安装要保留相同签名并妥善备份。也可设置 SW_KEYSTORE、SW_KEY_ALIAS 和 SW_KEY_PASSWORD。
- Windows x64，使用带 jpackage 的 x64 JDK 在 Windows 运行 `npm run windows`，生成 build/SyncWave-Windows-x64.zip。先构建 Android 可一并打包 APK。
- 原生 iOS 16+，在 macOS 进入 ios 运行 `xcodegen generate`，用 Xcode 打开 SyncWaveiOS.xcodeproj，选择开发团队及可用的 Bundle ID 后安装。未签名的 IPA 无法直接安装。

### 自动更新

从 1.1.0 开始，Windows 和 Android 默认启动时检查 GitHub 正式版，运行期间每 12 小时再次检查。检查只发送普通的发布文件请求，不附带房间密钥、歌单或音乐账号。没有网络时仍可使用局域网播放。

- Windows 在主窗口切换「自动更新」或点「检查更新」。下载完成后，关闭窗口会在后台安装，也可以点「安装并退出」。等几秒再启动。请解压到有写入权限的独立目录。替换时保留应用目录下的 `.syncwave-update-*/previous` 备份，文件被占用时会尝试回滚。更新缓存和安装日志位于用户主目录下的 `.syncwave/updates`。
- Android 在「使用帮助 → 版本与自动更新」设置。下载完成后点「安装更新」，按系统提示授权并确认。更新会中断房间，可选择稍后再装。
- Safari 等浏览器在建房端升级后重新加入或刷新页面。原生 iOS 在启动时检查是否有新版 IPA，需使用签名后的安装包更新。

### 发布新版本

1. 修改 package.json 与 package-lock.json 的版本，例如运行 `npm version patch --no-git-tag-version`。版本采用三段数字，次版本和修订号各小于 100。若一并发布原生 iOS，同步更新 ios/project.yml 的版本和构建号。
2. 在签名用的 Windows 主机上运行 `npm run release`。妥善离线备份原 Android 签名材料和更新私钥 `.local/update-signing.pem`，不要上传。更新私钥也可由 SW_UPDATE_KEY 指定，必须匹配 scripts/update-public.pem。独立分支自行发布时要在首次分发前替换公钥及仓库地址。
3. 在 2793799984/SyncWave 创建标签为 `v版本号` 的 GitHub Release 草稿。从 build 同时上传 SyncWave-Android.apk、SyncWave-Windows-x64.zip 和 syncwave-update.json，文件名保持不变。有对应的 iOS 构建时可附上 IPA。全部就绪后发布为最新正式版。构建命令不会自动上传。

客户端校验清单的 RSA 签名、平台、版本、文件大小和 SHA-256。更新包一经签名不得重新打包。旧版 1.0.0 需要先手动升级一次。

### 验证

```sh
npm test
npm run build
npx playwright install chromium
npm run test:browser
npm run test:load
```

浏览器测试会检查音频节点信号、暂停、跳转、同步音量、断线恢复、长标题、迷你播放器和多种屏幕宽度。可在 Linux 安装 Playwright WebKit 后设置 SW_BROWSERS=chromium,webkit。tests/dlna.mjs 仅在隔离测试网络中运行。tests/probe 为 Android 模拟器专用音源，验证允许与禁止采集的差异。合成音、模拟器及浏览器测试不能证明两台实体手机的声学误差。

核心房间、网络协议和音频处理在 core，网页播放器在 web，平台入口在 android、desktop 和 ios。第三方许可见 [THIRD_PARTY.md](THIRD_PARTY.md)。
