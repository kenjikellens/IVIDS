package com.kenjigames.ivids.home

import kotlinx.serialization.json.*
import kotlin.test.*

class ProfileSettingsEditorTest {
    @Test
    fun savesOnlyAllowedLanguageAndRgbAndPassesTypedValuesToOwner() {
        val initial = ProfilePreferences("en", "#46d369", false, false)
        val writes = mutableListOf<ProfilePreferences>()
        val editor = ProfileSettingsEditor(CatalogProfileInput(initial, listOf("en", "nl"), null)) {
            writes.add(it)
        }
        assertFalse(editor.save(initial.copy(language = "fr")))
        assertFalse(editor.save(initial.copy(accent = "#123")))
        val next = initial.copy(language = "nl", accent = "#1122AA", includeAdult = true, dataSaver = true)
        assertTrue(editor.save(next))
        assertEquals(listOf(next), writes)
    }

    @Test
    fun decodesMalformedOptionalFieldsSafelyAndEmitsOnlyAllowlistedDisplayData() {
        val input = CatalogProfileBridge.decode(buildJsonObject {
            put("language", "../../invalid")
            put("languages", buildJsonArray {
                add("en"); add("nl"); add("nl"); add(10); add(buildJsonObject {})
            })
            put("account", buildJsonObject {})
            put("accent", "broken")
            put("includeAdult", buildJsonObject {})
            put("dataSaver", true)
            put("unrelated", "ignored")
        })
        assertEquals(listOf("en", "nl"), input.availableLanguages)
        assertNull(input.accountName)
        assertEquals(ProfilePreferences("en", "#46d369", false, true), input.preferences)
        assertEquals(setOf("language", "accent", "includeAdult", "dataSaver"),
            CatalogProfileBridge.encode(input.preferences).keys)
    }
}
