package app.template.extension.extension;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.Locale;

/**
 * Plays one audio stream per airport from an address the user enters. No addresses are built in.
 * Everything here runs on the main thread.
 */
public final class Fr24AirportAudio {
    private static final String TAG = "Fr24AirportAudio";
    private static final String PREFS = "fr24_airport_audio";

    private static MediaPlayer player;
    private static Fr24LocalProxy proxy;
    private static Fr24LiveSource source;
    private static String playing;
    private static TextView pill;
    private static Runnable onChange;
    private static boolean watching;

    private Fr24AirportAudio() {
    }

    /** The "Airport audio" patch makes this return true. */
    public static boolean isEnabled() {
        return false;
    }

    static boolean isPlaying(String airport) {
        return airport != null && airport.equals(playing);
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
        String url = prefs(activity).getString(airport, null);
        if (url == null) {
            edit(activity, airport);
        } else {
            play(activity, airport, url);
        }
    }

    /** Long press: change or remove the address. */
    static void edit(Activity activity, String airport) {
        // The dialog's own theme, or the text takes the app's colours and is unreadable.
        Context themed = new ContextThemeWrapper(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        EditText field = new EditText(themed);
        field.setSelectAllOnFocus(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        field.setHint("https://");
        field.setText(prefs(activity).getString(airport, ""));
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        FrameLayout frame = new FrameLayout(activity);
        frame.setPadding(pad, 0, pad, 0);
        frame.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(themed)
            .setTitle("Audio for " + Fr24AirportStreams.nameOf(airport))
            .setMessage("Paste the address of an MP3, AAC or m3u8 stream, for example from your own receiver. "
                + "Hold the ATC button to change it later.")
            .setView(frame)
            .setPositiveButton("Save and play", null)
            .setNeutralButton("Remove", (d, which) -> {
                prefs(activity).edit().remove(airport).apply();
                if (isPlaying(airport)) {
                    stop();
                }
            })
            .setNegativeButton("Cancel", null)
            .create();
        dialog.show();
        // Set here so that a bad address keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String url = field.getText().toString().trim();
            if (parse(url) == null) {
                field.setError("Enter a full http:// or https:// address");
                return;
            }
            prefs(activity).edit().putString(airport, url).apply();
            dialog.dismiss();
            play(activity, airport, url);
        });
    }

    private static URI parse(String url) {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            boolean web = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
            return web && uri.getHost() != null ? uri : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static void play(Activity activity, String airport, String url) {
        stop();
        watch(activity.getApplication());
        MediaPlayer next = new MediaPlayer();
        player = next;
        playing = airport;
        showPill(activity, "Connecting\u2026");
        try {
            URI uri = parse(url);
            if ("http".equalsIgnoreCase(uri.getScheme())) {
                proxy = new Fr24LocalProxy(uri);
                url = proxy.urlFor(uri);
            }
            next.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
            next.setOnPreparedListener(ready -> {
                if (player == ready) {
                    ready.start();
                    showPill(activity, "Playing");
                    Log.i(TAG, "Playing " + airport);
                }
            });
            next.setOnErrorListener((failed, what, extra) -> {
                Log.i(TAG, "Playback failed: " + what + "/" + extra);
                if (player == failed) {
                    fail(activity, airport);
                }
                return true;
            });
            next.setOnCompletionListener(ended -> {
                if (player == ended) {
                    stop();
                    Toast.makeText(activity, "The " + airport + " stream ended", Toast.LENGTH_LONG).show();
                }
            });
            open(activity, airport, next, url);
        } catch (Throwable t) {
            Log.w(TAG, "Playback failed", t);
            fail(activity, airport);
        }
        changed();
    }

    /** Connects off the main thread. HLS needs its address; anything else is fed as it arrives. */
    private static void open(Activity activity, String airport, MediaPlayer target, String url) {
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
                activity.runOnUiThread(() -> {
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
                        fail(activity, airport);
                    }
                });
            } catch (Throwable t) {
                Log.i(TAG, "Not reachable: " + t);
                if (connection != null) {
                    connection.disconnect();
                }
                activity.runOnUiThread(() -> {
                    if (player == target) {
                        fail(activity, airport);
                    }
                });
            }
        }, "fr24-audio-open").start();
    }

    private static void fail(Activity activity, String airport) {
        stop();
        Toast.makeText(activity, "Can't play the " + airport + " stream. Hold ATC to check the address.",
            Toast.LENGTH_LONG).show();
    }

    static void stop() {
        MediaPlayer old = player;
        player = null;
        playing = null;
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
        if (pill != null && pill.getParent() instanceof ViewGroup) {
            ((ViewGroup) pill.getParent()).removeView(pill);
        }
        pill = null;
        changed();
    }

    private static void changed() {
        if (onChange != null) {
            onChange.run();
        }
    }

    /** A live stream has nothing to resume, so leaving the app stops it. */
    private static void watch(Application application) {
        if (watching) {
            return;
        }
        watching = true;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityStopped(Activity activity) {
                if (pill != null && pill.getContext() == activity && !activity.isChangingConfigurations()) {
                    stop();
                }
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                if (pill != null && pill.getContext() == activity) {
                    stop();
                }
            }

            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityResumed(Activity activity) { }
            @Override public void onActivityPaused(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        });
    }

    /** Small label over the map: drag to move, tap to stop. Works with the panel closed. */
    @SuppressLint("ClickableViewAccessibility")
    private static void showPill(Activity activity, String state) {
        if (pill == null) {
            float density = activity.getResources().getDisplayMetrics().density;
            TextView view = new TextView(activity);
            view.setTextColor(Color.WHITE);
            view.setTextSize(13);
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
        pill.setText("ATC " + playing + "  \u2022  " + state + "   \u2715");
        pill.setContentDescription("Stop " + playing + " audio");
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
