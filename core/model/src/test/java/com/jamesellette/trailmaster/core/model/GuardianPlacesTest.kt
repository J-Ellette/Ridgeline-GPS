package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class GuardianPlacesTest {
    private val now = Instant.parse("2026-12-18T00:00:00Z")
    private val home = GuardianPlace("a","Home",GeoPoint(44.0,-121.0),mapOf(GuardianKind.WARNINGS to 10))
    private val cabin = home.copy(id="b",label="Cabin",remoteConsent=true)
    private val active = GuardianPlaces.subscriptions(listOf(home.copy(remoteConsent=true),cabin),true)
    private val warning = GuardianWarning("event","Evacuation Immediate",null,null,null,expires=now.plusSeconds(60))

    @Test fun consentAndEntitlementAreIndependentOfLite() {
        assertTrue(GuardianPlaces.subscriptions(listOf(home),true).isEmpty())
        assertTrue(GuardianPlaces.subscriptions(listOf(cabin),false).isEmpty())
        val kinds = cabin.copy(radiiMiles=mapOf(GuardianKind.FIRES to 50,GuardianKind.FLOODS to 10))
        assertEquals(listOf(50,10),GuardianPlaces.subscriptions(listOf(kinds),true).map {
            (it.area.radiusMeters / GuardianSettings.METERS_PER_MILE).toInt()
        })
        assertTrue(runCatching { home.copy(radiiMiles=mapOf(GuardianKind.AIR to 101)) }.isFailure)
    }

    @Test fun overlapOutageExpiryAndRemoval() {
        val baseline = GuardianPlaces.evaluate(active,active.associateWith { emptyList() },emptyMap(),now)
        val seen = GuardianPlaces.evaluate(active,active.associateWith { listOf(warning) },baseline.memory,now)
        assertEquals(setOf("a","b"),seen.notices.single().placeIds)
        assertEquals(seen.memory,GuardianPlaces.evaluate(active,emptyMap(),seen.memory,now).memory)
        val cancel=warning.copy(id="cancel",cancelled=true,references=listOf("event"))
        for (reports in listOf(listOf(warning,cancel),listOf(warning.copy(expires=now)),
            listOf(warning.copy(proximity=50000.0)))) {
            assertTrue(GuardianPlaces.evaluate(active,active.associateWith { reports },baseline.memory,now).notices.isEmpty())
        }
        assertTrue(GuardianPlaces.evaluate(emptyList(),emptyMap(),seen.memory,now).memory.isEmpty())
    }
}
