# SyncWave 房间界面

Windows 浏览器和 Android WebView 使用 [shadcn/ui](https://github.com/shadcn-ui/ui) 的 Radix Rhea 组件。iOS 保留 web/index.html 与 web/style.css 的原有布局，不加载 React、Rhea 或内置字体。

## 组件来源

- 「调校本机」在 tuning.tsx 里组合 Rhea Item、Switch、Badge、Slider 和 Button。自动调节跟随播放进度，声学校准由建房端独立发起。iOS 网页通过原生开关连接同一播放器设置。

- 侧栏「设置」使用 Rhea NativeSelect、Slider 和[官方 Switch](https://ui.shadcn.com/r/styles/radix-rhea/switch.json)。可切换主题、选择字体或输入本机字体名称、调整字号（85% 至 125%）、加粗文字和减少动画。偏好保存在当前浏览器的 localStorage 中，按房间服务地址区分。恢复默认外观不影响音频调校。
- 在「设置 → 主题配色」里可选六种预设，或点「自定义」拖动色相、饱和度和明度滑块，也可输入六位 HEX 色值。背景染色控制页面、卡片和侧栏的染色强度。主按钮保留自定义色，文字和图表会随明暗模式自动调整对比度。「重置配色」只恢复默认藤紫和无染色背景，保留明暗模式和字体设置。

- [官方 Rhea 注册表中的 Card](https://ui.shadcn.com/r/styles/radix-rhea/card.json) 与同目录的 Button、Item、Sidebar、Dialog、Slider 等组件保存在 components/ui 下，遵循本目录的 LICENSE.md。
- [dashboard-01](https://ui.shadcn.com/r/styles/radix-rhea/dashboard-01.json) 的侧栏和主区域布局在 dashboard.tsx 中绑定房间操作。
- [官方 Rhea Chart](https://ui.shadcn.com/r/styles/radix-rhea/chart.json) 使用 Recharts 3.8.0。按绘图区宽度显示最近 15 至 30 次真实测量，初次连接时逐步填充。界面单独保留最近 30 条记录，不影响对时算法。
- 宽度至少 850 像素且高度至少 680 像素时显示四张卡片，其余尺寸使用 Rhea Tabs。页面固定在视口内，超长列表在卡片内滚动。侧栏提供专注播放、全屏、歌单文本和网络 CSV 导出。
- 组件使用本地导入路径和 Lucide 图标。移动断点与项目的 850 像素布局一致。Slider 增加了无障碍标签。Sonner 随设置中的浅色、深色或系统主题切换。新手帮助使用[官方 Rhea Accordion](https://ui.shadcn.com/r/styles/radix-rhea/accordion.json)。
- theme.css 配置 Tailwind、主题、字体和 Radix 状态，layout.css 处理唱片封面和视口布局。Geist 和 Noto Sans SC 以 WOFF 子集随包分发，其他字符使用系统回退字体。两套字体授权见本目录中的许可文件。

## 构建和测试

在项目根目录安装依赖并运行 npm run build，随后运行 npm run test:browser 和 node tests/dashboard.mjs。后者模拟在线音乐接口，验证登录反馈、批量添加、断开账号、主题和帮助入口。scripts/dashboard.mjs 使用 esbuild 和 Tailwind 构建本地资源，打包时附加第三方许可。测试覆盖侧栏图标对齐、导出、视口适配、字体加载、网络测量、选项卡、滑块、双设备播放和 iOS 分流。
