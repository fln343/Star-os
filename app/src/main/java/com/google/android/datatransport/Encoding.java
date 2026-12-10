package com.google.android.datatransport;

/** Name of a payload format. Kept only so callers link; nothing is encoded or sent. */
public final class Encoding {
    private final String name;

    private Encoding(String name) { this.name = name; }

    public static Encoding of(String name) { return new Encoding(name); }

    public String getName() { return name; }
}
