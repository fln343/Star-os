package com.google.android.datatransport;

/** A log event. Created by callers and then dropped. */
public final class Event<T> {
    private final T payload;

    private Event(T payload) { this.payload = payload; }

    public static <T> Event<T> ofData(T payload) { return new Event<>(payload); }

    public T getPayload() { return payload; }
}
