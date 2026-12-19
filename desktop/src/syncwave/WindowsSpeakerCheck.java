package syncwave;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sound.sampled.*;
import javax.swing.*;

/** Only the local user can authorize the default Windows microphone. */
final class WindowsSpeakerCheck {
    private final JFrame frame;
    private final AtomicBoolean busy = new AtomicBoolean();

    WindowsSpeakerCheck(JFrame frame) { this.frame = frame; }

    void request(Room room, Room.Peer owner) {
        if (!busy.compareAndSet(false, true)) return;
        SwingUtilities.invokeLater(() -> {
            frame.setState(JFrame.NORMAL);
            frame.toFront();
            int choice = JOptionPane.showOptionDialog(frame,
                "请让手机靠近电脑麦克风，保持安静。音乐将暂停，电脑和手机会交替发出短音。\n"
                + "每台约录音 4 秒，仅在电脑内存中分析，不保存、不上传。",
                "使用电脑麦克风校准扬声器？", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, new String[]{"开始校准", "取消"}, "取消");
            if (choice != 0) { busy.set(false); return; }
            Util.threads("sw-speaker-check").newThread(() -> {
                AudioFormat format = new AudioFormat(Acoustic.RATE, 16, 1, true, false);
                try (TargetDataLine mic = AudioSystem.getTargetDataLine(format)) {
                    mic.open(format);
                    calibrate(room, owner, mic);
                } catch (LineUnavailableException | RuntimeException e) {
                    Room.error(owner, "无法使用麦克风，请检查 Windows 默认输入设备和麦克风权限，或使用手动微调");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    busy.set(false);
                }
            }).start();
        });
    }

    static void calibrate(Room room, Room.Peer owner, TargetDataLine mic) throws InterruptedException {
        byte[] pcm = new byte[Acoustic.SAMPLES * 2];
        short[] samples = new short[Acoustic.SAMPLES];
        String id = null;
        try {
            mic.start();
            id = room.beginProbe(owner);
            if (id == null) {
                Room.error(owner, "请确认电脑和手机网页均已开启声音，房间音量至少为 10%");
                return;
            }
            while (id != null) {
                long deadline = System.nanoTime() + 5_200_000_000L;
                int n = 0;
                while (n < pcm.length && System.nanoTime() < deadline && room.probing(id)) {
                    int size = Math.min(pcm.length - n, mic.available()) & ~1;
                    int read = size > 0 ? mic.read(pcm, n, size) : 0;
                    if (read <= 0) Thread.sleep(8);
                    else n += read;
                }
                mic.stop();
                mic.flush();
                if (n != pcm.length || !room.probing(id)) return;
                ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
                Integer delay = Acoustic.estimate(samples);
                room.finishProbe(id, delay);
                id = null;
                if (delay == null) return;
                id = room.nextProbe();
                if (id != null) mic.start();
            }
        } finally {
            if (id != null) room.finishProbe(id, null);
            Arrays.fill(pcm, (byte) 0);
            Arrays.fill(samples, (short) 0);
        }
    }
}
