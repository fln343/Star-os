package com.google.android.datatransport.cct;

import com.google.android.datatransport.runtime.Destination;

/** Name of Google's logging backend. Kept only so callers link; it is never contacted. */
public final class CCTDestination implements Destination {
    public static final CCTDestination INSTANCE = new CCTDestination();

    private CCTDestination() {}
}
