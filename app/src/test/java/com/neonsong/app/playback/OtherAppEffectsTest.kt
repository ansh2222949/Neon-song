package com.neonsong.app.playback

import com.neonsong.app.data.local.EQ_BAND_FREQS_HZ
import com.neonsong.app.data.local.EQ_MAX_GAIN_DB
import com.neonsong.app.data.local.EqualizerPresets
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SpatialImmersionPreset
import com.neonsong.app.data.local.SpatialTone
import com.neonsong.app.data.autoeq.PeqFilter
import com.neonsong.app.data.autoeq.PeqSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtherAppEffectsTest {
    private val sessions = OtherAppSessions("self")
    private val flat = MiscSettings(isStudioMasterClarityEnabled = false)

    @Test fun realHeadphoneCorrectionIncludesPreampAndDisabledFiltersStaySilent() {
        val enabled = PeqFilter(frequencyHz = 1000.0, gainDb = 5.0)
        val peq = PeqSettings(-2.0, listOf(enabled))
        val gains = requireNotNull(OtherAppProfile.from(flat, EqualizerSettings(), peq).gainsDb)
        assertEquals(3f, gains[EQ_BAND_FREQS_HZ.indexOf(1000)], 0.01f)
        val bypass = PeqSettings(filters = listOf(enabled.copy(enabled = false)))
        assertNull(OtherAppProfile.from(flat, EqualizerSettings(), bypass).gainsDb)
    }

    @Test fun fallbackOnlyWhileExternalMusicPlaysAndNeverStacksWithAnAnnouncedSession() {
        val live = mutableSetOf<Int>()
        var failures = 1
        val router = ExternalAudioRouter(OtherAppProcessors { id, name ->
            assertTrue(live.isEmpty())
            live.add(id)
            object : SessionProcessor {
                override val owner = name
                override fun applyProfile(profile: OtherAppProfile): EffectStatus {
                    if (id == 0) assertNull(profile.spatialStrength)
                    if (id == 7 && failures-- > 0) return EffectStatus.UNAVAILABLE
                    return EffectStatus.ACTIVE
                }
                override fun close() { live.remove(id) }
            }
        })
        val profile = OtherAppProfile(List(16) { 2f }, 740)
        val amazon = mapOf(7 to "com.amazon.mp3")
        router.update(profile, emptyMap(), true, false, false, false)
        assertTrue(live.isEmpty())
        router.update(profile, emptyMap(), true, false, true, false)
        assertEquals(setOf(0), live)
        router.update(profile, amazon, true, false, true, false)
        assertEquals(setOf(0), live)
        router.update(profile, amazon, true, false, true, true)
        assertEquals(setOf(7), live)
        router.update(profile, amazon, true, true, true, false)
        assertTrue(live.isEmpty())
        router.update(profile, emptyMap(), true, false, true, false)
        router.update(profile, emptyMap(), false, false, true, false)
        assertTrue(live.isEmpty())
        router.close()
    }

    @Test fun excludesSystemMixSelfAndMissingOwners() {
        assertNull(sessions.update(0, "music", true))
        assertNull(sessions.update(-1, "music", true))
        assertNull(sessions.update(7, "self", true))
        assertNull(sessions.update(7, null, true))
        assertNull(sessions.update(7, " ", true))
    }

    @Test fun independentSessionsIgnoreDuplicatesAndUnrelatedClose() {
        assertEquals(mapOf(1 to "a"), sessions.update(1, "a", true))
        assertNull(sessions.update(1, "a", true))
        assertNull(sessions.update(1, "b", true))
        assertNull(sessions.update(1, "b", false))
        assertEquals(2, sessions.update(2, "b", true)?.size)
        assertEquals(mapOf(2 to "b"), sessions.update(1, "a", false))
        assertEquals(emptyMap<Int, String>(), sessions.update(2, "b", false))
    }

    @Test fun missingCloseBroadcastsCannotGrowTheSessionListIndefinitely() {
        repeat(8) { sessions.update(it + 1, "music", true) }
        val owners = requireNotNull(sessions.update(9, "music", true))
        assertEquals(8, owners.size)
        assertFalse(1 in owners)
        assertTrue(9 in owners)
    }

    @Test fun reusesLiveProcessorsAndReleasesOnCloseDisableOrShutdown() {
        val opened = mutableListOf<Int>()
        val closed = mutableListOf<Int>()
        val processors = OtherAppProcessors { id, pkg ->
            opened.add(id)
            object : SessionProcessor {
                override val owner = pkg
                override fun applyProfile(profile: OtherAppProfile) = EffectStatus.ACTIVE
                override fun close() { closed.add(id) }
            }
        }
        val active = OtherAppProfile(null, 520)
        processors.update(active, mapOf(1 to "a", 2 to "b"))
        processors.update(active.copy(spatialStrength = 940), mapOf(2 to "b"))
        assertEquals(listOf(1, 2), opened)
        assertEquals(listOf(1), closed)
        processors.update(OtherAppProfile(null, null), mapOf(2 to "b"))
        assertEquals(listOf(1, 2), closed)
        processors.update(active, mapOf(3 to "c"))
        processors.close()
        processors.close()
        assertEquals(listOf(1, 2, 3), closed)
    }

    @Test fun disabledByDefaultAndNoFlatEffectWhenEverythingIsOff() {
        assertFalse(flat.otherAppEffectsEnabled)
        val profile = OtherAppProfile.from(flat.copy(spatialTone = SpatialTone.BASS), EqualizerSettings())
        assertNull(profile.gainsDb)
        assertNull(profile.spatialStrength)
    }

    @Test fun eqAndClarityFollowTheirOwnSwitchesAndClampInvalidGains() {
        val preset = EqualizerPresets.ROCK.gainsDb
        val eq = EqualizerSettings(enabled = true, gainsDb = preset)
        assertEquals(preset, OtherAppProfile.from(flat, eq).gainsDb)
        val clarity = flat.copy(isStudioMasterClarityEnabled = true)
        assertEquals(EqualizerPresets.STUDIO_MASTER.gainsDb, OtherAppProfile.from(clarity, eq.copy(enabled = false)).gainsDb)
        val combined = requireNotNull(OtherAppProfile.from(clarity, eq).gainsDb)
        assertEquals(EQ_MAX_GAIN_DB, combined.last())
        val bad = eq.copy(gainsDb = listOf(Float.NaN, Float.POSITIVE_INFINITY, -300f))
        val safe = requireNotNull(OtherAppProfile.from(flat, bad).gainsDb)
        assertEquals(EQ_BAND_FREQS_HZ.size, safe.size)
        assertEquals(listOf(0f, 0f, -EQ_MAX_GAIN_DB, 0f), safe.take(4))
    }

    @Test fun spatialPresetAndToneWorkWithoutEnablingTheEqualizer() {
        val settings = flat.copy(
            spatialImmersionEnabled = true,
            spatialImmersionPreset = SpatialImmersionPreset.CINEMA_DOME,
            spatialTone = SpatialTone.WARM,
        )
        val profile = OtherAppProfile.from(settings, EqualizerSettings())
        assertEquals(940.toShort(), profile.spatialStrength)
        val gains = requireNotNull(profile.gainsDb)
        assertTrue(gains.first() > 0f)
        assertEquals(0f, gains[8])
        assertTrue(gains.last() < 0f)
    }
}
