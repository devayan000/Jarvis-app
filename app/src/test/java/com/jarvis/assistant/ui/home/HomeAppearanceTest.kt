package com.jarvis.assistant.ui.home

import org.junit.Assert.*
import org.junit.Test

class HomeAppearanceTest {
    @Test fun animeIsTheDefaultAndUsesTheLayeredAsset() {
        assertEquals("anime_girl", HomeAppearance.normalize(null))
        assertEquals("anime_girl", HomeAppearance.normalize("unknown"))
        assertEquals("file:///android_asset/avatar.html?embedded=1", HomeAppearance.assetUrl(null))
    }
    @Test fun everyOrbSelectionLoadsItsOwnSavedStyle() {
        assertEquals(HomeAppearance.keys.size, HomeAppearance.labels.size)
        for (key in HomeAppearance.keys.drop(1)) {
            assertEquals(key, HomeAppearance.normalize(key))
            assertEquals("file:///android_asset/orb.html?embedded=1&style=$key", HomeAppearance.assetUrl(key))
        }
        assertEquals(5, HomeAppearance.keys.drop(1).size)
    }
}
