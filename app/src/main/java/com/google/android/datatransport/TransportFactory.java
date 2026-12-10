package com.google.android.datatransport;

/** Hands out transports. Ours only hands out transports that drop everything. */
public interface TransportFactory {
    <T> Transport<T> getTransport(String name, Class<T> payloadType, Encoding payloadEncoding,
                                  Transformer<T, byte[]> payloadTransformer);
}
