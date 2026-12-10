/**
 * Star OS's own stand-in for Google's "datatransport" usage-logging library, which MediaPipe asks for.
 * Same class names and methods, but nothing is stored or sent: every event is dropped here.
 * The real library is excluded from the build (see app/build.gradle.kts).
 */
package com.google.android.datatransport;
