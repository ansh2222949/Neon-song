package com.neonsong.app.ui.settings

import android.app.Application
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class LauncherIconTest {
    @Test
    fun launcherUsesOnlyDedicatedAliasesAndDefaultsToClassic() {
        val context = RuntimeEnvironment.getApplication()
        val entries = LauncherIcon.entries
        assertEquals(LauncherIcon.CLASSIC, LauncherIcon.current(context))
        assertEquals(entries.size, entries.map { it.component(context) }.toSet().size)
        assertEquals(entries.size, entries.map { it.icon }.toSet().size)
        entries.forEach {
            assertEquals(context.packageName, it.component(context).packageName)
            assertTrue(it.component(context).className.startsWith("com.neonsong.app.launcher."))
        }
    }

    @Test
    fun switchingAndRestoringLeavesOnlyOneLauncherIcon() {
        val context = RuntimeEnvironment.getApplication()
        val pm = context.packageManager
        (LauncherIcon.entries + LauncherIcon.CLASSIC).forEach { selected ->
            selected.applyTo(context)
            assertEquals(selected, LauncherIcon.current(context))
            assertEquals(listOf(selected), LauncherIcon.entries.filter { entry ->
                pm.getComponentEnabledSetting(entry.component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            })
        }
    }
}
