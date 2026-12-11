package com.craftexpress.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutScreenCatalogTest {

    @Test
    fun discordInviteUrlMatchesExpectedCommunityLink() {
        assertEquals("https://discord.gg/ahzZMZ5BHk", ABOUT_DISCORD_URL)
    }

    @Test
    fun openSourceLicenseCatalogCoversThirdPartyDependencies() {
        val names = CraftExpressOpenSourceLicenses.map { it.name }
        assertTrue(names.any { it.contains("Jetpack Compose", ignoreCase = true) })
        assertTrue(names.any { it.contains("AndroidX", ignoreCase = true) })
        assertTrue(names.any { it.contains("Coroutines", ignoreCase = true) })
        assertTrue(names.any { it.contains("Coil", ignoreCase = true) })
        assertTrue(names.any { it.contains("Backdrop", ignoreCase = true) })
        assertTrue(names.any { it.contains("MediaPipe", ignoreCase = true) })
        assertTrue(names.any { it.contains("TensorFlow Lite", ignoreCase = true) })

        CraftExpressOpenSourceLicenses.forEach { entry ->
            assertTrue(entry.name.isNotBlank())
            assertTrue(entry.artifact.isNotBlank())
            assertTrue(entry.license.isNotBlank())
        }
    }
}
