package app.template.extension.extension;

import android.app.Activity;
import android.content.Context;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** YouTube videos the user adds to airports, next to Flightradar24's own live streams. */
public final class Fr24Cameras {
    static final String PREFS = "fr24_airport_cameras";
    private static final String WATCH = "https://www.youtube.com/watch?v=";
    private static final Pattern LINK = Pattern.compile(
        "^https?://(?:www\\.|m\\.)?(?:youtu\\.be/|youtube\\.com/(?:live/|embed/|shorts/|watch\\?(?:[^#]*&)?v=))([A-Za-z0-9_-]{11})(?:[?&#/].*)?$");

    /** IATA code to the video chosen by the user. Read while drawing, so kept in memory. */
    private static final Map<String, String> chosen = new ConcurrentHashMap<>();
    private static Consumer<Boolean> onChange;

    private Fr24Cameras() {
    }

    /** The "Custom airport cameras" patch makes this return true. */
    public static boolean isEnabled() {
        return false;
    }

    static void load(Context context) {
        if (isEnabled()) {
            chosen.clear();
            for (String airport : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getAll().keySet()) {
                refresh(context, airport);
            }
        }
    }

    static String videoFor(String airport) {
        return chosen.get(airport);
    }

    /** The visible airport panel; told when its camera may have changed, and whether to play it. */
    static void setListener(Consumer<Boolean> listener) {
        onChange = listener;
    }

    private static void refresh(Context context, String airport) {
        Fr24SavedList list = new Fr24SavedList(context, PREFS, airport);
        Fr24SavedList.Item item = list.current();
        boolean ownStream = Fr24AirportStreams.ownVideo(airport) != null;
        if (item == null || (ownStream && !list.isSelected(item.url))) {
            chosen.remove(airport);
        } else {
            chosen.put(airport, item.url.substring(WATCH.length()));
        }
    }

    static final Fr24ListDialog.Kind KIND = new Fr24ListDialog.Kind() {
        @Override public String prefs() {
            return PREFS;
        }

        @Override public String title() {
            return "Camera";
        }

        @Override public String nameHint() {
            return "Name, for example Runway 06";
        }

        @Override public String help() {
            return "Paste the link of a YouTube video or live stream. Hold the Live button to see your saved cameras.";
        }

        @Override public String error() {
            return "Enter the link of a YouTube video, not of a channel";
        }

        @Override public String clean(String address) {
            Matcher matcher = LINK.matcher(address);
            return matcher.matches() ? WATCH + matcher.group(1) : null;
        }

        @Override public Fr24SavedList.Item builtIn(String airport) {
            String video = Fr24AirportStreams.ownVideo(airport);
            return video == null ? null : new Fr24SavedList.Item("Flightradar24 camera", WATCH + video);
        }

        @Override public void use(Activity activity, String airport, Fr24SavedList.Item item) {
            refresh(activity, airport);
            changed(true);
        }

        @Override public boolean isInUse(String airport, Fr24SavedList.Item item) {
            return item.url.equals(WATCH + chosen.get(airport));
        }

        @Override public void removed(String airport, Fr24SavedList.Item item) {
            refresh(Fr24AirportStreams.context(), airport);
            changed(true);
        }
    };

    static void changed(boolean play) {
        if (onChange != null) {
            onChange.accept(play);
        }
    }
}
