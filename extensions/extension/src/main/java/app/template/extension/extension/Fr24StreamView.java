package app.template.extension.extension;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Replaces the photo carousel of airports that have a live stream with a Live and a Photos tab.
 * The stream plays in YouTube's own embedded player, unmodified, and only loads after a tap.
 */
@SuppressLint({"ViewConstructor", "SetJavaScriptEnabled"})
public final class Fr24StreamView extends LinearLayout {
    private static final String TAG = "Fr24StreamView";
    private static final int BAR = 0xFF2B2B2B;
    private static final int ACCENT = 0xFFF8C023;
    private static final ExecutorService loader = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> bitmaps = new LruCache<>(8);

    /** The one floating player, kept while the airport panel is closed. */
    private static FrameLayout floating;
    private static WebView floatingPlayer;

    private final FrameLayout stage;
    private final ImageView picture;
    private final TextView play;
    private final TextView caption;
    private final TextView liveTab;
    private final TextView photosTab;
    private final TextView popOut;
    private final TextView youTube;
    private final TextView audio;

    private String airport;
    private String video;
    private List<String[]> photos = new ArrayList<>();
    private int photo;
    private boolean live = true;
    private WebView player;

    public Fr24StreamView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setBackgroundColor(Color.BLACK);

        stage = new FrameLayout(context);
        picture = new ImageView(context);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        stage.addView(picture, fill());

        play = label("\u25B6", 26);
        GradientDrawable red = new GradientDrawable();
        red.setColor(0xFFE62117);
        red.setCornerRadius(dp(12));
        play.setBackground(red);
        play.setPadding(dp(24), dp(8), dp(22), dp(8));
        play.setContentDescription("Play live stream");
        play.setOnClickListener(v -> startPlayer());
        stage.addView(play, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        caption = label("", 12);
        caption.setShadowLayer(4, 0, 0, Color.BLACK);
        stage.addView(caption, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
        installSwipe();
        addView(stage, new LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(context);
        bar.setBackgroundColor(BAR);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        liveTab = tab(bar, "", v -> {
            if (video != null) {
                select(true);
            } else {
                chooseCamera();
            }
        });
        if (Fr24Cameras.isEnabled()) {
            liveTab.setOnLongClickListener(v -> {
                chooseCamera();
                return true;
            });
        }
        liveTab.setPadding(dp(12), dp(4), dp(8), dp(4));
        photosTab = tab(bar, "Photos", v -> select(false));
        bar.addView(new View(context), new LayoutParams(0, 1, 1));
        popOut = tab(bar, "Pop out", v -> popOut());
        youTube = tab(bar, "YouTube \u2197", v -> openExternally(watchUrl()));
        audio = tab(bar, "ATC", v -> {
            Activity activity = activityOf(getContext());
            if (activity != null) {
                Fr24AirportAudio.toggle(activity, airport);
            }
        });
        audio.setOnLongClickListener(v -> {
            Activity activity = activityOf(getContext());
            if (activity != null) {
                Fr24ListDialog.choose(activity, Fr24AirportAudio.KIND, airport);
            }
            return true;
        });
        audio.setVisibility(Fr24AirportAudio.isEnabled() ? VISIBLE : GONE);
        addView(bar, new LayoutParams(-1, dp(44)));
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (MeasureSpec.getMode(heightSpec) != MeasureSpec.EXACTLY) {
            int wanted = MeasureSpec.getSize(widthSpec) * 9 / 16 + dp(44);
            if (MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) {
                wanted = Math.min(wanted, MeasureSpec.getSize(heightSpec));
            }
            heightSpec = MeasureSpec.makeMeasureSpec(wanted, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    /** Called on every recomposition, so it must do nothing when nothing changed. */
    void show(String newAirport, List<String[]> newPhotos) {
        String newVideo = Fr24AirportStreams.videoOf(newAirport);
        boolean sameAirport = newAirport == null ? airport == null : newAirport.equals(airport);
        boolean sameVideo = newVideo == null ? video == null : newVideo.equals(video);
        if (sameAirport && sameVideo && newPhotos.size() == photos.size()) {
            return;
        }
        if (!sameVideo) {
            stopPlayer();
        }
        airport = newAirport;
        video = newVideo;
        photos = newPhotos;
        photo = 0;
        // The trailing space keeps low density screens from cutting off the last letter.
        liveTab.setText((video == null ? "+ Live" : "\u25CF Live") + "\u00A0");
        liveTab.setVisibility(video == null && !Fr24Cameras.isEnabled() ? GONE : VISIBLE);
        youTube.setVisibility(video == null ? GONE : VISIBLE);
        select(video != null && (live || !sameAirport));
        markAudio();
    }

    private void chooseCamera() {
        Activity activity = activityOf(getContext());
        if (activity != null) {
            Fr24ListDialog.choose(activity, Fr24Cameras.KIND, airport);
        }
    }

    /** The user picked, changed, removed or restored a camera. */
    private void cameraChanged(boolean play) {
        String before = video;
        show(airport, photos);
        if (play && video != null) {
            select(true);
            if (!video.equals(before)) {
                startPlayer();
            }
        }
    }

    private void markAudio() {
        audio.setTextColor(Fr24AirportAudio.isPlaying(airport) ? ACCENT : Color.WHITE);
    }

    private void select(boolean showLive) {
        live = showLive;
        if (!live) {
            stopPlayer();
        }
        liveTab.setTextColor(live ? ACCENT : Color.WHITE);
        photosTab.setTextColor(live ? Color.WHITE : ACCENT);
        popOut.setVisibility(live ? VISIBLE : GONE);
        play.setVisibility(live && player == null ? VISIBLE : GONE);
        if (live) {
            caption.setText("");
            load("https://i.ytimg.com/vi/" + video + "/hqdefault.jpg");
        } else {
            showPhoto();
        }
    }

    private void showPhoto() {
        if (photos.isEmpty()) {
            picture.setImageDrawable(null);
            return;
        }
        String[] current = photos.get(photo);
        String credit = current[1] == null ? "" : "\u00A9 " + current[1] + "   ";
        caption.setText(credit + (photo + 1) + "/" + photos.size());
        load(current[0]);
    }

    /** Swipe sideways to change photo; tap to open its page. Vertical drags stay with the panel. */
    @SuppressLint("ClickableViewAccessibility")
    private void installSwipe() {
        final float[] down = new float[2];
        picture.setOnTouchListener((view, event) -> {
            if (live) {
                return false;
            }
            float dx = event.getX() - down[0];
            float dy = event.getY() - down[1];
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = event.getX();
                    down[1] = event.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(dx) > dp(12) && Math.abs(dx) > Math.abs(dy)) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (photos.isEmpty()) {
                        return true;
                    }
                    if (Math.abs(dx) > dp(40)) {
                        photo = (photo + (dx < 0 ? 1 : photos.size() - 1)) % photos.size();
                        showPhoto();
                    } else if (Math.abs(dx) < dp(8) && Math.abs(dy) < dp(8)) {
                        openExternally(photos.get(photo)[2]);
                    }
                    return true;
                default:
                    return true;
            }
        });
    }

    private void load(final String url) {
        picture.setTag(url);
        Bitmap cached = bitmaps.get(url);
        picture.setImageBitmap(cached);
        if (cached != null) {
            return;
        }
        loader.execute(() -> {
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(10_000);
                connection.setReadTimeout(10_000);
                final Bitmap bitmap;
                try (InputStream in = connection.getInputStream()) {
                    bitmap = BitmapFactory.decodeStream(in);
                } finally {
                    connection.disconnect();
                }
                if (bitmap != null) {
                    bitmaps.put(url, bitmap);
                    picture.post(() -> {
                        if (url.equals(picture.getTag())) {
                            picture.setImageBitmap(bitmap);
                        }
                    });
                }
            } catch (Throwable t) {
                Log.i(TAG, "Image not loaded: " + t);
            }
        });
    }

    // ── player ─────────────────────────────────────────────────────────────────────

    private void startPlayer() {
        if (player != null || video == null) {
            return;
        }
        closeFloating();
        try {
            player = createPlayer(getContext(), video);
            stage.addView(player, fill());
            play.setVisibility(GONE);
        } catch (Throwable t) {
            // No usable WebView on this device: fall back to the YouTube app.
            Log.w(TAG, "Embedded player unavailable", t);
            player = null;
            openExternally(watchUrl());
        }
    }

    private void stopPlayer() {
        if (player != null) {
            WebView old = player;
            player = null;
            destroy(old);
        }
    }

    private static void destroy(WebView view) {
        if (view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
        view.destroy();
    }

    private static WebView createPlayer(Context context, String video) {
        WebView web = new WebView(context);
        web.setBackgroundColor(Color.BLACK);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // Links, including the ones in ads, leave the player page: open them outside.
                if (request.isForMainFrame()) {
                    openExternally(view.getContext(), request.getUrl().toString());
                    return true;
                }
                return false;
            }
        });
        web.setWebChromeClient(new FullscreenClient(activityOf(context)));
        // YouTube rejects embeds without a referrer; for apps it asks for the package name.
        String origin = "https://" + context.getPackageName();
        web.loadDataWithBaseURL(origin + "/",
            "<!DOCTYPE html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<meta name=referrer content=strict-origin-when-cross-origin>"
                + "<style>html,body,iframe{margin:0;border:0;width:100%;height:100%;background:#000;overflow:hidden}"
                + "</style></head><body><iframe src='https://www.youtube.com/embed/" + video
                + "?autoplay=1&playsinline=1&origin=" + origin + "' allow='autoplay;encrypted-media;fullscreen'"
                + " allowfullscreen></iframe></body></html>",
            "text/html", "utf-8", null);
        return web;
    }

    private static final class FullscreenClient extends WebChromeClient {
        private final Activity activity;
        private View custom;
        private CustomViewCallback callback;

        FullscreenClient(Activity activity) {
            this.activity = activity;
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback newCallback) {
            if (activity == null || custom != null) {
                newCallback.onCustomViewHidden();
                return;
            }
            custom = view;
            callback = newCallback;
            view.setBackgroundColor(Color.BLACK);
            ((ViewGroup) activity.getWindow().getDecorView()).addView(view, fill());
        }

        @Override
        public void onHideCustomView() {
            if (custom != null) {
                ((ViewGroup) activity.getWindow().getDecorView()).removeView(custom);
                custom = null;
                callback.onCustomViewHidden();
            }
        }
    }

    // ── floating player ────────────────────────────────────────────────────────────

    @SuppressLint("ClickableViewAccessibility")
    private void popOut() {
        final Activity activity = activityOf(getContext());
        if (activity == null || video == null) {
            return;
        }
        startPlayer();
        if (player == null) {
            return;
        }
        WebView moving = player;
        player = null;
        stage.removeView(moving);
        play.setVisibility(VISIBLE);

        final FrameLayout window = new FrameLayout(activity) {
            @Override
            protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(visibility);
                pauseWhenHidden(floatingPlayer, visibility);
            }
        };
        window.setBackgroundColor(BAR);
        window.setElevation(dp(12));
        int width = Math.min(dp(300), activity.getResources().getDisplayMetrics().widthPixels * 3 / 4);
        final int header = dp(48);
        FrameLayout.LayoutParams body = new FrameLayout.LayoutParams(-1, -1);
        body.topMargin = header;
        window.addView(moving, body);

        LinearLayout handle = new LinearLayout(activity);
        handle.setOrientation(VERTICAL);
        handle.setGravity(Gravity.CENTER_VERTICAL);
        handle.setPadding(0, 0, dp(48), 0);
        handle.addView(headerLine(Fr24AirportStreams.nameOf(airport), 13));
        handle.addView(headerLine(Fr24AirportStreams.codesOf(airport), 11));
        window.addView(handle, new FrameLayout.LayoutParams(-1, header));
        TextView close = label("\u2715", 16);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close live stream");
        close.setOnClickListener(v -> closeFloating());
        window.addView(close, new FrameLayout.LayoutParams(dp(48), header, Gravity.END));

        final float[] grab = new float[2];
        handle.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                grab[0] = window.getX() - event.getRawX();
                grab[1] = window.getY() - event.getRawY();
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                View root = (View) window.getParent();
                window.setX(clamp(event.getRawX() + grab[0], root.getWidth() - window.getWidth()));
                window.setY(clamp(event.getRawY() + grab[1], root.getHeight() - window.getHeight()));
            }
            return true;
        });

        View grip = new Grip(activity);
        grip.setContentDescription("Resize live stream");
        window.addView(grip, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.BOTTOM | Gravity.END));
        final float[] start = new float[2];
        grip.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                start[0] = event.getRawX();
                start[1] = window.getWidth();
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                View root = (View) window.getParent();
                // Follows the finger sideways, keeps 16:9 and stays on the screen.
                float widest = Math.min(root.getWidth() - window.getX(),
                    (root.getHeight() - window.getY() - header) * 16 / 9);
                float wanted = start[1] + event.getRawX() - start[0];
                ViewGroup.LayoutParams size = window.getLayoutParams();
                size.width = Math.round(Math.max(dp(200), Math.min(wanted, widest)));
                size.height = size.width * 9 / 16 + header;
                window.setLayoutParams(size);
            }
            return true;
        });

        FrameLayout.LayoutParams place =
            new FrameLayout.LayoutParams(width, width * 9 / 16 + header, Gravity.TOP | Gravity.START);
        ((ViewGroup) activity.getWindow().getDecorView()).addView(window, place);
        window.setX(dp(12));
        window.setY(dp(96));
        floating = window;
        floatingPlayer = moving;
        window.addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                // The activity went away with the player still open.
                if (floating == window) {
                    view.post(Fr24StreamView::closeFloating);
                }
            }
        });
    }

    private TextView headerLine(String text, int size) {
        TextView line = label(text, size);
        line.setPadding(dp(12), 0, 0, 0);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        return line;
    }

    /** Diagonal lines in the bottom right corner. */
    private static final class Grip extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Grip(Context context) {
            super(context);
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(getResources().getDisplayMetrics().density * 1.5f);
            paint.setShadowLayer(3, 0, 0, Color.BLACK);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float edge = getWidth() * 0.9f;
            for (int i = 1; i <= 3; i++) {
                float length = getWidth() * 0.15f * i;
                canvas.drawLine(edge - length, edge, edge, edge - length, paint);
            }
        }
    }

    private static float clamp(float value, int max) {
        return Math.max(0, Math.min(value, Math.max(0, max)));
    }

    private static void closeFloating() {
        FrameLayout window = floating;
        WebView web = floatingPlayer;
        floating = null;
        floatingPlayer = null;
        if (web != null) {
            destroy(web);
        }
        if (window != null && window.getParent() instanceof ViewGroup) {
            ((ViewGroup) window.getParent()).removeView(window);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Fr24AirportAudio.setListener(this::markAudio);
        Fr24Cameras.setListener(this::cameraChanged);
        markAudio();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPlayer();
        play.setVisibility(live ? VISIBLE : GONE);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        pauseWhenHidden(player, visibility);
    }

    /** Leaving the app must not leave the stream playing in the background. */
    private static void pauseWhenHidden(WebView web, int visibility) {
        if (web == null) {
            return;
        }
        if (visibility == VISIBLE) {
            web.onResume();
        } else {
            web.onPause();
        }
    }

    // ── helpers ────────────────────────────────────────────────────────────────────

    private String watchUrl() {
        return "https://www.youtube.com/watch?v=" + video;
    }

    private void openExternally(String url) {
        openExternally(getContext(), url);
    }

    private static void openExternally(Context context, String url) {
        if (url == null || !url.startsWith("https://")) {
            return;
        }
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.w(TAG, "Nothing can open " + url, t);
        }
    }

    private static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                return (Activity) context;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    private TextView tab(LinearLayout bar, String text, OnClickListener listener) {
        TextView view = label(text, 13);
        view.setGravity(Gravity.CENTER);
        view.setOnClickListener(listener);
        bar.addView(view, new LayoutParams(-2, -1));
        return view;
    }

    private TextView label(String text, int size) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(Color.WHITE);
        view.setPadding(dp(12), dp(4), dp(12), dp(4));
        return view;
    }

    private static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(-1, -1);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
