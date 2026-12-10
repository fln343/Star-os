package com.google.android.datatransport;

/** Where events would be sent. Ours drops them. */
public interface Transport<T> {
    void send(Event<T> event);
}
