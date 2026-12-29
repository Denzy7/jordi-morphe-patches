package app.template.extension.extension;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.Locale;

/**
 * Plays audio streams for airports from addresses the user enters. No addresses are built in.
 * Everything here runs on the main thread.
 */
public final class Fr24AirportAudio {
    static final String PREFS = "fr24_airport_audio";
    private static final String TAG = "Fr24AirportAudio";
    private static final int RETRIES = 5;
    private static final long RETRY_DELAY_MS = 3_000;
    private static final long STABLE_MS = 30_000;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static Application app;
    /** The map, while it exists. Audio goes on without it. */
    private static Activity map;
    private static MediaPlayer player;
    private static Fr24LocalProxy proxy;
    private static Fr24LiveSource source;
    private static String playing;
    private static Fr24SavedList.Item current;
    private static String state = "";
    private static int failures;
    private static long startedAt;
    private static boolean muted;
    private static TextView pill;
    private static Runnable onChange;

    private Fr24AirportAudio() {
    }

    /** The "Airport audio" patch makes this return true. */
    public static boolean isEnabled() {
        return false;
    }

    static boolean isActive() {
        return playing != null;
    }

    static boolean isPlaying(String airport) {
        return airport != null && airport.equals(playing);
    }

    static String title() {
        return current == null || current.name.isEmpty() ? "ATC " + playing : current.name;
    }

    static String state() {
        return state;
    }

    /** The visible airport panel; told when playback starts or stops. */
    static void setListener(Runnable listener) {
        onChange = listener;
    }

    /** Tap: play or stop, or ask for an address first. */
    static void toggle(Activity activity, String airport) {
        if (isPlaying(airport)) {
            stop();
            return;
        }
        Fr24SavedList.Item item = new Fr24SavedList(activity, PREFS, airport).current();
        if (item == null) {
            Fr24ListDialog.edit(activity, KIND, airport, null);
        } else {
            play(activity, airport, item);
        }
    }

    static final Fr24ListDialog.Kind KIND = new Fr24ListDialog.Kind() {
        @Override public String prefs() {
            return PREFS;
        }

        @Override public String title() {
            return "Audio";
        }

        @Override public String nameHint() {
            return "Name, for example Tower";
        }

        @Override public String help() {
            return "Paste the address of an MP3, AAC or m3u8 stream, for example from your own receiver. "
                + "Hold the ATC button to see your saved streams.";
        }

        @Override public String error() {
            return "Enter a full http:// or https:// address";
        }

        @Override public String clean(String address) {
            return Fr24SavedList.parse(address) == null ? null : address;
        }

        @Override public Fr24SavedList.Item builtIn(String airport) {
            return null;
        }

        @Override public void use(Activity activity, String airport, Fr24SavedList.Item item) {
            play(activity, airport, item);
        }

        @Override public boolean isInUse(String airport, Fr24SavedList.Item item) {
            return isPlaying(airport) && item.url.equals(current.url);
        }

        @Override public void removed(String airport, Fr24SavedList.Item item) {
            if (isInUse(airport, item)) {
                stop();
            }
        }
    };

    private static void play(Activity activity, String airport, Fr24SavedList.Item item) {
        stop();
        watch(activity.getApplication());
        map = activity;
        playing = airport;
        // A copy, so that editing the list does not change what is playing.
        current = new Fr24SavedList.Item(item.name, item.url);
        failures = 0;
        startedAt = 0;
        connect("Connecting\u2026");
        Fr24AudioService.start(app);
        changed();
    }

    private static void connect(String label) {
        MediaPlayer next = new MediaPlayer();
        player = next;
        show(label);
        try {
            String url = current.url;
            URI uri = Fr24SavedList.parse(url);
            if ("http".equalsIgnoreCase(uri.getScheme())) {
                proxy = new Fr24LocalProxy(uri);
                url = proxy.urlFor(uri);
            }
            next.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK);
            next.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
            next.setOnPreparedListener(ready -> {
                if (player == ready) {
                    applyMute();
                    ready.start();
                    startedAt = SystemClock.elapsedRealtime();
                    show("Playing");
                    Log.i(TAG, "Playing " + playing);
                }
            });
            next.setOnErrorListener((failed, what, extra) -> {
                Log.i(TAG, "Playback failed: " + what + "/" + extra);
                lost(failed);
                return true;
            });
            next.setOnCompletionListener(Fr24AirportAudio::lost);
            open(next, url);
        } catch (Throwable t) {
            Log.w(TAG, "Playback failed", t);
            lost(next);
        }
    }

    /** Connects off the main thread. HLS needs its address; anything else is fed as it arrives. */
    private static void open(MediaPlayer target, String url) {
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(15_000);
                connection.setReadTimeout(30_000);
                int status = connection.getResponseCode();
                if (status != 200) {
                    throw new IOException("HTTP " + status);
                }
                String type = String.valueOf(connection.getContentType()).toLowerCase(Locale.ROOT);
                boolean hls = type.contains("mpegurl") || connection.getURL().getPath().endsWith(".m3u8");
                if (hls) {
                    connection.disconnect();
                }
                final HttpURLConnection live = connection;
                main.post(() -> {
                    if (player != target) {
                        new Thread(live::disconnect).start();
                        return;
                    }
                    try {
                        if (hls) {
                            target.setDataSource(url);
                        } else {
                            source = new Fr24LiveSource(live);
                            target.setDataSource(source);
                        }
                        target.prepareAsync();
                    } catch (Throwable t) {
                        Log.w(TAG, "Playback failed", t);
                        lost(target);
                    }
                });
            } catch (Throwable t) {
                Log.i(TAG, "Not reachable: " + t);
                if (connection != null) {
                    connection.disconnect();
                }
                main.post(() -> lost(target));
            }
        }, "fr24-audio-open").start();
    }

    /** A stream that has played is tried again, because mobile connections come and go. */
    private static void lost(MediaPlayer failed) {
        if (player != failed) {
            return;
        }
        release();
        if (startedAt != 0 && SystemClock.elapsedRealtime() - startedAt > STABLE_MS) {
            failures = 0;
        }
        if (startedAt == 0 || ++failures > RETRIES) {
            String name = title();
            stop();
            Toast.makeText(app, "Can't play " + name + ". Hold ATC to check the address.", Toast.LENGTH_LONG).show();
            return;
        }
        Fr24SavedList.Item wanted = current;
        show("Reconnecting\u2026");
        main.postDelayed(() -> {
            if (current == wanted && player == null) {
                connect("Reconnecting\u2026");
            }
        }, RETRY_DELAY_MS);
    }

    private static void release() {
        MediaPlayer old = player;
        player = null;
        if (source != null) {
            // First, so that release does not wait for a blocked read.
            source.close();
            source = null;
        }
        if (old != null) {
            old.release();
        }
        if (proxy != null) {
            proxy.close();
            proxy = null;
        }
    }

    static void stop() {
        if (playing == null) {
            return;
        }
        release();
        playing = null;
        current = null;
        removePill();
        Fr24AudioService.end(app);
        changed();
    }

    private static void changed() {
        if (onChange != null) {
            onChange.run();
        }
    }

    private static void show(String text) {
        state = text;
        showPill();
        Fr24AudioService.update();
    }

    /** Silent while the phone rings or is in a call. */
    private static void applyMute() {
        if (player != null) {
            float volume = muted ? 0f : 1f;
            player.setVolume(volume, volume);
        }
    }

    private static void watch(Application application) {
        if (app != null) {
            return;
        }
        app = application;
        if (Build.VERSION.SDK_INT >= 31) {
            AudioManager audio = app.getSystemService(AudioManager.class);
            muted = audio.getMode() != AudioManager.MODE_NORMAL;
            audio.addOnModeChangedListener(app.getMainExecutor(), mode -> {
                muted = mode != AudioManager.MODE_NORMAL;
                applyMute();
            });
        }
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                // The label belongs to a window, so a recreated map needs a new one.
                if (activity.getClass().getSimpleName().equals("MainActivity") && activity != map) {
                    removePill();
                    map = activity;
                }
                if (activity == map && playing != null) {
                    showPill();
                }
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                if (activity == map) {
                    removePill();
                    map = null;
                }
            }

            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityPaused(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        });
    }

    private static void removePill() {
        if (pill != null && pill.getParent() instanceof ViewGroup) {
            ((ViewGroup) pill.getParent()).removeView(pill);
        }
        pill = null;
    }

    /** Small label over the map: drag to move, tap to stop. Works with the panel closed. */
    @SuppressLint("ClickableViewAccessibility")
    private static void showPill() {
        Activity activity = map;
        if (activity == null) {
            return;
        }
        if (pill == null) {
            float density = activity.getResources().getDisplayMetrics().density;
            TextView view = new TextView(activity);
            view.setTextColor(Color.WHITE);
            view.setTextSize(13);
            view.setSingleLine(true);
            view.setMaxWidth(activity.getResources().getDisplayMetrics().widthPixels * 9 / 10);
            view.setPadding((int) (14 * density), (int) (8 * density), (int) (14 * density), (int) (8 * density));
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(0xFF2B2B2B);
            shape.setCornerRadius(20 * density);
            view.setBackground(shape);
            view.setElevation(12 * density);
            view.setOnClickListener(v -> stop());
            final float[] grab = new float[4];
            view.setOnTouchListener((v, event) -> {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        grab[0] = v.getX() - event.getRawX();
                        grab[1] = v.getY() - event.getRawY();
                        grab[2] = event.getRawX();
                        grab[3] = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        View root = (View) v.getParent();
                        v.setX(Math.max(0, Math.min(event.getRawX() + grab[0], root.getWidth() - v.getWidth())));
                        v.setY(Math.max(0, Math.min(event.getRawY() + grab[1], root.getHeight() - v.getHeight())));
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (Math.hypot(event.getRawX() - grab[2], event.getRawY() - grab[3]) < 8 * density) {
                            v.performClick();
                        }
                        return true;
                    default:
                        return true;
                }
            });
            FrameLayout.LayoutParams place =
                new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            place.bottomMargin = (int) (170 * density);
            ((ViewGroup) activity.getWindow().getDecorView()).addView(view, place);
            pill = view;
        }
        pill.setText(title() + "  \u2022  " + state + "   \u2715");
        pill.setContentDescription("Stop " + playing + " audio");
    }
}
