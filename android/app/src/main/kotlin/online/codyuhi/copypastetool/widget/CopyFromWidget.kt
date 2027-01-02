package online.codyuhi.copypastetool.widget

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import online.codyuhi.copypastetool.CopyPasteApplication
import online.codyuhi.copypastetool.data.db.ButtonEntity

/** Copies a snippet that has nothing to fill in. The app stays closed. */
class CopyAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val stored = context.repository.storedSnippets.first()
        val button = stored.favorites.find { it.widgetKey == parameters[KEY] }
        val text = button?.let { textWithoutPrompt(it, stored) }
        if (text == null) {
            // Changed since the widget was drawn. Show the current state instead.
            FavoritesWidget.refresh(context)
        } else {
            copyFromWidget(context, button, text)
        }
    }

    companion object {
        val KEY = ActionParameters.Key<String>("snippet")
    }
}

private val _copiedKey = MutableStateFlow<String?>(null)

/** The snippet whose row currently says "Copied". */
val copiedKey: StateFlow<String?> = _copiedKey.asStateFlow()

/**
 * Android hides toasts of an app in the background that may not post notifications,
 * so the widget itself confirms the copy. Returns when the confirmation is over.
 */
suspend fun copyFromWidget(context: Context, button: ButtonEntity, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText(button.buttonName, text))
    context.repository.recordStoredCopy(button.uid)

    _copiedKey.value = button.widgetKey
    FavoritesWidget.refresh(context)
    delay(CONFIRMATION_MS)
    if (_copiedKey.compareAndSet(button.widgetKey, null)) FavoritesWidget.refresh(context)
}

private const val CONFIRMATION_MS = 3_000L

internal val Context.repository get() = (applicationContext as CopyPasteApplication).container.copyPasteRepository
