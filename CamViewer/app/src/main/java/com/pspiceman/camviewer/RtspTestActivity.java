package com.pspiceman.camviewer;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import androidx.media3.ui.PlayerView;

@OptIn(markerClass = UnstableApi.class)
public class RtspTestActivity extends AppCompatActivity {

    private static final String DEFAULT_URL = "rtsp://192.168.31.208:554/1/h264major";
    private static final long RECONNECT_MS = 2000;

    private PlayerView playerView;
    private TextView osd;
    private ExoPlayer player;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String url;
    private boolean useTcp;
    private int lastFrames = 0;
    private int fps = 0;
    private String resText = "";
    private String stateText = "연결 중...";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_rtsp);
        playerView = findViewById(R.id.playerView);
        osd = findViewById(R.id.osd);
        prefs = getSharedPreferences("cam", MODE_PRIVATE);
        url = prefs.getString("url", DEFAULT_URL);
        useTcp = prefs.getBoolean("tcp", true);

        // 짧게 터치: 상태표시 켜기/끄기, 길게 터치: 설정
        playerView.setOnClickListener(v ->
                osd.setVisibility(osd.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        playerView.setOnLongClickListener(v -> { showSettings(); return true; });
    }

    @Override
    protected void onStart() {
        super.onStart();
        hideSystemUi();
        startPlayer();
        handler.post(fpsTick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    private void startPlayer() {
        releasePlayer();

        // 실시간 영상용 최소 버퍼 (지연 최소화)
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(500, 2000, 100, 200)
                .build();

        player = new ExoPlayer.Builder(this)
                .setLoadControl(loadControl)
                .build();
        playerView.setPlayer(player);

        RtspMediaSource source = new RtspMediaSource.Factory()
                .setForceUseRtpTcp(useTcp)
                .setTimeoutMs(5000)
                .createMediaSource(MediaItem.fromUri(Uri.parse(url)));

        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) stateText = "버퍼링...";
                else if (state == Player.STATE_READY) stateText = "재생 중";
                else if (state == Player.STATE_ENDED) { stateText = "스트림 종료 → 재연결"; scheduleReconnect(); }
                updateOsd();
            }

            @Override
            public void onVideoSizeChanged(@NonNull VideoSize size) {
                resText = size.width + "x" + size.height;
                updateOsd();
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                stateText = "오류: " + error.getErrorCodeName() + " → 재연결";
                updateOsd();
                scheduleReconnect();
            }
        });

        stateText = "연결 중... (" + (useTcp ? "TCP" : "UDP") + ")";
        updateOsd();
        player.setMediaSource(source);
        player.setPlayWhenReady(true);
        player.prepare();
    }

    private void releasePlayer() {
        if (player != null) {
            player.release();
            player = null;
        }
        lastFrames = 0;
    }

    private void scheduleReconnect() {
        handler.removeCallbacks(reconnect);
        handler.postDelayed(reconnect, RECONNECT_MS);
    }

    private final Runnable reconnect = this::startPlayer;

    // 1초마다 실제 화면에 그린 프레임 수로 fps 계산
    private final Runnable fpsTick = new Runnable() {
        @Override
        public void run() {
            if (player != null) {
                DecoderCounters c = player.getVideoDecoderCounters();
                if (c != null) {
                    c.ensureUpdated();
                    int frames = c.renderedOutputBufferCount;
                    fps = Math.max(0, frames - lastFrames);
                    lastFrames = frames;
                } else {
                    fps = 0;
                }
            }
            updateOsd();
            handler.postDelayed(this, 1000);
        }
    };

    private void updateOsd() {
        osd.setText(stateText + "   " + resText + "   " + fps + " fps\n" + url);
    }

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(url);
        box.addView(input);

        final CheckBox tcp = new CheckBox(this);
        tcp.setText("TCP 전송 (끄면 UDP: 지연 적지만 와이파이에서 깨질 수 있음)");
        tcp.setChecked(useTcp);
        box.addView(tcp);

        new AlertDialog.Builder(this)
                .setTitle("RTSP 주소")
                .setView(box)
                .setPositiveButton("저장 후 재생", (d, w) -> {
                    url = input.getText().toString().trim();
                    useTcp = tcp.isChecked();
                    prefs.edit().putString("url", url).putBoolean("tcp", useTcp).apply();
                    startPlayer();
                })
                .setNeutralButton("기본값", (d, w) -> {
                    url = DEFAULT_URL;
                    useTcp = true;
                    prefs.edit().clear().apply();
                    startPlayer();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
