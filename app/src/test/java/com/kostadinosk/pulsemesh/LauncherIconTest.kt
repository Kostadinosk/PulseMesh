package com.kostadinosk.pulsemesh

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.TacticalNotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun drawableId(name: String): Int {
        val id = app.resources.getIdentifier(name, "drawable", app.packageName)
        assertNotEquals("missing drawable $name", 0, id)
        return id
    }

    /** Draws the 108 dp canvas at 4 px per dp. */
    private fun render(name: String): IntArray {
        val drawable = app.getDrawable(drawableId(name))!!
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, SIZE, SIZE)
        drawable.draw(Canvas(bitmap))
        return IntArray(SIZE * SIZE).also { bitmap.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
    }

    private fun layer(mipmap: Int, tag: String): Int {
        val parser = app.resources.getXml(mipmap)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == tag) {
                return parser.getAttributeResourceValue(ANDROID_NS, "drawable", 0)
            }
        }
        return 0
    }

    private fun assertOneOpaqueColor(name: String) {
        val drawn = render(name).filter { it ushr 24 != 0 }
        assertTrue("$name is empty", drawn.isNotEmpty())
        val solid = drawn.filter { it ushr 24 == 255 }
        // Only the anti-aliased edges may be see-through.
        assertTrue("$name has see-through parts", solid.size > drawn.size * 0.85)
        assertEquals("$name uses more than one color", 1, solid.toSet().size)
    }

    @Test
    fun `both launcher icons have their own themed layer`() {
        val monochrome = drawableId("ic_launcher_monochrome")
        assertEquals(monochrome, layer(R.mipmap.ic_launcher, "monochrome"))
        assertEquals(monochrome, layer(R.mipmap.ic_launcher_round, "monochrome"))
    }

    @Test
    fun `themed drawing uses one opaque color`() {
        assertOneOpaqueColor("ic_launcher_monochrome")
    }

    @Test
    fun `drawings stay inside the 66 dp safe circle`() {
        for (name in listOf("ic_launcher_foreground", "ic_launcher_monochrome")) {
            val pixels = render(name)
            var farthest = 0.0
            pixels.forEachIndexed { i, pixel ->
                if (pixel ushr 24 != 0) {
                    farthest = maxOf(farthest, hypot(i % SIZE + 0.5 - SIZE / 2, i / SIZE + 0.5 - SIZE / 2))
                }
            }
            assertTrue("$name is empty", farthest > 0)
            assertTrue("$name reaches ${farthest / 4} dp from the center", farthest <= 33 * 4)
        }
    }

    @Test
    fun `Wi-Fi invite notification uses a single color icon`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        TacticalNotificationManager(app).showWifiInviteNotification("Alex", "node-1", "Unverified", "DIRECT-x")

        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = shadowOf(manager).allNotifications.single()
        assertEquals(drawableId("ic_notification"), posted.smallIcon.resId)
        assertOneOpaqueColor("ic_notification")
    }

    private companion object {
        const val SIZE = 432
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
