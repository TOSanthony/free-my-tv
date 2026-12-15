package io.freemytv.iptv;

import android.graphics.Bitmap;
import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.ChannelMixingAudioProcessor;
import androidx.media3.common.audio.ChannelMixingMatrix;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Plays a live channel, a movie or an episode. Live: Up and Down go to the previous and next channel of the list it was
 * opened from. Movie or episode: Left and Right jump, OK pauses, it starts where the person stopped and goes on to the
 * next episode.
 */
public class PlayerActivity extends Activity {
    /** The round buttons over the video. */
    static final int AUDIO = 0, SUBS = 1, REPLAY = 2, LIVE = 3, RESTART = 4;
    /** The buttons shown now, left to right (the replay ones only on a channel that has replay). */
    private int[] kinds = {AUDIO, SUBS};
    /** The replay being played (null: the live broadcast, or a movie). */
    private Epg.Prog replay;
    /** When the replay stream now playing begins (epoch ms, to the minute: the server starts on a minute), and the place asked for while the keys are still being pressed (-1: none). */
    private long streamFrom;
    private long pendingAbs = -1;
    private final Runnable applySeek = new Runnable() {
        @Override public void run() {
            applyReplaySeek();
        }
    };
    /** The programmes the replay popup lists, in the order of its lines. */
    private List<Epg.Prog> progs = new ArrayList<Epg.Prog>();

    /** One line of a button's popup. group is null for "Désactivés". */
    private static final class Opt {
        final String label;
        final TrackGroup group;
        final int index;
        boolean on;

        Opt(String label, TrackGroup group, int index, boolean on) {
            this.label = label;
            this.group = group;
            this.index = index;
            this.on = on;
        }
    }

    /** 0 playing; 1 a round button has the focus; 2 its popup is open. */
    private int mode;
    /** The app's own volume for movies, 0 to 1: Android's does not reach every sound (a 5.1 track on HDMI). */
    private String baseSub = "";
    private String curName = "";
    private String curCount = "";
    private int btn;
    private int sel;
    private final List<Opt> opts = new ArrayList<Opt>();
    private FrameLayout root;
    private SurfaceView surface;
    private ZapOverlay overlay;
    private ExoPlayer player;
    private List<Channel> list = new ArrayList<Channel>();
    private int pos;
    private int videoW, videoH;
    private float pixelRatio = 1f;
    private boolean failed;
    /** Automatic new tries of the same video after a network error (providers often refuse the first request). */
    private int retries;
    /** A live channel that failed has been tried once in the other format (TS or HLS). */
    private boolean otherFormat;
    private boolean vod;
    private int ticks;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideBanner = new Runnable() {
        @Override public void run() {
            // Paused, the banner stays: it is what shows where you are.
            if (mode != 0) return;
            if (vod && player != null && !player.getPlayWhenReady()) return;
            overlay.showBanner(false);
        }
    };
    /** Every second while a movie plays: moves the progress bar, and every 15 s keeps the place. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (vod && player != null) {
                overlay.setProgress(player.getCurrentPosition(), player.getDuration());
                if (++ticks % 15 == 0) saveNow();
            } else if (!vod && player != null && pos < list.size()) {
                // A live channel: how far the programme on now has gone (guide); a replay: how far into the one being played.
                long p = 0, d = 0;
                if (replay != null) {
                    d = replay.stop - replay.start;
                    p = (pendingAbs >= 0 ? pendingAbs : streamFrom + player.getCurrentPosition()) - replay.start;
                } else {
                    Epg.Prog n = Epg.now(list.get(pos).epgId);
                    if (n != null) {
                        d = n.stop - n.start;
                        p = System.currentTimeMillis() - n.start;
                    }
                }
                overlay.setProgress(p, d);
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Prefs.init(this);
        Ui.init(this);
        Look.apply(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // The volume keys must act on the media volume, not on whatever stream Android would guess.
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        list = Library.zapList;
        pos = Library.zapPos;
        if (list == null || list.isEmpty() || pos < 0 || pos >= list.size()) {
            finish();
            return;
        }
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        surface = new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        overlay = new ZapOverlay(this);
        root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int bt, int ol, int ot, int or, int ob) {
                fit();
            }
        });
        setContentView(root);
        getWindow().getDecorView().setSoundEffectsEnabled(false);   // no Android navigation sounds
    }

    @Override protected void onStart() {
        super.onStart();
        if (root == null) return;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(Http.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(30000);
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this) {
            @Override protected AudioSink buildAudioSink(Context context, boolean enableFloatOutput,
                    boolean enableAudioTrackPlaybackParams) {
                DefaultAudioSink.Builder b = new DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams);
                // Always decoded (never passed through as it is): a Dolby or DTS track sent as it is skips the box's
                // volume, as many movie files (MKV) carry one. Decoded, the volume keys work.
                {
                    b.setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES);
                    // 5.1 and 7.1 sound goes out in stereo: sent as it is, a TV on HDMI took it for a bitstream and
                    // gave the volume keys no hold on it (a 6-channel AC3 film, where a 2-channel AAC one worked).
                    ChannelMixingAudioProcessor mix = new ChannelMixingAudioProcessor();
                    // Rows are the input channels (FL FR FC LFE BL BR [SL SR]), columns the output ones (L R).
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(6, 2, new float[] {
                            0.65f, 0f, 0f, 0.65f, 0.46f, 0.46f, 0f, 0f, 0.4f, 0f, 0f, 0.4f}));
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(8, 2, new float[] {
                            0.65f, 0f, 0f, 0.65f, 0.46f, 0.46f, 0f, 0f, 0.28f, 0f, 0f, 0.28f, 0.4f, 0f, 0f, 0.4f}));
                    // Every other number of channels needs its own matrix too: without one the processor refuses the sound
                    // (a mono or stereo track, the most common, gave "audio track init failed"). Mono and stereo go as they are.
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(1, 1, new float[] {1f}));
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(2, 2, new float[] {1f, 0f, 0f, 1f}));
                    // 3 (FL FR FC), 4 (FL FR BL BR), 5 (FL FR FC BL BR), 7 (FL FR FC LFE BC SL SR) to stereo.
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(3, 2, new float[] {
                            0.7f, 0f, 0f, 0.7f, 0.5f, 0.5f}));
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(4, 2, new float[] {
                            0.7f, 0f, 0f, 0.7f, 0.5f, 0f, 0f, 0.5f}));
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(5, 2, new float[] {
                            0.65f, 0f, 0f, 0.65f, 0.46f, 0.46f, 0.4f, 0f, 0f, 0.4f}));
                    mix.putChannelMixingMatrix(new ChannelMixingMatrix(7, 2, new float[] {
                            0.65f, 0f, 0f, 0.65f, 0.46f, 0.46f, 0f, 0f, 0.3f, 0.3f, 0.4f, 0f, 0f, 0.4f}));
                    b.setAudioProcessors(new AudioProcessor[] {mix});
                }
                return b.build();
            }
        }.setEnableDecoderFallback(true)
                // FFmpeg first for Dolby/DTS: the box's own decoder left the volume keys without effect.
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
        player = new ExoPlayer.Builder(this, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http))
                .build();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.setVideoSurfaceView(surface);
        player.addListener(new Player.Listener() {
            @Override public void onVideoSizeChanged(VideoSize v) {
                if (v.width > 0 && v.height > 0) {
                    videoW = v.width;
                    videoH = v.height;
                    pixelRatio = v.pixelWidthHeightRatio > 0 ? v.pixelWidthHeightRatio : 1f;
                    fit();
                }
            }

            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) overlay.setCenter("Chargement…");
                else if (!failed) overlay.setCenter(null);
                if (state == Player.STATE_ENDED && vod) {
                    Resume.set(list.get(pos).url, -1L);
                    if (pos + 1 < list.size()) play(pos + 1);
                    else finish();
                }
            }

            @Override public void onCues(CueGroup cues) {
                StringBuilder b = new StringBuilder();
                for (Cue q : cues.cues) {
                    if (q.text == null) continue;
                    if (b.length() > 0) b.append('\n');
                    b.append(q.text.toString().trim());
                }
                overlay.setCaption(b.toString());
            }

            @Override public void onPlayerError(PlaybackException e) {
                int status = 0;
                if (e.getCause() instanceof HttpDataSource.InvalidResponseCodeException) {
                    status = ((HttpDataSource.InvalidResponseCodeException) e.getCause()).responseCode;
                }
                boolean network = e.errorCode >= 2000 && e.errorCode < 3000;
                // Some channels exist in only one format: a live channel that isn't found (404) is tried in the other one first.
                if (network && status == 404 && !vod && replay == null && !otherFormat && player != null && pos < list.size()
                        && Source.XTREAM.equals(Prefs.get("type", "")) && list.get(pos).url.endsWith(".m3u8")) {
                    otherFormat = true;
                    String now = Library.streamUrl(list.get(pos));
                    String base = list.get(pos).url;
                    player.setMediaItem(MediaItem.fromUri(now.endsWith(".ts") ? base : base.substring(0, base.length() - 5) + ".ts"));
                    player.prepare();
                    player.setPlayWhenReady(true);
                    return;
                }
                // A network error is tried again three times by itself (a 404 too: the provider often gives it once, then answers).
                if (network && retries < 3 && player != null) {
                    retries++;
                    overlay.setCenter("Nouvelle tentative…");
                    handler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (player != null && !failed) player.prepare();
                        }
                    }, 1500);
                    return;
                }
                failed = true;
                // The kind of error (never the address: it holds the account's password), so a failure can be told apart.
                String why = e.getErrorCodeName().replace("ERROR_CODE_", "") + (status > 0 ? " " + status : "");
                overlay.setCenter((vod ? "Cette vidéo ne répond pas. OK pour réessayer." : "Cette chaîne ne répond pas. OK pour réessayer.")
                        + " (" + why + ")");
            }
        });
        play(pos);
        handler.post(tick);
    }

    /** Keeps where the person is in a movie: back at the start under 10 s, seen after 95 %. */
    private void saveNow() {
        if (!vod || player == null || player.getMediaItemCount() == 0 || pos >= list.size()) return;
        long p = player.getCurrentPosition();
        long d = player.getDuration();
        String url = list.get(pos).url;
        if (d > 0 && p > d * 0.95) Resume.set(url, -1L);
        else Resume.set(url, p < 10000 ? 0L : p);
        // For the Accueil tab: the film itself, or the series with the episode the person is in.
        Channel cur = list.get(pos);
        boolean ep = cur.kind == 2 && Library.detail != null && Library.detail.kind == 2;
        History.vod(ep ? Library.detail : cur, ep ? cur.name : "", p, d);
    }

    private void seek(long by) {
        if (player == null) return;
        if (replay != null) {
            replaySeek(by);
            return;
        }
        long d = player.getDuration();
        long t = Math.max(0L, player.getCurrentPosition() + by);
        if (d > 0 && t > d - 1000) t = Math.max(0L, d - 1000);
        player.seekTo(t);
        overlay.setProgress(t, d);
        flashBanner();
    }

    @Override protected void onStop() {
        super.onStop();
        handler.removeCallbacks(hideBanner);
        handler.removeCallbacks(tick);
        saveNow();
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void play(int i) {
        failed = false;
        retries = 0;
        otherFormat = false;
        replay = null;
        pendingAbs = -1;
        handler.removeCallbacks(applySeek);
        saveNow();
        pos = i;
        Library.zapPos = i;
        Channel c = list.get(i);
        vod = c.kind != 0;
        if (!vod) History.live(c);
        overlay.setVod(vod);
        overlay.setLogo(null);
        if (!vod && c.logo != null && c.logo.startsWith("http")) {
            final String logoUrl = c.logo;
            final int mine = i;
            Bitmap have = Images.peek(logoUrl);
            if (have != null) {
                overlay.setLogo(have);
            } else {
                Images.load(logoUrl, Ui.px(150), Ui.px(84), new Images.Got() {
                    @Override public void got(String u, Bitmap b) {
                        // Still the same channel: the person may have zapped on.
                        if (pos == mine && u.equals(logoUrl)) overlay.setLogo(b);
                    }
                });
            }
        }
        overlay.setCaption("");
        closeControls(false);
        curName = c.name;
        curCount = vod && list.size() == 1 ? "" : (i + 1) + " / " + list.size();
        baseSub = c.group == null ? "" : c.group;
        if (!vod) {
            String guide = Epg.line(c.epgId);
            if (!guide.isEmpty()) baseSub = guide;
        }
        showInfo();
        overlay.setCenter(null);
        flashBanner();
        if (player == null) return;
        long start = vod ? Math.max(0L, Resume.get(c.url)) : 0L;
        player.setMediaItem(MediaItem.fromUri(Library.streamUrl(c)), start);
        player.prepare();
        player.setPlayWhenReady(true);
    }

    /** The programme on now and the next one, read again each time the banner comes up (the first read goes stale). */
    private void refreshGuide() {
        if (vod || replay != null || pos < 0 || pos >= list.size()) return;
        Channel c = list.get(pos);
        String guide = Epg.line(c.epgId);
        baseSub = !guide.isEmpty() ? guide : c.group == null ? "" : c.group;
        showInfo();
    }

    private void flashBanner() {
        refreshGuide();
        overlay.showBanner(true);
        handler.removeCallbacks(hideBanner);
        handler.postDelayed(hideBanner, 4000);
    }

    private void zap(int d) {
        int n = list.size();
        play(((pos + d) % n + n) % n);
    }

    /** The surface takes the video's shape: SurfaceView doesn't keep the picture's proportions by itself. */
    private void fit() {
        int cw = root.getWidth();
        int ch = root.getHeight();
        if (cw == 0 || ch == 0 || videoW == 0 || videoH == 0) return;
        float ar = videoW * pixelRatio / videoH;
        int w;
        int h;
        if (cw / (float) ch > ar) {
            h = ch;
            w = Math.round(ch * ar);
        } else {
            w = cw;
            h = Math.round(cw / ar);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surface.getLayoutParams();
        if (lp.width != w || lp.height != h) {
            lp.width = w;
            lp.height = h;
            surface.setLayoutParams(lp);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (root == null) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        boolean ours = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN
                || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY
                || code == KeyEvent.KEYCODE_MEDIA_PAUSE || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
                || code == KeyEvent.KEYCODE_MEDIA_REWIND;
        boolean pad = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER;
        if ((mode != 0 && pad) || code == KeyEvent.KEYCODE_MENU) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) controlsKey(code);
            return true;
        }
        if (!ours) return super.dispatchKeyEvent(e);
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (vod || replay != null) return vodKey(code, e.getRepeatCount() > 0);
        if (e.getRepeatCount() > 0) return true;
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) && hasReplay()) {
            // On a channel with replay, Left and Right open the buttons (Replay, Retour au direct, audio, subtitles).
            openControls();
        } else if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN) {
            zap(-1);
        } else if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_CHANNEL_UP) {
            zap(1);
        } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (player != null) player.setPlayWhenReady(!player.getPlayWhenReady());
        } else if (failed && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
            play(pos);
        } else if (overlay.bannerOn() && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
            handler.removeCallbacks(hideBanner);
            overlay.showBanner(false);
        } else {
            flashBanner();
        }
        return true;
    }

    /** Keys for a movie or an episode. */
    private boolean vodKey(int code, boolean repeat) {
        if (player == null) return true;
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
            seek(repeat ? -30000L : -10000L);
        } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            seek(repeat ? 30000L : 10000L);
        } else if (repeat) {
            return true;
        } else if (code == KeyEvent.KEYCODE_DPAD_UP) {
            openControls();
        } else if (failed && ok) {
            play(pos);
        } else if (ok || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            player.setPlayWhenReady(!player.getPlayWhenReady());
            flashBanner();
        } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
            player.setPlayWhenReady(true);
            flashBanner();
        } else if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            player.setPlayWhenReady(false);
            flashBanner();
        } else {
            flashBanner();
        }
        return true;
    }

    // ---- The round buttons and their popup ----

    /** The line under the title: the group, or the programme on now with the guide. */
    private void showInfo() {
        overlay.set(curName, baseSub, curCount);
    }

    private boolean hasReplay() {
        return !vod && pos < list.size() && list.get(pos).archiveDays() > 0
                && Source.XTREAM.equals(Prefs.get("type", ""));
    }

    private void openControls() {
        if (player == null) return;
        if (hasReplay()) {
            kinds = replay != null ? new int[] {RESTART, REPLAY, LIVE, AUDIO, SUBS} : new int[] {RESTART, REPLAY, AUDIO, SUBS};
        } else {
            kinds = new int[] {AUDIO, SUBS};
        }
        overlay.setButtons(kinds);
        mode = 1;
        btn = 0;
        handler.removeCallbacks(hideBanner);
        refreshGuide();
        overlay.showBanner(true);
        overlay.setControls(true, btn);
    }

    private void closeControls(boolean flash) {
        mode = 0;
        overlay.hidePopup();
        overlay.setControls(false, -1);
        if (flash) flashBanner();
    }

    @Override public void onBackPressed() {
        if (mode == 2) {
            mode = 1;
            overlay.hidePopup();
        } else if (mode == 1) {
            closeControls(true);
        } else {
            super.onBackPressed();
        }
    }

    private void controlsKey(int code) {
        if (code == KeyEvent.KEYCODE_MENU) {
            if (mode == 0) openControls();
            else closeControls(true);
            return;
        }
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER;
        if (mode == 1) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) btn = Math.max(0, btn - 1);
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) btn = Math.min(kinds.length - 1, btn + 1);
            else if (code == KeyEvent.KEYCODE_DPAD_DOWN) closeControls(true);
            else if (ok && kinds[btn] == LIVE) backToLive();
            else if (ok && kinds[btn] == RESTART) restartProgramme();
            else if (ok && kinds[btn] == REPLAY) openReplayPopup();
            else if (ok) openPopup(kinds[btn]);
            if (mode == 1) overlay.setControls(true, btn);
        } else if (mode == 2) {
            if (code == KeyEvent.KEYCODE_DPAD_UP) sel = Math.max(0, sel - 1);
            else if (code == KeyEvent.KEYCODE_DPAD_DOWN) sel = Math.min(opts.size() - 1, sel + 1);
            else if (ok) choose(sel);
            if (mode == 2) overlay.setSelected(sel);
        }
    }

    private static String when(long ms) {
        Calendar now = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        int days = (int) ((startOfDay(now) - startOfDay(t)) / 86400000L);
        String hm = Epg.clock(ms);
        if (days <= 0) return hm;
        if (days == 1) return "Hier " + hm;
        String d = new java.text.SimpleDateFormat("EEE", Locale.FRENCH).format(new java.util.Date(ms));
        return d.substring(0, 1).toUpperCase(Locale.FRENCH) + d.substring(1) + " " + hm;
    }

    private static long startOfDay(Calendar c) {
        Calendar d = (Calendar) c.clone();
        d.set(Calendar.HOUR_OF_DAY, 12);   // noon: a change of hour never moves the day
        d.set(Calendar.MINUTE, 0);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        return d.getTimeInMillis();
    }

    /** The popup of the programmes already broadcast, newest first; the one being replayed is ticked. */
    private void openReplayPopup() {
        final Channel c = list.get(pos);
        final int at = pos;
        overlay.setCenter("Chargement du guide…");
        Library.background(new Runnable() {
            @Override public void run() {
                // The server's own list of what it can replay first; the TV guide's past programmes when it gives none.
                List<Epg.Prog> got = Xtream.archive(Source.fromPrefs(), c, c.archiveDays());
                if (got.isEmpty() && Epg.on()) got = Epg.past(PlayerActivity.this, c.epgId, c.archiveDays());
                final List<Epg.Prog> found = got;
                Library.ui(new Runnable() {
                    @Override public void run() {
                        if (player == null || pos != at || mode != 1) return;
                        overlay.setCenter(null);
                        if (found.isEmpty()) {
                            android.widget.Toast.makeText(PlayerActivity.this, Epg.on()
                                    ? "Aucun programme à rejouer pour cette chaîne"
                                    : "Aucun programme à rejouer (activer le guide TV dans les réglages tvOS, IPTV, Contenu, peut aider)", android.widget.Toast.LENGTH_LONG).show();
                            return;
                        }
                        progs = found;
                        String[] labels = new String[found.size()];
                        boolean[] checked = new boolean[found.size()];
                        sel = 0;
                        opts.clear();
                        for (int i = 0; i < labels.length; i++) {
                            Epg.Prog g = found.get(i);
                            labels[i] = when(g.start) + "  " + g.title;
                            checked[i] = replay != null && replay.start == g.start;
                            if (checked[i]) sel = i;
                            opts.add(new Opt(labels[i], null, i, checked[i]));
                        }
                        mode = 2;
                        overlay.showPopup("Replay", replay != null ? "En replay" : "En direct", labels, checked, sel);
                    }
                });
            }
        });
    }

    /** Plays a programme again from its start; the server's time zone is asked first (replay times are in it). */
    private void startReplay(final Epg.Prog p) {
        if (player == null) return;
        final Channel c = list.get(pos);
        final int at = pos;
        replay = p;
        failed = false;
        retries = 0;
        mode = 1;
        overlay.hidePopup();
        closeControls(false);
        baseSub = "Replay · " + Epg.clock(p.start) + " " + p.title;
        curCount = "";
        showInfo();
        overlay.setCenter("Chargement…");
        flashBanner();
        overlay.setVod(true);                 // the banner with the progress bar, as for a film
        overlay.setButtons(new int[] {RESTART, REPLAY, LIVE, AUDIO, SUBS});
        pendingAbs = -1;
        loadReplay(p.start);
    }

    /** Starts the replay stream of the programme being replayed at a place (epoch ms); the server counts in minutes. */
    private void loadReplay(final long from) {
        final Channel c = list.get(pos);
        final int at = pos;
        final Epg.Prog p = replay;
        if (p == null) return;
        Library.background(new Runnable() {
            @Override public void run() {
                String zone = Prefs.get("srvtz", "");
                if (zone.isEmpty()) {
                    String z = Xtream.serverZone(Source.fromPrefs());
                    if (z != null) {
                        zone = z;
                        Prefs.put("srvtz", z);
                    }
                }
                final String url = Xtream.timeshift(c, from, p.stop, zone.isEmpty() ? null : zone);
                Library.ui(new Runnable() {
                    @Override public void run() {
                        if (player == null || pos != at || replay != p) return;
                        if (url == null) {
                            failed = true;
                            overlay.setCenter("Replay impossible pour cette chaîne");
                            return;
                        }
                        streamFrom = from - from % 60000L;
                        player.setMediaItem(MediaItem.fromUri(url));
                        player.prepare();
                        player.setPlayWhenReady(true);
                    }
                });
            }
        });
    }

    /** Left / Right in a replay: the place moves at once on the bar, and the stream is asked again a moment after the last key. */
    private void replaySeek(long by) {
        if (player == null || replay == null) return;
        long base = pendingAbs >= 0 ? pendingAbs : streamFrom + player.getCurrentPosition();
        long last = Math.min(replay.stop, System.currentTimeMillis()) - 5000L;
        long t = Math.max(replay.start, Math.min(base + by, Math.max(replay.start, last)));
        pendingAbs = t;
        overlay.setProgress(t - replay.start, replay.stop - replay.start);
        flashBanner();
        handler.removeCallbacks(applySeek);
        handler.postDelayed(applySeek, 800);
    }

    private void applyReplaySeek() {
        long abs = pendingAbs;
        pendingAbs = -1;
        if (abs < 0 || player == null || replay == null) return;
        long inStream = abs - streamFrom;
        long known = player.getDuration();
        if (player.isCurrentMediaItemSeekable() && known > 0 && inStream >= 0 && inStream < known) {
            player.seekTo(inStream);
        } else {
            overlay.setCenter("Chargement…");
            loadReplay(abs);
        }
    }

    /** The programme on now (or the one being replayed) again from its first minute. */
    private void restartProgramme() {
        if (replay != null) {
            startReplay(replay);
            return;
        }
        Channel c = list.get(pos);
        Epg.Prog n = Epg.on() ? Epg.now(c.epgId) : null;
        if (n != null) {
            startReplay(n);
            return;
        }
        // Not in the guide: the server's own list, the newest programme begun.
        final int at = pos;
        mode = 0;
        closeControls(false);
        overlay.setCenter("Chargement…");
        Library.background(new Runnable() {
            @Override public void run() {
                final List<Epg.Prog> got = Xtream.archive(Source.fromPrefs(), list.get(at), list.get(at).archiveDays());
                Library.ui(new Runnable() {
                    @Override public void run() {
                        if (player == null || pos != at) return;
                        overlay.setCenter(null);
                        if (got.isEmpty()) {
                            android.widget.Toast.makeText(PlayerActivity.this,
                                    "Début du programme introuvable : activez le guide TV (réglages tvOS, IPTV, Contenu)", android.widget.Toast.LENGTH_LONG).show();
                        } else {
                            startReplay(got.get(0));
                        }
                    }
                });
            }
        });
    }

    private void backToLive() {
        replay = null;
        play(pos);
    }

    private static String nameOf(Format f, int n, boolean audio) {
        String s;
        if (f.label != null && !f.label.isEmpty()) {
            s = f.label;
        } else if (f.language != null && !f.language.isEmpty() && !f.language.equals("und")) {
            s = Locale.forLanguageTag(f.language).getDisplayLanguage(Locale.FRENCH);
            if (s.isEmpty()) s = f.language;
            s = s.substring(0, 1).toUpperCase(Locale.FRENCH) + s.substring(1);
        } else {
            s = (audio ? "Piste " : "Sous-titres ") + n;
        }
        if (audio && f.channelCount > 2) s += " " + (f.channelCount - 1) + ".1";
        return s;
    }

    private void openPopup(int which) {
        if (player == null) return;
        boolean audio = which == AUDIO;
        int type = audio ? C.TRACK_TYPE_AUDIO : C.TRACK_TYPE_TEXT;
        opts.clear();
        if (!audio) opts.add(new Opt("Désactivés", null, 0, false));
        boolean any = false;
        int n = 0;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                n++;
                boolean on = g.isTrackSelected(i);
                any |= on;
                opts.add(new Opt(nameOf(g.getTrackFormat(i), n, audio), g.getMediaTrackGroup(), i, on));
            }
        }
        if (!audio) opts.get(0).on = !any;
        if (opts.isEmpty()) opts.add(new Opt("Aucune piste", null, 0, true));
        String[] labels = new String[opts.size()];
        boolean[] checked = new boolean[opts.size()];
        sel = 0;
        String right = "";
        for (int i = 0; i < labels.length; i++) {
            labels[i] = opts.get(i).label;
            checked[i] = opts.get(i).on;
            if (checked[i]) {
                sel = i;
                right = labels[i];
            }
        }
        mode = 2;
        overlay.showPopup(audio ? "Audio" : "Sous-titres", right, labels, checked, sel);
    }

    private void choose(int i) {
        Opt o = opts.get(i);
        if (kinds[btn] == REPLAY) {
            if (i < progs.size()) startReplay(progs.get(i));
            return;
        }
        boolean audio = kinds[btn] == AUDIO;
        if (player != null && (o.group != null || (!audio && o.label.equals("Désactivés")))) {
            TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
            if (audio) {
                b.setOverrideForType(new TrackSelectionOverride(o.group, o.index));
            } else if (o.group == null) {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
                overlay.setCaption("");
            } else {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
                b.setOverrideForType(new TrackSelectionOverride(o.group, o.index));
            }
            player.setTrackSelectionParameters(b.build());
        }
        mode = 1;
        overlay.hidePopup();
    }
}
