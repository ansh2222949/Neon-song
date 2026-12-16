package com.neonsong.app.playback

import com.neonsong.app.data.autoeq.PeqSettings
import com.neonsong.app.data.local.EQ_BAND_FREQS_HZ
import com.neonsong.app.data.local.EQ_MAX_GAIN_DB
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.ExternalEffect
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SpatialTone
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalSoundStressTest {
    private val flat = MiscSettings(isStudioMasterClarityEnabled = false)
    private val eq = EqualizerSettings(enabled = true, gainsDb = List(EQ_BAND_FREQS_HZ.size) { 5f })
    private val preset = OtherAppProfile.from(flat.copy(spatialImmersionEnabled = true), eq).forOutput()

    private class Rig {
        var created = 0
        var released = 0
        var result = EffectStatus.ACTIVE
        val open = mutableSetOf<Int>()
        val router = ExternalAudioRouter(OtherAppProcessors { id, name ->
            created++
            open.add(id)
            object : SessionProcessor {
                override val owner = name
                override fun applyProfile(profile: OtherAppProfile): EffectStatus {
                    check(0 !in open || (open.size == 1 && profile.spatialStrength == null))
                    return result
                }
                override fun close() {
                    check(open.remove(id))
                    released++
                }
            }
        })
    }

    @Test fun tenThousandShortTrackGapsAndRedundantStartsPreserveOneEffect() {
        val gap = TrackGap()
        val rig = Rig()
        fun refresh() = rig.router.update(preset, emptyMap(), gap.active, false, true, false)
        repeat(10_000) { i ->
            val now = 2000L * i
            gap.sample(true, true, now)
            assertEquals(ExternalRoute.SHARED, refresh().route)
            assertEquals(850L, gap.sample(false, true, now + 1))
            assertTrue(gap.holding)
            val elapsed = i % 850
            assertEquals(850L - elapsed, gap.sample(false, true, now + 1 + elapsed))
            assertTrue(refresh().connected)
            assertNull(gap.sample(true, true, now + 1 + elapsed))
            assertFalse(gap.holding)
            assertTrue(refresh().connected)
        }
        assertEquals(1, rig.created)
        assertEquals(0, rig.released)
        gap.sample(false, true, 20_000_000L)
        assertEquals(1L, gap.sample(false, true, 20_000_849L))
        assertNull(gap.sample(false, true, 20_000_850L))
        assertEquals(ExternalRoute.IDLE, refresh().route)
        assertEquals(1, rig.released)
        assertTrue(rig.open.isEmpty())
    }

    @Test fun callsBypassTheHoldTimerAndResumeNeedsPlayback() {
        val gap = TrackGap()
        assertNull(gap.sample(false, true, 0))
        gap.sample(true, true, 1)
        gap.sample(false, true, 2)
        assertTrue(gap.holding)
        gap.sample(true, false, 3)
        assertFalse(gap.active)
        assertFalse(gap.holding)
        gap.sample(false, true, 4)
        assertFalse(gap.active)
        gap.sample(true, true, 5)
        assertTrue(gap.active)
    }

    @Test fun sharedEqNeverClaimsSpatialAndAndroidSpatialIsIndependent() {
        val rig = Rig()
        val shared = rig.router.update(preset, emptyMap(), true, false, true, false)
            .copy(systemSpatial = DeviceSpatial.ENABLED)
        assertEquals(ExternalRoute.SHARED, shared.route)
        assertTrue(ExternalEffect.SPATIAL in shared.requested)
        assertFalse(ExternalEffect.SPATIAL in shared.applied)
        assertTrue(ExternalEffect.EQ in shared.applied)
        assertEquals(0, shared.sessions)
        assertEquals(preset.gainsDb, shared.curve)
        assertEquals(1.277778f, shared.trimDb, .0001f)
        val waiting = rig.router.update(preset, emptyMap(), true, false, false, false)
        assertEquals(ExternalRoute.WAITING, waiting.route)
        assertTrue(waiting.applied.isEmpty() && rig.open.isEmpty())
        val spatialOnly = preset.copy(gainsDb = null, requested = setOf(ExternalEffect.SPATIAL))
        assertEquals(ExternalRoute.WAITING, rig.router.update(spatialOnly, emptyMap(), true, false, true, false).route)
    }

    @Test fun partialFailureRecoveryAndRouteChangeReportExactEffectGroups() {
        val rig = Rig()
        fun report(reconnect: Boolean = false) =
            rig.router.update(preset, mapOf(502 to "player"), true, false, false, reconnect)
        rig.result = EffectStatus.SPATIAL_ONLY
        val spatial = report()
        assertEquals(setOf(ExternalEffect.SPATIAL), spatial.applied)
        assertTrue(spatial.curve.isEmpty() && spatial.partial)
        rig.result = EffectStatus.TONE_ONLY
        val tone = report()
        assertTrue(ExternalEffect.EQ in tone.applied)
        assertFalse(ExternalEffect.SPATIAL in tone.applied)
        assertEquals(1, rig.created)
        rig.result = EffectStatus.UNAVAILABLE
        assertEquals(ExternalRoute.RETRY, report().route)
        assertTrue(rig.open.isEmpty())
        rig.result = EffectStatus.ACTIVE
        assertEquals(preset.requested, report().applied)
        assertEquals(1, report(reconnect = true).sessions)
        assertEquals(3, rig.created)
        assertEquals(2, rig.released)
        val own = rig.router.update(preset, emptyMap(), true, true, true, false)
        assertEquals(ExternalRoute.NEON, own.route)
        assertTrue(own.applied.isEmpty() && rig.open.isEmpty())
    }

    @Test fun overridesAreIndependentOfThePlayerAndFlatProfilesRemainInactive() {
        val voice = flat.copy(
            spatialTone = SpatialTone.FLAT,
            externalEffectOverrides = mapOf(
                ExternalEffect.EQ to false,
                ExternalEffect.AUTO_EQ to true,
                ExternalEffect.VOICE to true,
                ExternalEffect.TONE to true,
            ),
        )
        val profile = OtherAppProfile.from(voice, eq, PeqSettings(), autoEnabled = false).forOutput()
        assertEquals(setOf(ExternalEffect.AUTO_EQ, ExternalEffect.TONE), profile.unavailable)
        val curve = requireNotNull(profile.gainsDb)
        assertTrue(curve.first() < 0f)
        assertEquals(1.5f, curve[EQ_BAND_FREQS_HZ.indexOf(1600)])
        val rig = Rig()
        val health = rig.router.update(profile, emptyMap(), true, false, true, false)
        assertEquals(setOf(ExternalEffect.VOICE, ExternalEffect.LEVEL_GUARD), health.applied)
        val off = flat.copy(externalEffectOverrides = ExternalEffect.entries.associateWith { false })
        val bypass = OtherAppProfile.from(off, eq)
        assertEquals(ExternalRoute.BYPASSED, rig.router.update(bypass, emptyMap(), true, false, true, false).route)
        assertTrue(rig.open.isEmpty())
        val recovered = OtherAppProfile.from(voice.copy(externalEffectOverrides = emptyMap()), eq)
        assertEquals(eq.gainsDb, recovered.gainsDb)
        assertEquals(setOf(ExternalEffect.EQ, ExternalEffect.LEVEL_GUARD), recovered.requested)
    }

    @Test fun everySwitchCombinationHonorsSharedAndPerSessionCapabilities() {
        val all = ExternalEffect.entries
        val rig = Rig()
        val auto = PeqSettings(preampDb = -2.0)
        for (mask in 0 until (1 shl all.size)) {
            val switches = all.associateWith { mask and (1 shl it.ordinal) != 0 }
            val requested = switches.filterValues { it }.keys
            val settings = flat.copy(externalEffectOverrides = switches, spatialTone = SpatialTone.WARM)
            val profile = OtherAppProfile.from(settings, eq, auto, autoEnabled = false).forOutput()
            val spatial = ExternalEffect.SPATIAL in requested
            val tonal = (requested - ExternalEffect.SPATIAL - ExternalEffect.LEVEL_GUARD).isNotEmpty()
            assertEquals(requested, profile.requested)
            assertEquals(spatial, profile.spatialStrength != null)
            assertEquals(tonal, profile.gainsDb != null)
            val session = rig.router.update(profile, mapOf(30 to "player"), true, false, true, false)
            assertEquals(if (tonal) requested else requested - ExternalEffect.LEVEL_GUARD, session.applied)
            assertEquals(tonal || spatial, session.connected)
            val shared = rig.router.update(profile, emptyMap(), true, false, true, false)
            assertEquals(tonal, shared.connected)
            assertEquals(if (tonal) requested - ExternalEffect.SPATIAL else emptySet(), shared.applied)
            assertEquals(if (tonal) setOf(0) else emptySet(), rig.open)
        }
        rig.router.close()
        assertEquals(rig.created, rig.released)
    }

    @Test fun extremeCurvesStayFiniteAndRampsNeverOvershoot() {
        val rng = Random(337)
        val invalid = listOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY)
        invalid.forEach { assertEquals(0f, protectedGainDb(it)) }
        var before = List(EQ_BAND_FREQS_HZ.size) { 0f }
        repeat(5000) { i ->
            val input = List(before.size) {
                if (rng.nextInt(15) == 0) invalid.random(rng) else (rng.nextFloat() - .5f) * 48f
            }
            val misc = flat.copy(
                isStudioMasterClarityEnabled = i % 2 == 0,
                spatialImmersionEnabled = true,
                spatialTone = SpatialTone.entries.random(rng),
                externalEffectOverrides = mapOf(ExternalEffect.VOICE to rng.nextBoolean()),
            )
            val profile = OtherAppProfile.from(misc, eq.copy(gainsDb = input))
            val raw = requireNotNull(profile.gainsDb)
            val end = requireNotNull(profile.forOutput().gainsDb)
            assertEquals(EQ_BAND_FREQS_HZ.size, end.size)
            assertTrue(externalTrimDb(end.max()) in 0f..1.5f)
            for (j in end.indices) {
                assertTrue(end[j].isFinite() && end[j] in -EQ_MAX_GAIN_DB..2.5f)
                if (raw[j] <= 1.5f) assertEquals(raw[j], end[j])
            }
            var last = before
            for (step in 0..5) {
                val frame = interpolateExternalCurve(before, end, step / 5f)
                for (j in frame.indices) {
                    assertTrue(frame[j] in minOf(last[j], end[j])..maxOf(last[j], end[j]))
                }
                last = frame
            }
            assertEquals(end, last)
            before = end
        }
        val unguarded = flat.copy(externalEffectOverrides = mapOf(ExternalEffect.LEVEL_GUARD to false))
        assertEquals(eq.gainsDb, OtherAppProfile.from(unguarded, eq).forOutput().gainsDb)
    }
}
