package app.template.extension.extension;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The named addresses saved for one airport, and which of them is in use. */
final class Fr24SavedList {
    /** "KLAS ATIS: https://example.com/stream" */
    private static final Pattern NAMED = Pattern.compile("^(.*?)[\\s:=-]*\\b(https?://\\S+)$", Pattern.CASE_INSENSITIVE);

    static final class Item {
        String name;
        String url;

        Item(String name, String url) {
            this.name = name;
            this.url = url;
        }

        String title() {
            return name.isEmpty() ? url : name;
        }
    }

    final List<Item> items = new ArrayList<>();
    private final SharedPreferences prefs;
    private final String airport;
    private String current;

    Fr24SavedList(Context context, String prefsName, String airport) {
        this.prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        this.airport = airport;
        String saved = prefs.getString(airport, null);
        if (saved == null) {
            return;
        }
        if (!saved.startsWith("{")) {
            // The first version of the patch saved a single bare address.
            items.add(new Item("", saved));
            current = saved;
            return;
        }
        try {
            JSONObject root = new JSONObject(saved);
            current = root.optString("current", null);
            JSONArray list = root.getJSONArray("items");
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                items.add(new Item(item.optString("name"), item.getString("url")));
            }
        } catch (JSONException e) {
            items.clear();
        }
    }

    boolean isSelected(String url) {
        return url.equals(current);
    }

    /** The one used last, else the first one, else null. */
    Item current() {
        for (Item item : items) {
            if (item.url.equals(current)) {
                return item;
            }
        }
        return items.isEmpty() ? null : items.get(0);
    }

    void select(Item item) {
        current = item.url;
        save();
    }

    /** Adds an address from a backup unless it is already listed. */
    boolean addMissing(String name, String url) {
        for (Item item : items) {
            if (item.url.equals(url)) {
                return false;
            }
        }
        items.add(new Item(name, url));
        save();
        return true;
    }

    /** Changes the given item, or adds one when it is null. An address is only listed once. */
    Item put(Item item, String name, String url) {
        for (Item other : new ArrayList<>(items)) {
            if (other != item && other.url.equals(url)) {
                if (item == null) {
                    item = other;
                } else {
                    items.remove(other);
                }
            }
        }
        if (item == null) {
            item = new Item(name, url);
            items.add(item);
        } else {
            if (item.url.equals(current)) {
                current = url;
            }
            item.name = name;
            item.url = url;
        }
        save();
        return item;
    }

    void remove(Item item) {
        items.remove(item);
        save();
    }

    private void save() {
        if (items.isEmpty()) {
            prefs.edit().remove(airport).apply();
            return;
        }
        try {
            JSONArray list = new JSONArray();
            for (Item item : items) {
                list.put(new JSONObject().put("name", item.name).put("url", item.url));
            }
            prefs.edit().putString(airport,
                new JSONObject().put("current", current).put("items", list).toString()).apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Splits "name: address". Returns {name, address}, with an empty name when there is none. */
    static String[] split(String text) {
        Matcher matcher = NAMED.matcher(text.trim());
        return matcher.matches()
            ? new String[] {matcher.group(1).trim(), matcher.group(2)}
            : new String[] {"", text.trim()};
    }

    static URI parse(String url) {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            boolean web = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
            return web && uri.getHost() != null ? uri : null;
        } catch (Exception e) {
            return null;
        }
    }
}
