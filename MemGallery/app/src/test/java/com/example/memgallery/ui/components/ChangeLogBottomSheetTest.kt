package com.example.memgallery.ui.components

import android.widget.TextView
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.memgallery.ui.theme.MemTokens
import com.example.memgallery.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The What's New changelog body must follow the active scheme, never hard-coded white. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ChangeLogBottomSheetTest {

    @Test
    fun lightThemeTextUsesOnSurfaceAndIsReadable() {
        val context = RuntimeEnvironment.getApplication()
        val scheme = lightColorScheme(
            surface = MemTokens.Light.surface,
            onSurface = MemTokens.Light.onSurface,
            primary = MemTokens.Light.primary,
        )
        val textView = TextView(context)

        applyChangeLogThemeColors(textView, scheme)

        val color = Color(textView.currentTextColor)
        assertEquals(MemTokens.Light.onSurface.toArgb(), textView.currentTextColor)
        assertTrue(
            "changelog text contrast ${contrastRatio(color, scheme.surface)}",
            contrastRatio(color, scheme.surface) >= 4.5f
        )
        assertEquals(MemTokens.Light.primary.toArgb(), textView.linkTextColors.defaultColor)
    }
}
