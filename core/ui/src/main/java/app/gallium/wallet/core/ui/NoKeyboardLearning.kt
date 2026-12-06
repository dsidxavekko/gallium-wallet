package app.gallium.wallet.core.ui

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/**
 * Asks the keyboard not to learn what is typed into the text fields in [content] (IME_FLAG_NO_PERSONALIZED_LEARNING),
 * for passwords and other secrets.
 *
 * Compose never sets this flag itself, whatever the KeyboardOptions: password keyboard types only turn autocorrect
 * off. So the flag is added to the EditorInfo after the text field has filled it in.
 */
@Composable
fun NoKeyboardLearning(content: @Composable () -> Unit) = InterceptPlatformTextInput(
    interceptor = { request, next ->
        next.startInputMethod(object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
                request.createInputConnection(outAttributes).also {
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
        })
    },
    content = content,
)
