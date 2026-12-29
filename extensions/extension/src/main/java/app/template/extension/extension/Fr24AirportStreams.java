package app.template.extension.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Knows which airports have a Flightradar24 YouTube live stream. The photo carousel only
 * receives a list of images, so the airport is remembered by image URL when the airport
 * response arrives and looked up again when the carousel is drawn.
 */
public final class Fr24AirportStreams {
    private static final String TAG = "Fr24AirportStreams";
    private static final String PREFS = "fr24_airport_streams";
    private static final String KEY_LIST = "list";

    private static volatile Map<String, String> streams = builtIn();
    private static final Map<String, String> airportByImage = new ConcurrentHashMap<>();
    private static final Map<Integer, String> airportById = new ConcurrentHashMap<>();
    /** IATA code to name, code line and country. */
    private static final Map<String, String[]> details = new ConcurrentHashMap<>();
    private static volatile Context context;

    private Fr24AirportStreams() {
    }

    private static Map<String, String> builtIn() {
        Map<String, String> map = new HashMap<>();
        map.put("ACE", "NwRernS6p-M");
        map.put("LAS", "V7_orOtu-oo");
        map.put("LGA", "bXrtnpWOnww");
        map.put("MKE", "sJl7PsdHxWM");
        map.put("MSY", "iZRbml7fnXI");
        map.put("RNO", "fFl0qD108sk");
        map.put("SXM", "2IQmpCXbOmM");
        return map;
    }

    /** Replaced by the patch when the streamListUrl option is set. */
    public static String getListUrl() {
        return "https://raw.githubusercontent.com/sqfreak/jordi-morphe-patches/main/open-data/airport_streams.json";
    }

    /** Called from FR24Application.onCreate() with the application instance. */
    public static void init(Object application) {
        try {
            context = (Context) application;
            final SharedPreferences prefs =
                ((Context) application).getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            Map<String, String> cached = parse(prefs.getString(KEY_LIST, null));
            if (cached != null) {
                streams = cached;
            }
            Fr24Cameras.load(context);
            new Thread(() -> {
                try {
                    String body = Fr24OpenData.httpGetPublic(getListUrl());
                    Map<String, String> latest = parse(body);
                    if (latest != null) {
                        streams = latest;
                        prefs.edit().putString(KEY_LIST, body).apply();
                        Log.i(TAG, "Loaded " + latest.size() + " streams");
                    }
                } catch (Throwable t) {
                    Log.i(TAG, "Stream list not refreshed: " + t);
                }
            }, "fr24-streams").start();
        } catch (Throwable t) {
            Log.w(TAG, "init failed", t);
        }
    }

    private static Map<String, String> parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(json);
            Map<String, String> map = new HashMap<>();
            for (Iterator<String> keys = root.keys(); keys.hasNext(); ) {
                String airport = keys.next();
                String video = root.optString(airport, "");
                // The id ends up in a page and in a URL, so accept only YouTube's format.
                if (airport.matches("[A-Z]{3}") && video.matches("[A-Za-z0-9_-]{11}")) {
                    map.put(airport, video);
                }
            }
            return map.isEmpty() ? null : map;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Called when an airport response reaches the airport panel's view model. */
    public static void remember(Object airport, Object response) {
        try {
            if (airport == null || response == null) {
                return;
            }
            String code = null;
            for (Field field : airport.getClass().getDeclaredFields()) {
                if (field.getType() == String.class) {
                    field.setAccessible(true);
                    Object value = field.get(airport);
                    if (value != null && isWanted((String) value)) {
                        code = (String) value;
                        break;
                    }
                }
            }
            if (code == null) {
                return;
            }
            Object data = call(response, "getData");
            Object images = data == null ? null : call(data, "getImages");
            if (images instanceof List) {
                for (Object image : (List<?>) images) {
                    String url = text(image, "getUrl");
                    if (url != null) {
                        airportByImage.put(url, code);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "remember failed", t);
        }
    }

    /** Called for every airport record the app creates, so it must stay cheap. */
    public static void rememberId(int id, String iata) {
        if (iata != null && isWanted(iata, true)) {
            airportById.put(id, iata);
        }
    }

    /** Called with rememberId; the parameters follow the airport record's constructor. */
    public static void rememberDetails(String iata, String icao, String lid, String name, String city, String country) {
        if (iata != null && isWanted(iata, true)) {
            String codes = icao == null || icao.isEmpty() ? iata : iata + " / " + icao;
            details.put(iata, new String[] {name, codes, country});
        }
    }

    /** Whether this airport's photo carousel is replaced. */
    private static boolean isWanted(String iata) {
        return isWanted(iata, details.containsKey(iata));
    }

    /** With audio or custom cameras any airport can be given something to play. */
    private static boolean isWanted(String iata, boolean isAirport) {
        return streams.containsKey(iata)
            || (isAirport && (Fr24AirportAudio.isEnabled() || Fr24Cameras.isEnabled()));
    }

    static boolean hasStream(int airportId) {
        String iata = airportById.get(airportId);
        return videoOf(iata) != null;
    }

    static Context context() {
        return context;
    }

    static String nameOf(String iata) {
        String[] known = details.get(iata);
        return known == null || known[0] == null ? iata : known[0];
    }

    /** For example a flag followed by "ACE / GCRR". */
    static String codesOf(String iata) {
        String[] known = details.get(iata);
        if (known == null) {
            return iata;
        }
        String flag = flagOf(known[2]);
        return flag.isEmpty() ? known[1] : flag + "  " + known[1];
    }

    /** Flag emoji for an English country name, or an empty string when it is not recognised. */
    private static String flagOf(String country) {
        if (country != null) {
            for (String iso : Locale.getISOCountries()) {
                if (new Locale("", iso).getDisplayCountry(Locale.ENGLISH).equalsIgnoreCase(country.trim())) {
                    int base = 0x1F1E6 - 'A';
                    return new String(Character.toChars(base + iso.charAt(0)))
                        + new String(Character.toChars(base + iso.charAt(1)));
                }
            }
        }
        return "";
    }

    /** Whether the carousel showing these images belongs to an airport with tabs. */
    public static boolean hasStream(List<?> images) {
        String iata = airportFor(images);
        return iata != null && isWanted(iata);
    }

    static String videoOf(String iata) {
        if (iata == null) {
            return null;
        }
        String custom = Fr24Cameras.videoFor(iata);
        return custom != null ? custom : streams.get(iata);
    }

    /** Flightradar24's own stream, whatever the user has chosen. */
    static String ownVideo(String iata) {
        return streams.get(iata);
    }

    static String airportFor(List<?> images) {
        try {
            if (images == null || airportByImage.isEmpty()) {
                return null;
            }
            for (Object image : images) {
                String url = text(image, "getUrl");
                String code = url == null ? null : airportByImage.get(url);
                if (code != null) {
                    return code;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "lookup failed", t);
        }
        return null;
    }

    static List<String[]> photos(List<?> images) {
        List<String[]> out = new ArrayList<>();
        for (Object image : images) {
            String url = text(image, "getUrl");
            if (url != null) {
                out.add(new String[] {url, text(image, "getCopyright"), text(image, "getLink")});
            }
        }
        return out;
    }

    private static Object call(Object target, String method) throws Exception {
        return target.getClass().getMethod(method).invoke(target);
    }

    private static String text(Object target, String method) {
        try {
            Object value = call(target, method);
            return value == null ? null : value.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
