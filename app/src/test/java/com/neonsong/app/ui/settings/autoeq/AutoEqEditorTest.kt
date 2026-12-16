package com.neonsong.app.ui.settings.autoeq

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.autoeq.AutoEqEntry
import com.neonsong.app.data.autoeq.AutoEqIndexParser
import com.neonsong.app.data.autoeq.FormFactor
import org.junit.Test

class AutoEqEditorTest {
    @Test
    fun cursorCoversThreeDecadesAndClampsOutsideTouches() {
        assertThat(cursorHz(-1f)).isEqualTo(20.0)
        assertThat(cursorHz(1f / 3)).isWithin(0.01).of(200.0)
        assertThat(cursorHz(2f / 3)).isWithin(0.01).of(2000.0)
        assertThat(cursorHz(1.2f)).isEqualTo(20000.0)
    }

    @Test
    fun browseKeepsDifferentMeasurementsAndDropsDuplicatePaths() {
        val entries = AutoEqIndexParser.parse(
            """
            - [Studio](./lab/over-ear/Studio) by Lab
            - [Studio](./lab/over-ear/Studio) by Lab
            - [Studio](./reviewer/over-ear/Studio) by Reviewer
            - [Mini](./lab/in-ear/Mini) by Lab
            """.trimIndent(),
        )
        assertThat(AutoEqIndexParser.browse(entries, "", null)).hasSize(3)
        assertThat(AutoEqIndexParser.browse(entries, " ", FormFactor.OVER_EAR)).hasSize(2)
        assertThat(AutoEqIndexParser.browse(entries, "lab mini", FormFactor.IN_EAR).single().name).isEqualTo("Mini")
    }

    @Test
    fun typeFilterAppliesBeforeTheResultCap() {
        val earbuds = AutoEqEntry("Test earbud", "Lab", encodedPath = "Lab/in-ear/XX")
        val entries = List(250) { AutoEqEntry("Test $it", "Lab", encodedPath = "Lab/over-ear/$it") } + earbuds
        assertThat(AutoEqIndexParser.browse(entries, "Test", FormFactor.IN_EAR)).containsExactly(earbuds)
    }
}
