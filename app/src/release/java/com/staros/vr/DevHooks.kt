package com.staros.vr

/** Release builds: nothing (the debug twin lets a developer drive VR from adb). */
object DevHooks {
    @Suppress("UNUSED_PARAMETER") fun install(sys: StarSystem) {}
}
