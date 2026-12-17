package app.syncwave.probe;

import android.app.Activity;
import android.media.*;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.widget.TextView;

/** Separate emulator-only, permission-free app to verify both audio capture policies. */
public final class Tone extends Activity {
    private AudioTrack track;
    private MediaSession session;
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean disabled = getIntent().getBooleanExtra("private",false);
        TextView label = new TextView(this);
        label.setText("SyncWave QA • 440 Hz • " + (disabled ? "capture disabled" : "capture allowed"));
        label.setGravity(android.view.Gravity.CENTER);
        setContentView(label);
        int length = 48000;
        short[] pcm = new short[length];
        for (int i=0; i<length; i++) pcm[i]=(short)(2000*Math.sin(i*2*Math.PI*440/length));
        AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setAllowedCapturePolicy(
                disabled ? AudioAttributes.ALLOW_CAPTURE_BY_NONE : AudioAttributes.ALLOW_CAPTURE_BY_ALL).build();
        AudioFormat fmt = new AudioFormat.Builder().setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        track = new AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(fmt)
            .setBufferSizeInBytes(length*2).setTransferMode(AudioTrack.MODE_STATIC).build();
        track.write(pcm,0,length);
        track.setLoopPoints(0,length,90);
        session = new MediaSession(this,"SyncWaveProbe");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPause() { track.pause(); state(PlaybackState.STATE_PAUSED); }
            @Override public void onPlay() { track.play(); state(PlaybackState.STATE_PLAYING); }
            @Override public void onSkipToNext() { android.util.Log.i("SyncWaveProbe","next"); }
            @Override public void onSkipToPrevious() { android.util.Log.i("SyncWaveProbe","prev"); }
        });
        session.setActive(true);
        track.play();
        state(PlaybackState.STATE_PLAYING);
    }
    private void state(int status) {
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY |
            PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT |
            PlaybackState.ACTION_SKIP_TO_PREVIOUS).setState(status,0,1f).build());
        android.util.Log.i("SyncWaveProbe","status="+status);
    }
    @Override protected void onDestroy() {
        if (session != null) session.release();
        if (track != null) track.release();
        super.onDestroy();
    }
}
