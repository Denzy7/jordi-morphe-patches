package app.template.extension.extension;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
    private static final String TAG = "Fr24AirportAudio";

    private static MediaPlayer player;
    private static Fr24LocalProxy proxy;
    private static Fr24LiveSource source;
    private static String playing;
    private static String playingUrl;
    private static String playingName;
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
        Fr24AudioList.Item item = new Fr24AudioList(activity, airport).current();
        if (item == null) {
            edit(activity, airport, null);
        } else {
            play(activity, airport, item);
        }
    }

    /** Long press: the saved streams. Tap one to play it, or its pencil to change it. */
    static void choose(Activity activity, String airport) {
        Fr24AudioList list = new Fr24AudioList(activity, airport);
        if (list.items.isEmpty()) {
            edit(activity, airport, null);
            return;
        }
        Context themed = themed(activity);
        LinearLayout rows = new LinearLayout(themed);
        rows.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(themed);
        scroll.addView(rows);
        AlertDialog dialog = new AlertDialog.Builder(themed)
            .setTitle("Audio for " + Fr24AirportStreams.nameOf(airport))
            .setView(scroll)
            .setPositiveButton("Add", (d, which) -> edit(activity, airport, null))
            .setNegativeButton("Close", null)
            .create();
        Fr24AudioList.Item current = list.current();
        for (Fr24AudioList.Item item : list.items) {
            LinearLayout row = new LinearLayout(themed);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(activity, 24), 0, dp(activity, 8), 0);

            LinearLayout texts = new LinearLayout(themed);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(0, dp(activity, 10), 0, dp(activity, 10));
            texts.addView(line(themed, (item == current ? "\u25CF  " : "") + item.title(), 16, 1f));
            if (!item.name.isEmpty()) {
                texts.addView(line(themed, item.url, 12, 0.7f));
            }
            texts.setOnClickListener(v -> {
                dialog.dismiss();
                list.select(item);
                play(activity, airport, item);
            });
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

            TextView pencil = line(themed, "\u270E", 20, 1f);
            pencil.setGravity(Gravity.CENTER);
            pencil.setContentDescription("Edit " + item.title());
            pencil.setOnClickListener(v -> {
                dialog.dismiss();
                edit(activity, airport, item.url);
            });
            row.addView(pencil, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            rows.addView(row);
        }
        dialog.show();
    }

    /** Changes the stream with the given address, or adds one when it is null. */
    private static void edit(Activity activity, String airport, String url) {
        Fr24AudioList list = new Fr24AudioList(activity, airport);
        Fr24AudioList.Item found = null;
        for (Fr24AudioList.Item item : list.items) {
            if (item.url.equals(url)) {
                found = item;
            }
        }
        final Fr24AudioList.Item editing = found;
        Context themed = themed(activity);
        EditText address = field(themed, "https://", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText name = field(themed, "Name, for example Tower",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        if (editing != null) {
            address.setText(editing.url);
            name.setText(editing.name);
        }
        LinearLayout form = new LinearLayout(themed);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(activity, 20), 0, dp(activity, 20), 0);
        form.addView(address);
        form.addView(name);
        AlertDialog.Builder builder = new AlertDialog.Builder(themed)
            .setTitle((editing == null ? "Add audio for " : "Edit audio for ") + airport)
            .setMessage(editing != null ? null : "Paste the address of an MP3, AAC or m3u8 stream, for example "
                + "from your own receiver. Hold the ATC button to see your saved streams.")
            .setView(form)
            .setPositiveButton(editing == null ? "Save and play" : "Save", null)
            .setNegativeButton("Cancel", null);
        if (editing != null) {
            builder.setNeutralButton("Delete", (d, which) -> {
                if (isPlaying(airport) && editing.url.equals(playingUrl)) {
                    stop();
                }
                list.remove(editing);
                if (!list.items.isEmpty()) {
                    choose(activity, airport);
                }
            });
        }
        AlertDialog dialog = builder.create();
        dialog.show();
        // Set here so that a bad address keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String[] pasted = Fr24AudioList.split(address.getText().toString());
            if (Fr24AudioList.parse(pasted[1]) == null) {
                address.setError("Enter a full http:// or https:// address");
                return;
            }
            String label = name.getText().toString().trim();
            boolean wasPlaying = editing != null && isPlaying(airport) && editing.url.equals(playingUrl);
            boolean moved = editing != null && !editing.url.equals(pasted[1]);
            Fr24AudioList.Item saved = list.put(editing, label.isEmpty() ? pasted[0] : label, pasted[1]);
            dialog.dismiss();
            if (editing == null) {
                list.select(saved);
                play(activity, airport, saved);
            } else {
                if (wasPlaying && moved) {
                    play(activity, airport, saved);
                }
                choose(activity, airport);
            }
        });
    }

    /** The dialog's own theme, or its fields take the app's colours and are unreadable. */
    private static Context themed(Activity activity) {
        return new ContextThemeWrapper(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private static EditText field(Context themed, String hint, int type) {
        EditText field = new EditText(themed);
        field.setInputType(type);
        field.setSingleLine(true);
        field.setSelectAllOnFocus(true);
        field.setHint(hint);
        return field;
    }

    private static TextView line(Context themed, String text, int size, float alpha) {
        TextView view = new TextView(themed);
        view.setText(text);
        view.setTextSize(size);
        view.setAlpha(alpha);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        TypedValue colour = new TypedValue();
        themed.getTheme().resolveAttribute(android.R.attr.textColorPrimary, colour, true);
        view.setTextColor(themed.getColorStateList(colour.resourceId));
        return view;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static void play(Activity activity, String airport, Fr24AudioList.Item item) {
        stop();
        String url = item.url;
        watch(activity.getApplication());
        MediaPlayer next = new MediaPlayer();
        player = next;
        playing = airport;
        playingUrl = url;
        playingName = item.name;
        showPill(activity, "Connecting\u2026");
        try {
            URI uri = Fr24AudioList.parse(url);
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
        playingUrl = null;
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
        pill.setText((playingName.isEmpty() ? "ATC " + playing : playingName) + "  \u2022  " + state + "   \u2715");
        pill.setContentDescription("Stop " + playing + " audio");
    }
}
