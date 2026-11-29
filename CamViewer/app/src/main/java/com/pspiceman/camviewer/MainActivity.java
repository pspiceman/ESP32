package com.pspiceman.camviewer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

/**
 * 점수판(score.html)을 WebView로 띄우고, 영상 패널 자리에 네이티브 RTSP 플레이어(30fps)를 깔아줌.
 *  - 레이어 순서: [natBox(PlayerView)] 아래 → [WebView(투명 배경)] 위
 *  - 점수판이 영상 패널 위치·회전·반전·채우기를 window.CamNative.setRect(...) 로 알려줌
 *  - 터치·버튼·팝업은 모두 웹(위층)에서 처리
 */
@OptIn(markerClass = UnstableApi.class)
public class MainActivity extends AppCompatActivity {

    static final String DEFAULT_URL = "file:///android_asset/score.html";
    private static final int REQ_CAM = 11;
    private static final int REQ_FILE = 12;
    private ValueCallback<Uri[]> fileCb;

    private WebView web;
    private FrameLayout natBox;
    private PlayerView playerView;
    private ExoPlayer player;
    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String rtspUrl = null;      // 현재 재생 주소 (null = 정지)
    private boolean rtspTcp = true;
    private int lastFrames = 0, fps = 0, vw = 0, vh = 0, lagMs = 0, dropped = 0, lastDropped = 0;
    private PermissionRequest pendingPerm;
    private int backCount = 0;
    private long backTime = 0;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("app", MODE_PRIVATE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(5, 8, 15));

        // 1) 네이티브 영상 박스 (아래층)
        natBox = new FrameLayout(this);
        natBox.setBackgroundColor(Color.BLACK);
        natBox.setVisibility(View.GONE);
        playerView = (PlayerView) getLayoutInflater().inflate(R.layout.native_player, natBox, false);
        natBox.addView(playerView);
        root.addView(natBox, new FrameLayout.LayoutParams(1, 1));

        // 2) 점수판 WebView (위층, 투명 배경)
        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setAllowFileAccess(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "CamNative");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                if (Build.VERSION.SDK_INT >= 23 && req.isForMainFrame()) {
                    ui.post(() -> showSettings("점수판 주소를 열 수 없습니다:\n" + err.getDescription()));
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            // 점수판의 <input type=file> (샘플 영상 선택, 설정 가져오기)
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                // 'PC 카메라' 소스(getUserMedia)용. IP 카메라는 필요 없음.
                ui.post(() -> {
                    if (Build.VERSION.SDK_INT < 23
                            || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(request.getResources());
                    } else {
                        pendingPerm = request;
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM);
                    }
                });
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
        web.loadUrl(prefs.getString("url", DEFAULT_URL));
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == REQ_FILE && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCb = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] perms, @NonNull int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == REQ_CAM && pendingPerm != null) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) pendingPerm.grant(pendingPerm.getResources());
            else pendingPerm.deny();
            pendingPerm = null;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        hideSystemUi();
        web.onResume();
        if (rtspUrl != null) startPlayer();
        ui.post(fpsTick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        ui.removeCallbacks(fpsTick);
        ui.removeCallbacks(reconnect);
        releasePlayer();
        web.onPause();
    }

    @Override
    protected void onDestroy() {
        releasePlayer();
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    /** 뒤로 버튼: 2초 안에 3번 누르면 앱 설정 (키오스크라 일반 뒤로가기는 막음) */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            long t = System.currentTimeMillis();
            backCount = (t - backTime < 2000) ? backCount + 1 : 1;
            backTime = t;
            if (backCount >= 3) { backCount = 0; showSettings(null); }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ------------------------------------------------------------------ 네이티브 플레이어

    private void startPlayer() {
        releasePlayer();
        if (rtspUrl == null || rtspUrl.isEmpty()) return;

        DefaultLoadControl lc = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(300, 1000, 100, 100)   // 실시간용 최소 버퍼 (앞서 쌓아두지 않음)
                .build();
        player = new ExoPlayer.Builder(this).setLoadControl(lc).build();
        playerView.setPlayer(player);

        RtspMediaSource src = new RtspMediaSource.Factory()
                .setForceUseRtpTcp(rtspTcp)
                .setTimeoutMs(5000)
                .createMediaSource(MediaItem.fromUri(Uri.parse(rtspUrl)));

        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) notifyJs("playing", null);
                else if (state == Player.STATE_ENDED) { notifyJs("error", "스트림 종료"); scheduleReconnect(); }
            }

            @Override
            public void onVideoSizeChanged(@NonNull VideoSize s) {
                vw = s.width; vh = s.height;
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException e) {
                notifyJs("error", e.getErrorCodeName());
                scheduleReconnect();
            }
        });

        lastFrames = 0;
        notifyJs("connecting", null);
        player.setMediaSource(src);
        player.setPlayWhenReady(true);
        player.prepare();
    }

    private void releasePlayer() {
        if (player != null) { player.release(); player = null; }
        playerView.setPlayer(null);
        lastFrames = 0; fps = 0; lagMs = 0; dropped = 0; lastDropped = 0;
    }

    private final Runnable reconnect = this::startPlayer;

    private void scheduleReconnect() {
        ui.removeCallbacks(reconnect);
        if (rtspUrl != null) ui.postDelayed(reconnect, 2000);
    }

    private final Runnable fpsTick = new Runnable() {
        int n = 0;
        @Override
        public void run() {
            if (player != null) {
                DecoderCounters c = player.getVideoDecoderCounters();
                if (c != null) {
                    c.ensureUpdated();
                    fps = Math.max(0, c.renderedOutputBufferCount - lastFrames);
                    lastFrames = c.renderedOutputBufferCount;
                    dropped = Math.max(0, c.droppedBufferCount - lastDropped);
                    lastDropped = c.droppedBufferCount;
                }
                liveCatchUp();
                if (player != null && ++n % 2 == 0 && player.getPlaybackState() == Player.STATE_READY) notifyJs("playing", null);
            }
            ui.postDelayed(this, 1000);
        }
    };

    /**
     * 실시간 지연 따라잡기.
     * 받아둔 영상(버퍼)이 재생 위치보다 앞서 쌓이면 = 화면이 실제보다 늦음.
     *  - 0.25초 이상: 1.1배속, 0.5초 이상: 1.3배속으로 살짝 빨리 돌려서 따라잡음 (눈에 거의 안 띔)
     *  - 2.5초 이상: 따라잡기 불가 → 즉시 재연결해서 최신 화면으로 점프
     */
    private void liveCatchUp() {
        if (player == null || player.getPlaybackState() != Player.STATE_READY) { lagMs = 0; return; }
        long lag = player.getBufferedPosition() - player.getCurrentPosition();
        lagMs = (int) Math.max(0, lag);
        if (lag > 2500) {
            notifyJs("connecting", "지연 누적 → 재연결");
            startPlayer();
            return;
        }
        float sp = lag > 500 ? 1.3f : lag > 250 ? 1.1f : 1f;
        if (player.getPlaybackParameters().speed != sp) player.setPlaybackParameters(new PlaybackParameters(sp));
    }

    private void notifyJs(String state, String msg) {
        String js = "window.__camNative&&window.__camNative({state:'" + state + "',w:" + vw + ",h:" + vh
                + ",fps:" + fps + ",lag:" + lagMs + ",drop:" + dropped + (msg != null ? ",msg:" + jsStr(msg) : "") + "})";
        web.post(() -> web.evaluateJavascript(js, null));
    }

    private static String jsStr(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ") + "'";
    }

    /** 점수판이 알려준 위치(px)에 영상 박스 배치. 회전 시 플레이어는 가로·세로를 바꿔 돌림 */
    private void placeBox(float x, float y, float w, float h, int rot, boolean mirror, boolean cover, float radius) {
        int bw = Math.max(1, Math.round(w)), bh = Math.max(1, Math.round(h));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(bw, bh);
        natBox.setLayoutParams(lp);
        natBox.setX(x);
        natBox.setY(y);
        final float r = radius;
        natBox.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
        });
        natBox.setClipToOutline(true);

        boolean side = rot == 90 || rot == 270;
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(side ? bh : bw, side ? bw : bh, Gravity.CENTER);
        playerView.setLayoutParams(plp);
        playerView.setRotation(rot);
        playerView.setScaleX(mirror ? -1f : 1f);
        playerView.setResizeMode(cover ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM : AspectRatioFrameLayout.RESIZE_MODE_FIT);
        natBox.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ JS 브릿지 (window.CamNative)

    private class Bridge {
        @JavascriptInterface public boolean available() { return true; }

        @JavascriptInterface public void play(String url, boolean tcp) {
            ui.post(() -> {
                if (url.equals(rtspUrl) && tcp == rtspTcp && player != null) return;
                rtspUrl = url; rtspTcp = tcp;
                startPlayer();
            });
        }

        @JavascriptInterface public void setRect(double x, double y, double w, double h, int rot, boolean mirror, boolean cover, double radius) {
            ui.post(() -> placeBox((float) x, (float) y, (float) w, (float) h, rot, mirror, cover, (float) radius));
        }

        @JavascriptInterface public void hide() {
            ui.post(() -> natBox.setVisibility(View.GONE));
        }

        @JavascriptInterface public void stop() {
            ui.post(() -> {
                rtspUrl = null;
                ui.removeCallbacks(reconnect);
                releasePlayer();
                natBox.setVisibility(View.GONE);
            });
        }

        @JavascriptInterface public void openSettings() {
            ui.post(() -> showSettings(null));
        }
    }

    // ------------------------------------------------------------------ 앱 설정

    private void showSettings(String msg) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        if (msg != null) {
            TextView t = new TextView(this);
            t.setText(msg);
            t.setTextColor(Color.rgb(220, 80, 80));
            box.addView(t);
        }
        TextView lb = new TextView(this);
        lb.setText("점수판 주소 (기본: 앱에 내장된 score.html)");
        box.addView(lb);
        final EditText in = new EditText(this);
        in.setSingleLine(true);
        in.setText(prefs.getString("url", DEFAULT_URL));
        box.addView(in);

        new AlertDialog.Builder(this)
                .setTitle("CamViewer 설정")
                .setView(box)
                .setPositiveButton("저장 후 열기", (d, w) -> {
                    String u = in.getText().toString().trim();
                    prefs.edit().putString("url", u.isEmpty() ? DEFAULT_URL : u).apply();
                    web.loadUrl(prefs.getString("url", DEFAULT_URL));
                })
                .setNeutralButton("RTSP 단독 테스트", (d, w) ->
                        startActivity(new Intent(this, RtspTestActivity.class)))
                .setNegativeButton("기본값(내장)", (d, w) -> {
                    prefs.edit().remove("url").apply();
                    web.loadUrl(DEFAULT_URL);
                })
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
