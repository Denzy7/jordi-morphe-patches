package app.template.extension.extension;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Adds a small camera badge to the map pins of airports that have a live stream. */
public final class Fr24StreamPins {
    private static final String TAG = "Fr24StreamPins";
    private static final Map<String, Object> icons = new HashMap<>();

    /** Pin image of the marker being built, or null when its airport has no stream. */
    private static String pending;

    private Fr24StreamPins() {
    }

    /** Called on entry to the app's marker helper. Markers are only made on the main thread. */
    public static void begin(int airportId, boolean selected, int size) {
        pending = Fr24AirportStreams.hasStream(airportId)
            ? "airport" + (selected ? "_active" : "") + (size == 1 ? "_small" : "")
            : null;
    }

    /** Called with the finished MarkerOptions just before the marker is added to the map. */
    public static void badge(Object options) {
        String pin = pending;
        pending = null;
        if (pin == null || options == null) {
            return;
        }
        try {
            Object icon = icons.get(pin);
            if (icon == null) {
                icon = descriptor(draw(Fr24AirportStreams.context(), pin));
                icons.put(pin, icon);
            }
            for (Field field : options.getClass().getDeclaredFields()) {
                if (field.getType() == icon.getClass()) {
                    field.setAccessible(true);
                    field.set(options, icon);
                    return;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Pin badge not drawn", t);
        }
    }

    /** BitmapDescriptorFactory.fromBitmap; the class name is kept but the method is renamed. */
    private static Object descriptor(Bitmap bitmap) throws Exception {
        Class<?> factory = Class.forName("com.google.android.gms.maps.model.BitmapDescriptorFactory");
        for (Method method : factory.getDeclaredMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (types.length == 1 && types[0] == Bitmap.class) {
                method.setAccessible(true);
                return method.invoke(null, bitmap);
            }
        }
        throw new NoSuchMethodException("fromBitmap");
    }

    /** The pin's own colour, blue or red when selected: its most common strongly coloured pixel. */
    private static int mainColour(Bitmap pin) {
        Map<Integer, Integer> counts = new HashMap<>();
        int best = 0xFF2E7EBF;
        int most = 0;
        for (int y = 0; y < pin.getHeight(); y++) {
            for (int x = 0; x < pin.getWidth(); x++) {
                int c = pin.getPixel(x, y);
                int high = Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c)));
                int low = Math.min(Color.red(c), Math.min(Color.green(c), Color.blue(c)));
                if (Color.alpha(c) < 250 || high - low < 60) {
                    continue;
                }
                Integer seen = counts.get(c);
                int count = seen == null ? 1 : seen + 1;
                counts.put(c, count);
                if (count > most) {
                    most = count;
                    best = c;
                }
            }
        }
        return best;
    }

    private static Bitmap draw(Context context, String name) {
        Resources resources = context.getResources();
        int id = resources.getIdentifier(name, "drawable", context.getPackageName());
        Bitmap pin = BitmapFactory.decodeResource(resources, id);
        float r = Math.max(pin.getWidth() * 0.27f, 5 * resources.getDisplayMetrics().density);
        int side = Math.round(r);
        int top = Math.round(r * 0.6f);
        // Equal room on both sides and none below keeps the pin's tip on the airport.
        Bitmap out = Bitmap.createBitmap(pin.getWidth() + 2 * side, pin.getHeight() + top, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawBitmap(pin, side, top, null);

        float x = out.getWidth() - r;
        float y = r;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, r, paint);
        paint.setColor(mainColour(pin));
        canvas.drawCircle(x, y, r * 0.86f, paint);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(new RectF(x - r * 0.55f, y - r * 0.34f, x + r * 0.18f, y + r * 0.34f), r * 0.12f, r * 0.12f, paint);
        Path lens = new Path();
        lens.moveTo(x + r * 0.24f, y);
        lens.lineTo(x + r * 0.58f, y - r * 0.32f);
        lens.lineTo(x + r * 0.58f, y + r * 0.32f);
        lens.close();
        canvas.drawPath(lens, paint);
        return out;
    }
}
