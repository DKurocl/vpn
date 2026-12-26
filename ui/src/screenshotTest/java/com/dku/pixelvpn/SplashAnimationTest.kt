package com.dku.pixelvpn

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import com.dku.pixelvpn.Status.Kind
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The splash drawable sampled on the JVM: the launcher icon in its white circle,
 * frame by frame. A strip (splash-anim.png, compared like every render) and every 20 ms in
 * build/screenshots/splashvid for a video.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w448dp-h960dp-night-xxhdpi")
class SplashAnimationTest {
    private fun field(o: Any, name: String): Any? {
        var c: Class<*>? = o.javaClass
        while (c != null) {
            runCatching { return c.getDeclaredField(name).apply { isAccessible = true }.get(o) }
            c = c.superclass
        }
        error("no $name on ${o.javaClass}")
    }

    private fun animation(id: Int): Pair<AnimatedVectorDrawable, android.animation.AnimatorSet> {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val avd = ctx.getDrawable(id) as AnimatedVectorDrawable
        AnimatedVectorDrawable::class.java.getDeclaredMethod("forceAnimationOnUI").apply { isAccessible = true }.invoke(avd)
        avd.start()
        return avd to (field(field(avd, "mAnimatorSet")!!, "mSet") as android.animation.AnimatorSet)
    }

    private val dir get() = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }

    private fun strip(name: String, frames: List<Bitmap>) {
        val cell = frames.first().width
        val strip = Bitmap.createBitmap(cell * frames.size, cell, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip)
        canvas.drawColor(Color.parseColor("#1B1B1F"))
        frames.forEachIndexed { i, frame -> canvas.drawBitmap(frame, i * cell.toFloat(), 0f, null) }
        File(dir, "$name.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Goldens.check(name, strip)
    }

    @Test fun launcherIcons() {
        assumeTrue(System.getProperty("screenshots") == "true")
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val icon = ctx.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        fun themed(bg: Int, ink: Int): AdaptiveIconDrawable {
            val foreground = requireNotNull(icon.monochrome?.constantState).newDrawable().mutate()
            foreground.setTint(ink)
            return AdaptiveIconDrawable(ColorDrawable(bg), foreground)
        }
        val icons = listOf(icon, themed(0xffe9ddff.toInt(), 0xff382662.toInt()),
            themed(0xff382662.toInt(), 0xffe9ddff.toInt()),
            requireNotNull(ctx.getDrawable(R.drawable.shortcut_on)),
            requireNotNull(ctx.getDrawable(R.drawable.shortcut_off)))
        strip("launcher", icons.map {
            val bitmap = Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888)
            it.setBounds(12, 12, 204, 204)
            it.draw(Canvas(bitmap))
            bitmap
        })
    }

    @Test fun splashFrames() {
        assumeTrue(System.getProperty("screenshots") == "true")
        val (avd, set) = animation(R.drawable.splash_icon)
        val cell = 360
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        fun draw(icon: Drawable): Bitmap {
            val bitmap = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawCircle(cell / 2f, cell / 2f, cell / 3f, white)
            icon.setBounds(0, 0, cell, cell)
            icon.draw(canvas)
            return bitmap
        }
        fun frame(at: Long): Bitmap {
            set.currentPlayTime = at
            return draw(avd)
        }
        check(set.totalDuration == 420L)
        val times = listOf(0L, 60L, 100L, 120L, 140L, 170L, 210L, 260L, 330L, set.totalDuration)
        val frames = times.map(::frame)
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val launcher = draw(requireNotNull(ctx.getDrawable(R.drawable.ic_launcher_foreground)))
        check(frames.last().sameAs(launcher))
        val middle = frame(160)
        check(frames.first().getPixel(150, 200) != Color.WHITE)
        check(middle.getPixel(150, 200) == Color.WHITE && middle.getPixel(210, 150) != Color.WHITE)
        check(frames.last().getPixel(210, 150) == Color.WHITE)
        strip("splash-anim", frames)
        val vid = File(dir, "splashvid").apply { mkdirs() }
        for (t in 0L..set.totalDuration step 20L) {
            File(vid, "%04d.png".format(t)).outputStream().use { frame(t).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        avd.stop()
    }

    @Test fun hostCanResolveTileVectorsFromAnotherPackage() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val host = app.createPackageContext("android", 0)
        for (res in listOf(R.drawable.ic_tile_off, R.drawable.ic_tile_link, R.drawable.ic_tile_on, R.drawable.ic_tile_unfill)) {
            val icon = Icon.createWithResource(app.packageName, res)
            val drawable = icon.loadDrawable(host)
            check(drawable is AnimationDrawable) { app.resources.getResourceName(res) }
        }
    }

    @Test fun firstToggleInEitherDirectionHasMotion() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        // Match Android 17 CommonTile: the first Animatable is stopped, even after a static icon.
        fun played(vararg states: Kind): List<Kind> {
            var previous: Kind? = null
            return states.filter { kind ->
                val icon = Icon.createWithResource(context, tileIcon(previous, kind, motion = true))
                val loaded = requireNotNull(icon.loadDrawable(context)?.constantState).newDrawable()
                previous = kind
                loaded is AnimationDrawable
            }.drop(1)
        }
        check(played(Kind.OFF, Kind.CONNECTING, Kind.CHECKING, Kind.PROTECTED) == listOf(Kind.CHECKING, Kind.PROTECTED))
        check(played(Kind.PROTECTED, Kind.DISCONNECTING, Kind.OFF) == listOf(Kind.DISCONNECTING, Kind.OFF))
        check(played(Kind.PROTECTED, Kind.OFF) == listOf(Kind.OFF))
        check(played(Kind.OFF, Kind.PROTECTED) == listOf(Kind.PROTECTED))
    }

    @Test fun tileKeepsTheRouteUnfilledUntilVerified() {
        check(tileIcon(Kind.PROTECTED, Kind.CHECKING, true) == R.drawable.ic_tile_unfill)
        check(tileIcon(Kind.CHECKING, Kind.PROTECTED, false) == R.drawable.ic_tile_on_still)
        check(tileIcon(Kind.PROTECTED, Kind.DISCONNECTING, false) == R.drawable.ic_tile_link_still)
        check(tileIcon(Kind.PROTECTED, Kind.OFF, false) == R.drawable.ic_tile_off_still)
        check(tileIcon(Kind.PROTECTED, Kind.PAUSED, true) == R.drawable.w_glyph_pause)
        check(tileIcon(Kind.PROTECTED, Kind.PROBLEM, true) == R.drawable.w_glyph_warning)
        for (kind in Kind.entries) {
            val icon = tileIcon(null, kind, false)
            check((icon == R.drawable.ic_tile_on_still) == (kind == Kind.PROTECTED))
            check(icon !in listOf(R.drawable.ic_tile_on, R.drawable.ic_tile_off, R.drawable.ic_tile_link, R.drawable.ic_tile_unfill))
        }
    }

    @Test fun tileFrames() {
        assumeTrue(System.getProperty("screenshots") == "true")
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        fun draw(icon: Drawable): Bitmap {
            val bitmap = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, bitmap.width, bitmap.height)
            icon.draw(Canvas(bitmap))
            return bitmap
        }
        val off = draw(requireNotNull(ctx.getDrawable(R.drawable.ic_tile_off_still)))
        val on = draw(requireNotNull(ctx.getDrawable(R.drawable.ic_tile_on_still)))
        val link = draw(requireNotNull(ctx.getDrawable(R.drawable.ic_tile_link_still)))
        for (kind in Kind.entries) {
            val resting = draw(requireNotNull(ctx.getDrawable(tileIcon(null, kind, true))))
            check(resting.sameAs(draw(requireNotNull(ctx.getDrawable(tileIcon(null, kind, false))))))
        }
        fun transition(id: Int, start: Bitmap, end: Bitmap): List<Bitmap> {
            val icon = ctx.getDrawable(id) as AnimationDrawable
            check(icon.isOneShot)
            val frames = (0 until icon.numberOfFrames).map {
                check(icon.getDuration(it) > 0)
                draw(icon.getFrame(it))
            }
            check(frames.first().sameAs(start) && frames.last().sameAs(end))
            check(frames.zipWithNext().count { (a, b) -> !a.sameAs(b) } >= 8)
            return (0..6).map { frames[it * frames.lastIndex / 6] }
        }
        strip("tile-anim", transition(R.drawable.ic_tile_link, off, link) +
            transition(R.drawable.ic_tile_on, link, on) + transition(R.drawable.ic_tile_unfill, on, link) +
            transition(R.drawable.ic_tile_off, link, off))
    }
}
