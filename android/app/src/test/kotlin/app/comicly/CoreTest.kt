package app.comicly

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * For every test that uses the real core. Each class loader registers the core's callbacks anew with
 * the one native library, so in a JVM that mixes loaders only the latest still gets events. These
 * settings are the screenshot tests', which puts all core tests in that one Robolectric sandbox.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
abstract class CoreTest
