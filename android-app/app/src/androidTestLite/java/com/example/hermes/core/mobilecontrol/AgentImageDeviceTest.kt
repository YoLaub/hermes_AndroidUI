package com.example.hermes.core.mobilecontrol

import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/** The real gallery: a valid image appears in Pictures/Hermes, anything else leaves nothing behind. */
@RunWith(AndroidJUnit4::class)
class AgentImageDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val startedAt = System.currentTimeMillis()

    /** Only this app's own images are visible without a permission, so nothing of the user's is ever touched. */
    private fun savedByThisTest(): List<Pair<Long, String>> = buildList {
        val columns = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH)
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, columns, null, null, null)!!.use {
            while (it.moveToNext()) {
                val stamp = Regex("hermes-(\\d+)\\.png").matchEntire(it.getString(1))?.groupValues?.get(1)?.toLong() ?: continue
                if (stamp >= startedAt) add(it.getLong(0) to it.getString(2))
            }
        }
    }

    @After fun removeOwnImages() = savedByThisTest().forEach { (id, _) ->
        context.contentResolver.delete(android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), null, null)
    }

    @Test fun aValidImageLandsInTheGallery() = runBlocking {
        AgentImageSaver(context).save { Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals(listOf("Pictures/Hermes/"), savedByThisTest().map { it.second })
    }

    @Test fun somethingThatIsNotAnImageLeavesNothing() {
        assertThrows(IOException::class.java) { runBlocking { AgentImageSaver(context).save { it.write("<html>".toByteArray()) } } }
        assertTrue(savedByThisTest().isEmpty())
        assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.startsWith("agent-image-") })
    }
}
