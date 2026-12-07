// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import androidx.car.app.OnDoneCallback
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.theme.Mate
import net.prototux.aare.host.templates.RenderTemplate
import net.prototux.aare.host.templates.TemplateHost
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The template apps' screens with their actions (System I-187, random review 07.12.2026: `ActionsUi`): a pane with a
 * primary and a second button, a header with back and a titled action; a list with an action strip and a floating action.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class TemplatesPreview {
    @get:Rule val rule = createComposeRule()

    private val host = object : TemplateHost {
        override val driving = false
        override val night = true
        override val appLabel = "ABRP"
        override fun contentLimit(type: Int) = 6
        override val done = object : OnDoneCallback {}
        override fun back() {}
        override fun loadIcon(icon: CarIcon, sizePx: Int): ImageBitmap? = null
        override fun showParkedOnlyMessage() {}
        @Composable override fun MapSurface(modifier: Modifier) = Box(modifier)
        override fun setVisibleArea(left: Int, top: Int, right: Int, bottom: Int) {}
        override fun setStableArea(left: Int, top: Int, right: Int, bottom: Int) {}
        override fun mapScroll(dx: Float, dy: Float) {}
        override fun mapFling(vx: Float, vy: Float) {}
        override fun mapScale(focusX: Float, focusY: Float, factor: Float) {}
        override fun mapClick(x: Float, y: Float) {}
    }

    private fun action(title: String, primary: Boolean = false, enabled: Boolean = true) = Action.Builder().setTitle(title).setOnClickListener {}
        .apply { if (primary) setFlags(Action.FLAG_PRIMARY) }.setEnabled(enabled).build()

    private fun shot(name: String, template: Template) {
        Mate.init(ApplicationProvider.getApplicationContext())
        rule.shootCar(name) { Box(Modifier.fillMaxSize().padding(top = 122.dp, bottom = 121.dp)) { RenderTemplate(template, host, Modifier.fillMaxSize()) } }
    }

    @Test fun pane() { if (System.getProperty("preview") == null) return
        val pane = Pane.Builder()
            .addRow(Row.Builder().setTitle("Ionity Hilden").addText("142 km · Ankunft 18 %").build())
            .addRow(Row.Builder().setTitle("Laden bis 80 %").addText("etwa 24 min").build())
            .addAction(action("Route starten", primary = true)).addAction(action("Später"))
            .build()
        shot("i187-vorlage-pane", PaneTemplate.Builder(pane)
            .setHeader(Header.Builder().setTitle("Ladestopp").setStartHeaderAction(Action.BACK).addEndHeaderAction(action("Mehr")).build()).build())
    }

    /** I-187 (f): an off primary key fades as a whole, not only its text. */
    @Test fun paneOff() { if (System.getProperty("preview") == null) return
        val pane = Pane.Builder()
            .addRow(Row.Builder().setTitle("Ionity Hilden").addText("Belegt").build())
            .addAction(action("Route starten", primary = true, enabled = false)).addAction(action("Später"))
            .build()
        shot("i187-vorlage-taste-aus", PaneTemplate.Builder(pane)
            .setHeader(Header.Builder().setTitle("Ladestopp").setStartHeaderAction(Action.BACK).build()).build())
    }

    @Test fun list() { if (System.getProperty("preview") == null) return
        val items = ItemList.Builder().apply {
            listOf("Zuhause", "Arbeit", "Ionity Hilden", "EnBW Langenfeld").forEach { addItem(Row.Builder().setTitle(it).setOnClickListener {}.build()) }
        }.build()
        @Suppress("DEPRECATION")
        shot("i187-vorlage-liste", ListTemplate.Builder().setSingleList(items).setTitle("Ziele").setHeaderAction(Action.BACK)
            .setActionStrip(ActionStrip.Builder().addAction(action("Suchen")).build())
            .build())
    }
}
