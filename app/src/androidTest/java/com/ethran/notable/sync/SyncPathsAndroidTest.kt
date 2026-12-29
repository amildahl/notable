package com.ethran.notable.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncPathsAndroidTest {

    @Test(timeout = 10000)
    fun app_context_and_sync_paths_are_valid() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.ethran.notable.personal", appContext.packageName)

        assertEquals("/notable-personal", SyncPaths.rootDir())
        assertEquals("/notable-personal/notebooks", SyncPaths.notebooksDir())
        assertEquals("/notable-personal/deletions", SyncPaths.tombstonesDir())
        assertEquals("/notable-personal/folders.json", SyncPaths.foldersFile())
    }
}

