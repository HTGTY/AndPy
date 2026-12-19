package canner.andpy

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.WebView

/**
 * WebView with IME suggestions disabled at the InputConnection level.
 *
 * Acode's Android app (also CodeMirror 6 in a WebView) uses the same native
 * approach in its AppWebView: by default it runs keyboard mode
 * "NO_SUGGESTIONS_AGGRESSIVE", which sets
 *   TYPE_TEXT_FLAG_NO_SUGGESTIONS | TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
 * on every InputConnection.
 *
 * With Gboard-style predictive text enabled, Chrome 96 WebView runs IME
 * composition/autocorrect inside CodeMirror's contenteditable. Restyling a
 * word for syntax highlighting right after typing a space then makes the
 * WebView put the caret back before the highlighted word. Disabling
 * suggestions at the native layer avoids that composing path entirely.
 */
class AndPyWebView(context: Context) : WebView(context) {
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs)
        outAttrs.inputType =
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        return connection
    }
}
