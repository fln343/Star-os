package com.staros.vr.web

import com.staros.vr.env.Environments

/**
 * Watching in cinema mode: where you can sit (a cinema hall, your own room through the camera,
 * space, the sunset, the city at night) and how much the place dims around the screen. The place you
 * pick is for this film only: closing cinema mode brings back your own place.
 */
object CinemaPlaces {
    val CHOICES = listOf(Environments.CINEMA.id, Environments.HOME.id, Environments.SPACE.id,
        Environments.SUNSET.id, Environments.NIGHT_CITY.id)

    fun dim(envId: String): Float = when (envId) {
        Environments.HOME.id -> 1f          // you chose to see what is in front of you
        Environments.VOID.id -> 1f          // already dark
        Environments.CINEMA.id -> 0.6f      // a dark hall: dim a little, keep the seats in view
        else -> 0.18f
    }

    /** What a full-screen video does (settings: 0 ask where to watch, 1 straight to the cinema place, 2 stay). */
    enum class OnFullscreen { ASK, GO, STAY }

    fun onFullscreen(setting: Int): OnFullscreen = when (setting) {
        1 -> OnFullscreen.GO
        2 -> OnFullscreen.STAY
        else -> OnFullscreen.ASK
    }

    /** The place chosen for the cinema in settings, or the cinema hall when it is not one of the choices. */
    fun placeOrHall(id: String): String = if (id in CHOICES) id else Environments.CINEMA.id

    /** The place to go back to when the film ends, or null when it is the same one. */
    fun placeAfter(saved: String, watchedIn: String): String? = if (saved == watchedIn) null else saved
}
