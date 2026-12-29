package app.template.extension.extension;

import android.media.MediaDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;

/**
 * Hands a live stream to MediaPlayer as it arrives. Given a URL, MediaPlayer first buffers an
 * amount that takes over half a minute to arrive at the bitrate of a typical ATC stream.
 */
final class Fr24LiveSource extends MediaDataSource {
    private static final int SIZE = 1 << 20;
    private static final int AHEAD = SIZE / 2;

    private final HttpURLConnection connection;
    private final byte[] ring = new byte[SIZE];
    private long written;
    private long read;
    private boolean ended;
    private boolean closed;

    /** Takes over a connection whose response has already been checked. */
    Fr24LiveSource(HttpURLConnection connection) {
        this.connection = connection;
        Thread thread = new Thread(this::fill, "fr24-audio");
        thread.setDaemon(true);
        thread.start();
    }

    private void fill() {
        byte[] buffer = new byte[4096];
        try (InputStream in = connection.getInputStream()) {
            for (int n; (n = in.read(buffer)) != -1; ) {
                synchronized (this) {
                    while (!closed && written - read > AHEAD) {
                        wait();
                    }
                    if (closed) {
                        return;
                    }
                    for (int i = 0; i < n; i++) {
                        ring[(int) ((written + i) % SIZE)] = buffer[i];
                    }
                    written += n;
                    notifyAll();
                }
            }
        } catch (IOException | InterruptedException ignored) {
            // Treated as the end of the stream.
        } finally {
            synchronized (this) {
                ended = true;
                notifyAll();
            }
            connection.disconnect();
        }
    }

    @Override
    public synchronized int readAt(long position, byte[] buffer, int offset, int size) {
        if (size == 0) {
            return 0;
        }
        read = Math.max(read, position);
        notifyAll();
        try {
            while (!closed && !ended && position >= written) {
                wait();
            }
        } catch (InterruptedException e) {
            return -1;
        }
        if (closed || position >= written || position < written - SIZE) {
            return -1;
        }
        int count = (int) Math.min(size, written - position);
        for (int i = 0; i < count; i++) {
            buffer[offset + i] = ring[(int) ((position + i) % SIZE)];
        }
        read = Math.max(read, position + count);
        notifyAll();
        return count;
    }

    @Override
    public long getSize() {
        return -1;
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
        // Closing a socket is network work, which the main thread may not do.
        new Thread(connection::disconnect, "fr24-audio-close").start();
    }
}
