package online.codyuhi.copypastetool.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.GridCells
import androidx.glance.appwidget.lazy.LazyVerticalGrid
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import online.codyuhi.copypastetool.CopyPasteApplication
import online.codyuhi.copypastetool.MainActivity
import online.codyuhi.copypastetool.R
import online.codyuhi.copypastetool.ui.theme.CedarColors
import online.codyuhi.copypastetool.ui.theme.CedarDark
import online.codyuhi.copypastetool.ui.theme.CedarLight
import online.codyuhi.copypastetool.ui.theme.ThemeMode

private data class WidgetState(val snippets: List<WidgetSnippet>, val theme: ThemeMode)

/** Lists the favorites and copies one with a tap. */
class FavoritesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(TINY, NARROW, WIDE_TINY, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val states = states(context)
        val initial = states.first()
        provideContent {
            val state by states.collectAsState(initial)
            val copied by copiedKey.collectAsState()
            WidgetContent(state, copied)
        }
    }

    companion object {
        private val TINY = DpSize(100.dp, 40.dp)
        private val NARROW = DpSize(100.dp, 130.dp)
        private val WIDE_TINY = DpSize(300.dp, 40.dp)
        private val WIDE = DpSize(300.dp, 130.dp)

        private fun states(context: Context): Flow<WidgetState> {
            val container = (context.applicationContext as CopyPasteApplication).container
            return combine(container.copyPasteRepository.storedSnippets, container.settingsRepository.themeMode) { stored, theme ->
                WidgetState(widgetSnippets(stored), theme)
            }.distinctUntilChanged()
        }

        /** Redraws the widgets when favorites or the theme change, for as long as the process runs. */
        suspend fun keepUpdated(context: Context) = states(context).collect { refresh(context) }

        suspend fun refresh(context: Context) = FavoritesWidget().updateAll(context)
    }
}

class FavoritesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FavoritesWidget()
}

/** A Cedar color in the theme chosen in the app, which may differ from the system's. */
private fun ThemeMode.color(pick: (CedarColors) -> Color): ColorProvider = when (this) {
    ThemeMode.Light -> ColorProvider(pick(CedarLight))
    ThemeMode.Dark -> ColorProvider(pick(CedarDark))
    ThemeMode.System -> ColorProvider(day = pick(CedarLight), night = pick(CedarDark))
}

@Composable
private fun WidgetContent(state: WidgetState, copied: String?) {
    val theme = state.theme
    val size = LocalSize.current
    val openApp = actionStartActivity(
        Intent(Intent.ACTION_VIEW, "copypaste://favorites".toUri(), LocalContext.current, MainActivity::class.java)
    )

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(theme.color { it.surface })
            .cornerRadius(16.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        if (size.height >= 130.dp) {
            Box(
                modifier = GlanceModifier.fillMaxWidth().height(36.dp).padding(horizontal = 6.dp).clickable(openApp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "Favorites",
                    style = TextStyle(color = theme.color { it.ink }, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
            }
        }
        if (state.snippets.isEmpty()) {
            Box(modifier = GlanceModifier.fillMaxSize().clickable(openApp), contentAlignment = Alignment.Center) {
                Text(
                    text = "Star a snippet in the app to copy it from here.",
                    style = TextStyle(color = theme.color { it.ink3 }, fontSize = 13.sp)
                )
            }
        } else {
            val columns = if (size.width >= 300.dp) 2 else 1
            LazyVerticalGrid(gridCells = GridCells.Fixed(columns), modifier = GlanceModifier.fillMaxSize()) {
                items(state.snippets) { SnippetRow(it, isCopied = it.key == copied, theme = theme) }
            }
        }
    }
}

@Composable
private fun SnippetRow(snippet: WidgetSnippet, isCopied: Boolean, theme: ThemeMode) {
    val action = if (snippet.needsPrompt) {
        actionStartActivity(SnippetPromptActivity.intent(LocalContext.current, snippet.key))
    } else {
        actionRunCallback<CopyAction>(actionParametersOf(CopyAction.KEY to snippet.key))
    }
    // The outer padding is the gap between rows.
    Box(modifier = GlanceModifier.fillMaxWidth().padding(2.dp)) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(48.dp)
                .background(theme.color { if (isCopied) it.spruce else it.inset })
                .cornerRadius(8.dp)
                .padding(horizontal = 12.dp)
                .clickable(action),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isCopied) "Copied" else snippet.name,
                style = TextStyle(
                    color = theme.color { if (isCopied) it.onSpruce else it.ink },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
            Spacer(modifier = GlanceModifier.width(8.dp))
            if (snippet.needsPrompt && !isCopied) {
                Text(text = "{…}", style = TextStyle(color = theme.color { it.brand }, fontSize = 13.sp, fontWeight = FontWeight.Bold))
            } else {
                Image(
                    provider = ImageProvider(if (isCopied) R.drawable.ic_widget_check else R.drawable.ic_widget_copy),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(theme.color { if (isCopied) it.onSpruce else it.ink3 }),
                    modifier = GlanceModifier.size(16.dp)
                )
            }
        }
    }
}
