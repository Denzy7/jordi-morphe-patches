package app.template.extension.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/** Saves local bookmarks, audio streams and cameras to a file and adds them back from it. */
public final class Fr24Backup {
    private static final String TAG = "Fr24Backup";
    private static final String FORMAT = "fr24-morphe-backup";
    private static final int LIMIT = 5 << 20;

    private Fr24Backup() {
    }

    static void menu(Activity activity) {
        new AlertDialog.Builder(new ContextThemeWrapper(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert))
            .setTitle("Backup")
            .setMessage("Saves your local bookmarks, audio streams and cameras to a file. Restoring adds what is "
                + "missing and keeps what you have. The file is not encrypted, so keep it private if an address "
                + "contains a password.")
            .setPositiveButton("Save", (d, which) -> Picker.open(activity, true))
            .setNeutralButton("Restore", (d, which) -> Picker.open(activity, false))
            .setNegativeButton("Cancel", null)
            .show();
    }

    /** Receives the result of the system file picker without touching the app's activity. */
    @SuppressWarnings("deprecation")
    public static final class Picker extends Fragment {
        private static final int SAVE = 1;
        private static final int RESTORE = 2;

        static void open(Activity activity, boolean save) {
            Picker picker = new Picker();
            activity.getFragmentManager().beginTransaction().add(picker, TAG).commitAllowingStateLoss();
            activity.getFragmentManager().executePendingTransactions();
            Intent intent = new Intent(save ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
            if (save) {
                String day = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
                intent.setType("application/json").putExtra(Intent.EXTRA_TITLE, "fr24-backup-" + day + ".json");
            } else {
                // Some file apps do not know the JSON type.
                intent.setType("*/*");
            }
            try {
                picker.startActivityForResult(intent, save ? SAVE : RESTORE);
            } catch (Throwable t) {
                Log.w(TAG, "No file picker", t);
                Toast.makeText(activity, "This phone has no file picker", Toast.LENGTH_LONG).show();
            }
        }

        @Override
        public void onCreate(Bundle state) {
            super.onCreate(state);
            setRetainInstance(true);
        }

        @Override
        public void onActivityResult(int request, int result, Intent data) {
            Activity activity = getActivity();
            Uri file = data == null ? null : data.getData();
            if (activity != null && result == Activity.RESULT_OK && file != null) {
                Context context = activity.getApplicationContext();
                new Thread(() -> {
                    String message;
                    try {
                        message = request == SAVE ? save(context, file) : restore(context, file);
                    } catch (UnreadableException e) {
                        Log.w(TAG, "Backup failed", e);
                        message = "Android could not open this file. Try picking it from Downloads or Recent";
                    } catch (Throwable t) {
                        Log.w(TAG, "Backup failed", t);
                        message = request == SAVE ? "The backup could not be saved" : "This is not a usable backup file";
                    }
                    final String text = message;
                    Log.i(TAG, text);
                    activity.runOnUiThread(() -> {
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show();
                        if (request == RESTORE) {
                            Fr24Cameras.changed(false);
                        }
                    });
                }, "fr24-backup").start();
            }
            if (getFragmentManager() != null) {
                getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
            }
        }
    }

    private static String save(Context context, Uri file) throws Exception {
        JSONObject root = new JSONObject().put("format", FORMAT).put("version", 1);
        JSONObject bookmarks = Fr24Bookmarks.exportStore();
        if (bookmarks != null) {
            root.put("bookmarks", bookmarks);
        }
        root.put("audio", lists(context, Fr24AirportAudio.PREFS));
        root.put("cameras", lists(context, Fr24Cameras.PREFS));
        try (OutputStream out = context.getContentResolver().openOutputStream(file, "wt")) {
            out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        return "Backup saved";
    }

    private static JSONObject lists(Context context, String prefs) throws Exception {
        JSONObject out = new JSONObject();
        for (String airport : context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getAll().keySet()) {
            JSONArray items = new JSONArray();
            for (Fr24SavedList.Item item : new Fr24SavedList(context, prefs, airport).items) {
                items.put(new JSONObject().put("name", item.name).put("url", item.url));
            }
            out.put(airport, items);
        }
        return out;
    }

    private static String restore(Context context, Uri file) throws Exception {
        JSONObject root = new JSONObject(read(context, file));
        if (!FORMAT.equals(root.optString("format"))) {
            throw new IllegalArgumentException("Not a backup");
        }
        JSONObject bookmarks = root.optJSONObject("bookmarks");
        int marks = bookmarks == null ? 0 : Fr24Bookmarks.importStore(bookmarks);
        int audio = add(context, root.optJSONObject("audio"), Fr24AirportAudio.KIND);
        int cameras = add(context, root.optJSONObject("cameras"), Fr24Cameras.KIND);
        Fr24Cameras.load(context);
        return "Restored. New bookmarks: " + marks + ", audio streams: " + audio + ", cameras: " + cameras;
    }

    private static String read(Context context, Uri file) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = open(context, file)) {
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1; ) {
                bytes.write(buffer, 0, n);
                if (bytes.size() > LIMIT) {
                    throw new IllegalArgumentException("Too large");
                }
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Some systems, such as Waydroid, crash on opening a stored file for reading only. */
    private static InputStream open(Context context, Uri file) throws UnreadableException {
        try {
            InputStream in = context.getContentResolver().openInputStream(file);
            if (in != null) {
                return in;
            }
        } catch (Exception e) {
            Log.i(TAG, "Not readable, trying another way: " + e);
        }
        try {
            ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(file, "rw");
            if (descriptor != null) {
                return new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
            }
        } catch (Exception e) {
            throw new UnreadableException(e);
        }
        throw new UnreadableException(null);
    }

    private static final class UnreadableException extends IOException {
        UnreadableException(Exception cause) {
            super("The file cannot be opened", cause);
        }
    }

    private static int add(Context context, JSONObject lists, Fr24ListDialog.Kind kind) {
        int added = 0;
        if (lists == null) {
            return 0;
        }
        for (Iterator<String> airports = lists.keys(); airports.hasNext(); ) {
            String airport = airports.next();
            JSONArray items = lists.optJSONArray(airport);
            if (items == null || !airport.matches("[A-Z0-9]{3}")) {
                continue;
            }
            Fr24SavedList list = new Fr24SavedList(context, kind.prefs(), airport);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                String url = item == null ? null : kind.clean(item.optString("url"));
                if (url != null && list.addMissing(item.optString("name"), url)) {
                    added++;
                }
            }
        }
        return added;
    }
}
