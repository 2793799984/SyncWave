package syncwave;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

public final class Windows {
    private static final Color BG = new Color(13, 13, 13), TEXT = new Color(248, 248, 250);
    private static final Color ACCENT = new Color(245, 245, 245), DIM = new Color(175, 175, 175);
    private static WindowsReceiver activeReceiver;
    private static final Preferences settings = Preferences.userNodeForPackage(Windows.class);
    private static final Updates updates = new Updates(new File(System.getProperty("user.home"),".syncwave/updates"),false);
    private static boolean installOnExit;

    public static void main(String[] args) throws Exception {
        boolean headless = Arrays.asList(args).contains("--headless");
        boolean local = Arrays.asList(args).contains("--local");
        int port = 8765;
        for (String arg : args) if (arg.startsWith("--port=")) port = Integer.parseInt(arg.substring(7));
        SyncServer.Platform platform = new SyncServer.Platform() {
            public MusicStore musicStore() {
                if (File.separatorChar=='/' || Arrays.asList(args).contains("--temporary-music")) return null;
                return new WindowsMusicStore(new File(System.getProperty("user.home"),".syncwave/music"));
            }
            public boolean android() { return false; }
            public InputStream asset(String path) { return Windows.class.getResourceAsStream("/web/" + path); }
            public File installer() {
                try {
                    File jar = new File(Windows.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                    File apk = new File(jar.getParentFile(),"SyncWave-Android.apk");
                    return apk.isFile() && apk.length() < Track.MAX_SIZE ? apk : null;
                } catch (Exception ignored) { return null; }
            }
        };
        File cache = Files.createTempDirectory("syncwave-").toFile();
        SyncServer server;
        try {
            try { server = new SyncServer(platform, cache, port, local); }
            catch (BindException busy) { server = new SyncServer(platform, cache, 0, local); }
        } catch (Exception e) {
            if (!headless) JOptionPane.showMessageDialog(null, "无法启动房间。请检查网络或端口。\n" + e.getMessage(), "SyncWave", JOptionPane.ERROR_MESSAGE);
            throw e;
        }
        SyncServer room = server;
        if (!headless) room.defaultAdmin(settings.getBoolean("defaultAdmin", false));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { room.close(); cache.delete(); }));
        if (headless) {
            System.out.println("LISTEN " + room.url());
            System.out.flush();
            new CountDownLatch(1).await();
        } else SwingUtilities.invokeLater(() -> show(room));
    }

    private static JLabel label(String text, int size, Color color, boolean bold) {
        JLabel l = new JLabel(text);
        l.setFont(new Font("Microsoft YaHei UI", bold ? Font.BOLD : Font.PLAIN, size));
        l.setForeground(color);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private static void open(SyncServer room) {
        try { Desktop.getDesktop().browse(URI.create(room.url())); }
        catch (Exception ignored) {
            JOptionPane.showMessageDialog(null, "请在这台电脑的浏览器中打开\n" + room.url(), "打开播放器", JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private static final Color CARD = new Color(24,24,24), GREEN = new Color(119,223,183);
    private static JDialog receiver;

    private static JPanel stack(boolean card) {
        JPanel panel = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (!card) return;
                Graphics2D pen = (Graphics2D) g.create();
                pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                pen.setColor(CARD);
                pen.fillRoundRect(0,0,getWidth(),getHeight(),12,12);
                pen.setColor(new Color(255,255,255,20));
                pen.drawRoundRect(0,0,getWidth()-1,getHeight()-1,12,12);
                pen.dispose();
            }
        };
        panel.setOpaque(!card);
        panel.setBackground(BG);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setLayout(new BoxLayout(panel,BoxLayout.Y_AXIS));
        int pad = card ? 20 : 24;
        panel.setBorder(new EmptyBorder(pad,pad,pad,pad));
        return panel;
    }

    private static JButton action(String caption, boolean primary) {
        JButton b = new JButton(caption) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D pen = (Graphics2D)g.create();
                pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color bg = getBackground();
                pen.setColor(!isEnabled() || getModel().isPressed() ? bg.darker() : getModel().isRollover() ? bg.brighter() : bg);
                pen.fillRoundRect(0,0,getWidth(),getHeight(),10,10);
                if (isFocusOwner()) {
                    pen.setColor(Color.WHITE);
                    pen.drawRoundRect(2,2,getWidth()-5,getHeight()-5,8,8);
                }
                pen.dispose();
                super.paintComponent(g);
            }
        };
        b.setContentAreaFilled(false);
        b.setOpaque(false);
        b.setFocusPainted(false);
        b.setRolloverEnabled(true);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setFont(new Font("Microsoft YaHei UI",Font.BOLD,14));
        b.setBackground(primary ? ACCENT : new Color(44,44,44));
        b.setForeground(primary ? BG : TEXT);
        b.setBorder(new EmptyBorder(11,17,11,17));
        b.setMaximumSize(new Dimension(2000,46));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        return b;
    }

    private static JPanel row(JComponent left, JComponent right) {
        JPanel r = new JPanel(new BorderLayout(12,0));
        r.setOpaque(false);
        r.setAlignmentX(Component.LEFT_ALIGNMENT);
        r.add(left,BorderLayout.CENTER);
        r.add(right,BorderLayout.EAST);
        return r;
    }

    private static void gap(JPanel panel,int n) { panel.add(Box.createVerticalStrut(n)); }

    static JPanel roomPanel(SyncServer room, JFrame frame) {
        JPanel p = stack(false);
        JLabel brand = label("SyncWave",23,TEXT,true);
        brand.setFont(new Font(Font.MONOSPACED,Font.BOLD,23));
        URL icon = Windows.class.getResource("/web/icon.png");
        if (icon != null) {
            brand.setIcon(new ImageIcon(new ImageIcon(icon).getImage().getScaledInstance(36,36,Image.SCALE_SMOOTH)));
            brand.setIconTextGap(10);
        }
        JLabel online = label("",13,GREEN,true);
        p.add(row(brand,online));
        gap(p,22);
        JPanel details = stack(true);
        details.add(label("手机加入房间",17,TEXT,true));
        gap(details,6);
        details.add(label("连接同一 Wi-Fi，扫码或在浏览器输入下方地址。",13,DIM,false));
        gap(details,18);
        JLabel address = label("",16,TEXT,false);
        JButton copy = action("复制地址",false);
        copy.addActionListener(e -> {
            try {
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                    new java.awt.datatransfer.StringSelection(address.getText()),null);
                copy.setText("已复制");
            } catch (IllegalStateException busy) { copy.setText("请重试"); }
            Timer reset = new Timer(1600,event -> copy.setText("复制地址"));
            reset.setRepeats(false);
            reset.start();
        });
        details.add(row(address,copy));
        gap(details,12);
        JLabel code = label(room.pin(),25,ACCENT,true);
        code.setFont(new Font(Font.MONOSPACED,Font.BOLD,25));
        details.add(row(label("六位房间码",14,TEXT,false),code));
        Runnable refresh = () -> {
            java.util.List<String> urls = room.urls();
            online.setText(urls.isEmpty() ? "本机模式" : "●   房间已开启");
            online.setForeground(urls.isEmpty() ? DIM : GREEN);
            address.setText(urls.isEmpty() ? "请先连接局域网" : urls.get(0));
            copy.setEnabled(!urls.isEmpty());
        };
        refresh.run();
        Timer timer = new Timer(4000,e -> refresh.run());
        p.addHierarchyListener(e -> { if (p.isShowing()) timer.start(); else timer.stop(); });
        p.add(details);
        gap(p,18);
        JButton b = action("打开播放器与邀请二维码",true);
        b.addActionListener(e -> open(room));
        p.add(b);
        gap(p,10);
        JButton rx = action("加入手机房间  ·  UDP 接收",false);
        rx.addActionListener(e -> openReceiverWindow(frame));
        p.add(rx);
        gap(p,12);
        JCheckBox grantAdmin = new JCheckBox("新设备默认授予房主权限（可点歌、控播放）", settings.getBoolean("defaultAdmin", false));
        grantAdmin.setOpaque(false);
        grantAdmin.setForeground(TEXT);
        grantAdmin.setFont(new Font("Microsoft YaHei UI",Font.PLAIN,13));
        grantAdmin.setAlignmentX(Component.LEFT_ALIGNMENT);
        grantAdmin.addActionListener(e -> {
            boolean enabled = grantAdmin.isSelected();
            settings.putBoolean("defaultAdmin", enabled);
            room.defaultAdmin(enabled);
        });
        p.add(grantAdmin);
        gap(p,10);
        JCheckBox auto = new JCheckBox("自动更新",settings.getBoolean("autoUpdate",true));
        auto.setOpaque(false);
        auto.setForeground(TEXT);
        auto.setFont(new Font("Microsoft YaHei UI",Font.PLAIN,13));
        JButton check = action("检查更新",false);
        JLabel status = label(updates.status,12,DIM,false);
        Runnable scan = () -> {
            check.setEnabled(false);
            updates.check(msg -> SwingUtilities.invokeLater(()->status.setText(msg)), () -> SwingUtilities.invokeLater(()->{
                check.setEnabled(true);
                installOnExit=updates.ready()!=null && auto.isSelected();
                status.setText(updates.status+(installOnExit?"，退出时安装":""));
                check.setText(updates.ready()==null?"检查更新":"安装并退出");
            }));
        };
        check.addActionListener(e -> {
            if (updates.ready()==null) scan.run();
            else {
                installOnExit=true;
                frame.dispatchEvent(new WindowEvent(frame,WindowEvent.WINDOW_CLOSING));
            }
        });
        auto.addActionListener(e -> {
            settings.putBoolean("autoUpdate",auto.isSelected());
            if (auto.isSelected()) scan.run();
            else { installOnExit=false; status.setText(updates.status); }
        });
        p.add(row(auto,check));
        gap(p,5);
        p.add(status);
        if (System.getProperty("jpackage.app-path")!=null && frame!=null) {
            Timer periodic = new Timer(12*60*60*1000,e -> { if (auto.isSelected()) scan.run(); });
            periodic.start();
            if (auto.isSelected()) scan.run();
        } else {
            auto.setEnabled(false);
            check.setEnabled(false);
            status.setText("开发版 "+Updates.VERSION+" · 请使用 Windows 安装包更新");
        }
        gap(p,17);
        p.add(label("最小化可保持房间运行，关闭窗口会结束房间。",12,DIM,false));
        return p;
    }

    static Process launchUpdate(Path root,Path archive,String hash,long pid) throws IOException {
        String script;
        try (InputStream input=Windows.class.getResourceAsStream("/update.ps1")) {
            script=new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        Path shell=Paths.get(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe");
        ProcessBuilder builder=new ProcessBuilder(shell.toString(),"-NoProfile","-NonInteractive",
            "-InputFormat","None","-Command",script);
        builder.directory(archive.getParent().toFile());
        builder.environment().put("SW_APP_ROOT",root.toString());
        builder.environment().put("SW_ARCHIVE",archive.toString());
        builder.environment().put("SW_ARCHIVE_HASH",hash);
        builder.environment().put("SW_PARENT_PID",Long.toString(pid));
        builder.redirectInput(ProcessBuilder.Redirect.from(
            new File(System.getProperty("os.name").startsWith("Windows") ? "NUL" : "/dev/null")));
        builder.redirectErrorStream(true).redirectOutput(archive.resolveSibling("install.log").toFile());
        return builder.start();
    }

    private static void show(SyncServer room) {
        JFrame frame = new JFrame("SyncWave");
        room.onCalibration(new WindowsSpeakerCheck(frame)::request);
        URL icon = Windows.class.getResource("/web/icon.png");
        if (icon != null) frame.setIconImage(new ImageIcon(icon).getImage());
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setContentPane(roomPanel(room,frame));
        frame.pack();
        frame.setSize(Math.max(455,frame.getWidth()),frame.getHeight());
        frame.setResizable(false);
        frame.setLocationRelativeTo(null);
        frame.addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                updates.close();
                Updates.Package pkg=updates.ready();
                if (installOnExit && pkg!=null) {
                    try {
                        Path root=Paths.get(System.getProperty("jpackage.app-path")).toRealPath().getParent();
                        launchUpdate(root,pkg.file.toPath(),pkg.sha256,ProcessHandle.current().pid());
                    } catch (Exception error) {
                        JOptionPane.showMessageDialog(frame,"更新程序未能启动，将保留当前版本。");
                    }
                }
                if (activeReceiver != null) activeReceiver.close();
                frame.dispose();
                System.exit(0);
            }
        });
        frame.setVisible(true);
        open(room);
    }

    private static JTextField input(String value,String name) {
        JTextField field = new JTextField(value,26);
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        field.setFont(new Font("Microsoft YaHei UI",Font.PLAIN,15));
        field.setBackground(CARD);
        field.setForeground(TEXT);
        field.setCaretColor(ACCENT);
        field.setSelectionColor(new Color(70,70,70));
        field.setSelectedTextColor(TEXT);
        field.setBorder(new EmptyBorder(11,14,11,14));
        field.getAccessibleContext().setAccessibleName(name);
        return field;
    }

    private static void openReceiverWindow(JFrame owner) {
        if (receiver != null) { receiver.setVisible(true); receiver.toFront(); return; }
        Preferences prefs = Preferences.userNodeForPackage(Windows.class);
        JDialog d = receiver = new JDialog(owner,"SyncWave · 加入手机房间",false);
        JPanel p = stack(false);
        JTextField addr = input(prefs.get("rx.host",""),"建房地址或邀请链接");
        JTextField pin = input("","六位房间码");
        JLabel status = label("尚未连接",13,ACCENT,true);
        status.setPreferredSize(new Dimension(425,32));
        JSlider offset = new JSlider(-250,250,prefs.getInt("rx.offset",0));
        offset.setAlignmentX(Component.LEFT_ALIGNMENT);
        offset.setBackground(BG);
        offset.getAccessibleContext().setAccessibleName("出声时间微调");
        JLabel offLbl = label("出声时间微调    " + offset.getValue() + " ms",14,TEXT,false);
        offset.addChangeListener(e -> {
            int v = offset.getValue();
            offLbl.setText("出声时间微调    " + (v > 0 ? "+" : "") + v + " ms");
            prefs.putInt("rx.offset",v);
            if (activeReceiver != null) activeReceiver.session().setAcousticOffsetMs(v);
        });
        JButton conn = action("加入并接收声音",true);
        JButton stop = action("断开连接",false);
        conn.addActionListener(e -> {
            String raw = addr.getText().trim(), code = pin.getText().trim();
            if (raw.isEmpty()) { status.setText("请填写建房地址或邀请链接"); addr.requestFocusInWindow(); return; }
            if (!raw.matches(".*#(?:key=)?[a-zA-Z0-9_-]{8,}.*") && !code.matches("[0-9]{6}")) {
                status.setText("请输入六位房间码"); pin.requestFocusInWindow(); return;
            }
            status.setText("正在连接…");
            connectWinReceiver(prefs,raw,code,offset,offLbl,status);
        });
        stop.addActionListener(e -> {
            if (activeReceiver != null) { activeReceiver.close(); activeReceiver = null; }
            status.setText("已断开");
        });
        p.add(label("加入手机房间",22,TEXT,true)); gap(p,6);
        p.add(label("在建房手机开启实时转播，电脑通过 UDP 接收声音。",13,DIM,false)); gap(p,20);
        p.add(label("建房地址或邀请链接",14,TEXT,false)); gap(p,6); p.add(addr); gap(p,14);
        p.add(label("六位房间码  ·  完整邀请链接可跳过",14,TEXT,false)); gap(p,6); p.add(pin); gap(p,20);
        JButton reset = action("归零",false);
        reset.addActionListener(e -> offset.setValue(0));
        p.add(row(offLbl,reset)); gap(p,6); p.add(offset);
        p.add(label("本机先响就调正值，后响就调负值。",12,DIM,false)); gap(p,12);
        p.add(status); gap(p,10); p.add(row(conn,stop));
        d.getRootPane().setDefaultButton(conn);
        d.setContentPane(p); d.pack(); d.setLocationRelativeTo(owner); d.setVisible(true);
    }

    private static void connectWinReceiver(Preferences prefs, String raw, String pinVal,
                                           JSlider offset, JLabel offLbl, JLabel status) {
        if (activeReceiver != null) { activeReceiver.close(); activeReceiver = null; }
        String host = raw.replaceFirst("^https?://", "");
        String key = null;
        int hash = host.indexOf('#');
        if (hash >= 0) { key = host.substring(hash + 1).replaceFirst("^key=", ""); host = host.substring(0, hash); }
        host = host.replaceAll("/.*$", "").trim();
        int port = 8765, colon = host.lastIndexOf(':');
        if (colon >= 0 && host.indexOf(']') < colon) {
            try { port = Integer.parseInt(host.substring(colon + 1)); } catch (NumberFormatException ignored) { port = -1; }
            host = host.substring(0, colon).trim();
        }
        if (host.isEmpty() || port < 1 || port > 65535) {
            status.setText("请输入有效的建房地址和端口（1-65535）");
            return;
        }
        prefs.put("rx.host", host + ":" + port); prefs.remove("rx.pin");
        try {
            activeReceiver = new WindowsReceiver(host, port, key != null && !key.isEmpty() ? key : pinVal,
                key == null || key.isEmpty(), "Windows 电脑 (UDP)", offset.getValue(), new UdpReceiverSession.Listener() {
                    @Override public void onState(String s, boolean c, double rtt, double drift, double delay) {
                        SwingUtilities.invokeLater(() -> status.setText(String.format(
                            "%s · RTT %.1fms · 偏差 %.1fms · 目标 %.0fms", s, rtt, drift, delay)));
                    }
                    @Override public void onCalibrated(int delayMs) {
                        SwingUtilities.invokeLater(() -> {
                            offset.setValue(delayMs);
                            offLbl.setText("声学微调：" + (delayMs > 0 ? "+" : "") + delayMs + " ms (已自动校准)");
                        });
                    }
                    @Override public void onError(String m) { SwingUtilities.invokeLater(() -> status.setText("提示：" + m)); }
                });
        } catch (Exception ex) { status.setText("音频设备初始化失败：" + ex.getMessage()); }
    }
}
