package com.staros.vr

import com.staros.vr.env.Environments
import com.staros.vr.web.CinemaPlaces
import org.junit.Assert.assertEquals
import org.junit.Test

class CinemaChoiceTest {
    @Test fun fullScreenVideoAsksGoesStraightToCinemaOrStaysAsSet() {
        assertEquals(CinemaPlaces.OnFullscreen.ASK, CinemaPlaces.onFullscreen(0))
        assertEquals(CinemaPlaces.OnFullscreen.GO, CinemaPlaces.onFullscreen(1))
        assertEquals(CinemaPlaces.OnFullscreen.STAY, CinemaPlaces.onFullscreen(2))
        // Anything unknown (an old or broken setting) asks, as before.
        assertEquals(CinemaPlaces.OnFullscreen.ASK, CinemaPlaces.onFullscreen(7))
    }

    @Test fun theCinemaPlaceIsOneOfTheChoicesOrTheHall() {
        for (id in CinemaPlaces.CHOICES) assertEquals(id, CinemaPlaces.placeOrHall(id))
        assertEquals(Environments.CINEMA.id, CinemaPlaces.placeOrHall("gone"))
        assertEquals(Environments.CINEMA.id, CinemaPlaces.placeOrHall(""))
    }
}
