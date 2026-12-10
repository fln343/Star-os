package com.google.android.datatransport;

/** Turns a payload into another form. Never called here, because nothing is sent. */
public interface Transformer<T, U> {
    U apply(T input);
}
