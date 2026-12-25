package store.johnworld.famille.cooking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StepDurationsTest {
    @Test
    fun `a single written duration`() {
        assertEquals(480, StepDurations.detect("Laissez cuire 8 minutes en remuant."))
        assertEquals(600, StepDurations.detect("Cuire les pâtes 10 min."))
        assertEquals(45, StepDurations.detect("Saisir 45 secondes de chaque côté."))
        assertEquals(7200, StepDurations.detect("Laisser reposer 2 heures au frais."))
    }

    @Test
    fun `hours and minutes together`() {
        assertEquals(5400, StepDurations.detect("Enfourner 1 h 30."))
        assertEquals(5400, StepDurations.detect("Enfourner 1h30."))
        assertEquals(5400, StepDurations.detect("Enfourner 1 heure 30 minutes."))
    }

    @Test
    fun `a range takes its lower bound so the parent checks early`() {
        assertEquals(900, StepDurations.detect("Laissez mijoter 15 à 20 minutes."))
        assertEquals(600, StepDurations.detect("Cuire 10-12 min."))
        assertEquals(600, StepDurations.detect("Cuire 10 ou 12 minutes."))
    }

    @Test
    fun `quantities and temperatures are not durations`() {
        assertNull(StepDurations.detect("Ajoutez 400 g de bœuf haché et 2 oignons."))
        assertNull(StepDurations.detect("Préchauffez le four à 180 °C."))
    }

    @Test
    fun `no duration at all`() {
        assertNull(StepDurations.detect("Émincez l'oignon."))
        assertNull(StepDurations.detect(""))
    }

    @Test
    fun `several separate durations are ambiguous so none is chosen`() {
        assertNull(StepDurations.detect("Cuire 10 minutes, puis laisser reposer 5 minutes."))
    }
}
