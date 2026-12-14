package com.neonsong.app.ui.feed

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.music.HomeChip
import org.junit.Test

class FeedChipKeysTest {

    @Test
    fun buildStableChipKeys_preservesIdentityOnPrependAndReorder() {
        val initial = listOf(
            HomeChip(title = "Workout", browseId = "FEmusic_mood_workout"),
            HomeChip(title = "Focus", browseId = "FEmusic_mood_focus"),
        )
        val reorderedWithNew = listOf(
            HomeChip(title = "Relax", browseId = "FEmusic_mood_relax"),
            HomeChip(title = "Focus", browseId = "FEmusic_mood_focus"),
            HomeChip(title = "Workout", browseId = "FEmusic_mood_workout"),
        )

        val initialKeys = buildStableChipKeys(initial) { "chip_${it.title}_${it.browseId.orEmpty()}" }
        val updatedKeys = buildStableChipKeys(reorderedWithNew) { "chip_${it.title}_${it.browseId.orEmpty()}" }

        assertThat(initialKeys).containsExactly(
            "chip_Workout_FEmusic_mood_workout",
            "chip_Focus_FEmusic_mood_focus",
        ).inOrder()
        assertThat(updatedKeys).containsExactly(
            "chip_Relax_FEmusic_mood_relax",
            "chip_Focus_FEmusic_mood_focus",
            "chip_Workout_FEmusic_mood_workout",
        ).inOrder()
        assertThat(updatedKeys[2]).isEqualTo(initialKeys[0])
        assertThat(updatedKeys[1]).isEqualTo(initialKeys[1])
    }

    @Test
    fun buildStableChipKeys_disambiguatesDuplicateTagsWithoutPositionalShift() {
        val keys = buildStableChipKeys(listOf("rock", "jazz", "rock")) { "tag_$it" }
        assertThat(keys).containsExactly("tag_rock", "tag_jazz", "tag_rock#1").inOrder()
    }
}
