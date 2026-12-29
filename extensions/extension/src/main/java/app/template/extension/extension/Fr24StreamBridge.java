package app.template.extension.extension;

import android.content.Context;

import java.util.List;

/**
 * The factory and update callbacks of Compose's AndroidView. Kotlin's Function1 is renamed in
 * the app, so the patch adds that interface to this class; invoke is its only method.
 */
public final class Fr24StreamBridge {
    private final List<?> images;
    private final boolean factory;

    public Fr24StreamBridge(List<?> images, boolean factory) {
        this.images = images;
        this.factory = factory;
    }

    public Object invoke(Object argument) {
        if (factory) {
            return new Fr24StreamView((Context) argument);
        }
        ((Fr24StreamView) argument).show(Fr24AirportStreams.airportFor(images), Fr24AirportStreams.photos(images));
        return null;
    }
}
