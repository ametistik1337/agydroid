package dev.borich.agydroid.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * Custom TextToolbar for assistant messages that adds "Цитата" as the first action item
 * in Android's native floating text selection menu.
 */
class QuoteTextToolbar(
    private val view: View,
    private val onQuote: (String) -> Unit
) : TextToolbar {
    private var actionMode: ActionMode? = null

    override val status: TextToolbarStatus
        get() = if (actionMode != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

    override fun hide() {
        actionMode?.finish()
        actionMode = null
    }

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        actionMode?.finish()

        val callback = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                // First item in floating toolbar: "Цитата" (order 0)
                val quoteItem = menu.add(Menu.NONE, 10001, 0, "Цитата")
                quoteItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)

                if (onCopyRequested != null) {
                    val copyItem = menu.add(Menu.NONE, android.R.id.copy, 1, android.R.string.copy)
                    copyItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                }

                if (onSelectAllRequested != null) {
                    val selectAllItem = menu.add(Menu.NONE, android.R.id.selectAll, 2, android.R.string.selectAll)
                    selectAllItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                }
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when (item.itemId) {
                    10001 -> {
                        // Quote clicked: populate clipboard via Compose's copy handler, then attach as quote
                        onCopyRequested?.invoke()
                        val clipboard = view.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = clipboard.primaryClip
                        val quotedText = if (clip != null && clip.itemCount > 0) {
                            clip.getItemAt(0).coerceToText(view.context).toString()
                        } else ""

                        if (quotedText.isNotBlank()) {
                            onQuote(quotedText)
                        }
                        mode.finish()
                        return true
                    }
                    android.R.id.copy -> {
                        onCopyRequested?.invoke()
                        mode.finish()
                        return true
                    }
                    android.R.id.selectAll -> {
                        onSelectAllRequested?.invoke()
                        return true
                    }
                }
                return false
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                actionMode = null
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
                outRect.set(
                    rect.left.toInt(),
                    rect.top.toInt(),
                    rect.right.toInt(),
                    rect.bottom.toInt()
                )
            }
        }

        actionMode = view.startActionMode(callback, ActionMode.TYPE_FLOATING)
    }
}
