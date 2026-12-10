package com.google.android.datatransport.runtime;

import android.content.Context;

import com.google.android.datatransport.Event;
import com.google.android.datatransport.Transport;
import com.google.android.datatransport.TransportFactory;

/** No storage, no upload jobs, no network: every event is dropped. */
public final class TransportRuntime {
    private static final TransportRuntime INSTANCE = new TransportRuntime();
    /** How many events were dropped (for the privacy check in tests). */
    private static volatile long dropped;

    private TransportRuntime() {}

    public static void initialize(Context context) {}

    public static TransportRuntime getInstance() { return INSTANCE; }

    public static long droppedEvents() { return dropped; }

    public TransportFactory newFactory(Destination destination) {
        return new TransportFactory() {
            @Override
            public <T> Transport<T> getTransport(String name, Class<T> payloadType,
                                                 com.google.android.datatransport.Encoding payloadEncoding,
                                                 com.google.android.datatransport.Transformer<T, byte[]> payloadTransformer) {
                return (Event<T> event) -> dropped++;
            }
        };
    }
}
