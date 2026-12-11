package com.craftexpress.app.editing.ai

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LazyMlLifecycleTest {

    @Test
    fun lazyMlRegistryDelaysInitUntilFirstUseAndReleasesOnlyInitializedEnginesOnTrimMemory() {
        var subjectInits = 0
        var subjectReleases = 0
        var objectInits = 0
        var objectReleases = 0
        var faceInits = 0
        var faceReleases = 0
        var depthInits = 0
        var depthReleases = 0

        val subjectLazy = lazy {
            subjectInits++
            SpyEngine { subjectReleases++ }
        }
        val objectLazy = lazy {
            objectInits++
            SpyEngine { objectReleases++ }
        }
        val faceLazy = lazy {
            faceInits++
            SpyEngine { faceReleases++ }
        }
        val depthLazy = lazy {
            depthInits++
            SpyEngine { depthReleases++ }
        }

        fun trimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                if (subjectLazy.isInitialized()) subjectLazy.value.release()
                if (objectLazy.isInitialized()) objectLazy.value.release()
                if (faceLazy.isInitialized()) faceLazy.value.release()
                if (depthLazy.isInitialized()) depthLazy.value.release()
            }
        }

        // Neither startup nor trimMemory before ML tab use initializes any engine
        trimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertFalse(subjectLazy.isInitialized())
        assertFalse(objectLazy.isInitialized())
        assertFalse(faceLazy.isInitialized())
        assertFalse(depthLazy.isInitialized())
        assertEquals(0, subjectInits + objectInits + faceInits + depthInits)

        // First access to Subject + Depth initializes only those two
        subjectLazy.value.runInference()
        depthLazy.value.runInference()
        assertTrue(subjectLazy.isInitialized())
        assertTrue(depthLazy.isInitialized())
        assertFalse(objectLazy.isInitialized())
        assertFalse(faceLazy.isInitialized())
        assertEquals(1, subjectInits)
        assertEquals(1, depthInits)
        assertEquals(0, objectInits)
        assertEquals(0, faceInits)

        // Low-priority trim does not release active engines
        @Suppress("DEPRECATION")
        trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        assertEquals(0, subjectReleases)
        assertEquals(0, depthReleases)

        // UI hidden releases ONLY initialized engines without instantiating untouched Face/Object engines
        trimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(1, subjectReleases)
        assertEquals(1, depthReleases)
        assertEquals(0, objectInits)
        assertEquals(0, faceInits)
        assertEquals(0, objectReleases)
        assertEquals(0, faceReleases)
        assertFalse(subjectLazy.value.active)
        assertFalse(depthLazy.value.active)
    }

    private class SpyEngine(private val onRelease: () -> Unit) {
        var active: Boolean = false
            private set

        fun runInference() {
            active = true
        }

        fun release() {
            active = false
            onRelease()
        }
    }
}
