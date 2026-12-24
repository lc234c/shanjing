package li.gkd.app.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 1.8.2b：视觉证据（找图 / 找色 / OCR）的单应用开关。
 *
 * 判定范式与明鉴完全一致 —— 显式关 → 显式开 → 跟随全局默认，
 * 两个名单互斥，「恢复默认」能把覆盖项一次清干净。
 */
class AppPolicyVisionTest {
    private val app = "com.demo"

    @Test
    fun followsGlobalDefaultWhenNeverTouched() {
        assertTrue(AppPolicies.visionOn(SettingsStore(), app))
        assertFalse(AppPolicies.visionOn(SettingsStore(defaultVisionOn = false), app))
    }

    @Test
    fun explicitListsBeatGlobalDefault() {
        val off = AppPolicies.withVisionOn(SettingsStore(defaultVisionOn = true), app, visionOn = false)
        assertFalse(AppPolicies.visionOn(off, app))
        val on = AppPolicies.withVisionOn(SettingsStore(defaultVisionOn = false), app, visionOn = true)
        assertTrue(AppPolicies.visionOn(on, app))
    }

    @Test
    fun twoListsStayExclusive() {
        var store = SettingsStore()
        store = AppPolicies.withVisionOn(store, app, visionOn = false)
        store = AppPolicies.withVisionOn(store, app, visionOn = true)
        assertEquals(listOf(app), store.visionOnApps)
        assertEquals(emptyList<String>(), store.visionOffApps)
    }

    @Test
    fun resetToDefaultClearsVisionOverride() {
        val store = AppPolicies.withVisionOn(SettingsStore(), app, visionOn = false)
        // 只动过视觉、没动四态，也算单独设置过，否则「恢复默认」这个入口出不来
        assertTrue(AppPolicies.isExplicit(store, emptySet(), app))
        val (reset, _) = AppPolicies.withDefault(store, emptySet(), app)
        assertFalse(AppPolicies.isVisionExplicit(reset, app))
        assertTrue(AppPolicies.visionOn(reset, app))
    }

    @Test
    fun globalDefaultChangeKeepsExplicitOverrides() {
        val store = AppPolicies.withVisionOn(SettingsStore(), app, visionOn = true)
        val next = AppPolicies.withDefaultVisionOn(store, false)
        assertTrue(AppPolicies.visionOn(next, app))
        assertFalse(AppPolicies.visionOn(next, "com.other"))
    }
}
