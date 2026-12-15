package com.staros.vr

import com.staros.vr.env.Environments
import com.staros.vr.web.CinemaPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaPlacesTest {
    @Test fun everyChoiceIsARealPlace() {
        for (id in CinemaPlaces.CHOICES) assertEquals(id, Environments.byId(id).id)
        assertTrue(CinemaPlaces.CHOICES.containsAll(listOf("cinema", "home")))
    }

    @Test fun seeingWhatIsInFrontIsNeverDarkened() {
        assertEquals(1f, CinemaPlaces.dim(Environments.HOME.id), 0f)
    }

    @Test fun theCinemaHallStaysVisibleButOtherPlacesGoDim() {
        val hall = CinemaPlaces.dim(Environments.CINEMA.id)
        val palace = CinemaPlaces.dim(Environments.PALACE.id)
        assertTrue(hall in 0.4f..0.8f)
        assertTrue(palace < hall)
    }

    @Test fun watchingInAnotherPlaceComesBackToYourOwnAfter() {
        assertEquals("palace", CinemaPlaces.placeAfter(saved = "palace", watchedIn = "cinema"))
        assertEquals(null, CinemaPlaces.placeAfter(saved = "cinema", watchedIn = "cinema"))
    }
}
