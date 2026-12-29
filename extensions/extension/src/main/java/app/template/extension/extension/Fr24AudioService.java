package app.template.extension.extension;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/** Keeps airport audio playing with the app in the background, with a button to stop it. */
public final class Fr24AudioService extends Service {
    private static final String TAG = "Fr24AudioService";
    private static final String CHANNEL = "fr24_airport_audio";
    private static final String STOP = "app.template.extension.STOP_AUDIO";
    private static final int ID = 0x46523234;

    private static Fr24AudioService running;

    private WifiManager.WifiLock wifi;
    private MediaSession session;
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            Fr24AirportAudio.stop();
        }
    };

    /** Called when a stream is started, which only happens with the app on screen. */
    static void start(Context context) {
        try {
            context.startService(new Intent(context, Fr24AudioService.class));
        } catch (Throwable t) {
            Log.w(TAG, "Audio will not survive leaving the app", t);
        }
    }

    static void update() {
        if (running != null) {
            running.getSystemService(NotificationManager.class).notify(ID, running.build());
        }
    }

    static void end(Context context) {
        if (context != null) {
            context.stopService(new Intent(context, Fr24AudioService.class));
        }
    }

    /** The session puts the controls on the lock screen and answers headset buttons. */
    @Override
    public void onCreate() {
        super.onCreate();
        session = new MediaSession(this, TAG);
        session.setCallback(new MediaSession.Callback() {
            // A live stream cannot be paused, so both buttons end it.
            @Override
            public void onPause() {
                Fr24AirportAudio.stop();
            }

            @Override
            public void onStop() {
                Fr24AirportAudio.stop();
            }
        });
    }

    private void describe() {
        session.setMetadata(new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, Fr24AirportAudio.title())
            .putString(MediaMetadata.METADATA_KEY_ARTIST, Fr24AirportAudio.state())
            .putLong(MediaMetadata.METADATA_KEY_DURATION, -1)
            .build());
        session.setPlaybackState(new PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .setActions(PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
            .build());
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction()) || !Fr24AirportAudio.isActive()) {
            Fr24AirportAudio.stop();
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(ID, build());
            }
        } catch (Throwable t) {
            Log.w(TAG, "Audio will not survive leaving the app", t);
        }
        if (running == null) {
            running = this;
            IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(unplugged, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(unplugged, filter);
            }
            // A receiver at home is reached over Wi-Fi, which otherwise sleeps with the screen.
            wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE))
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, TAG);
            wifi.setReferenceCounted(false);
            wifi.acquire();
        }
        return START_NOT_STICKY;
    }

    private Notification build() {
        describe();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "Airport audio", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
            new Intent(this, Fr24AudioService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(Fr24AirportAudio.title())
            .setContentText(Fr24AirportAudio.state())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(new Notification.Action.Builder(
                Icon.createWithResource("android", android.R.drawable.ic_media_pause), "Stop", stop).build())
            .setStyle(new Notification.MediaStyle()
                .setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0));
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) {
            builder.setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        }
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return builder.build();
    }

    /** Swiping the app away means the user is done with it. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Fr24AirportAudio.stop();
    }

    @Override
    public void onDestroy() {
        if (running == this) {
            running = null;
            unregisterReceiver(unplugged);
            wifi.release();
        }
        session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
