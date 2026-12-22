package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.ui.text.input.ImeAction
import org.junit.Assert.assertEquals
import org.junit.Test

class LwqTextFieldKeyboardActionsTest {
    private val scope = object : KeyboardActionScope {
        override fun defaultKeyboardAction(imeAction: ImeAction) {
            error("LwqTextField mappings must invoke onImeAction directly")
        }
    }

    @Test
    fun searchImeActionInvokesCallback() {
        var calls = 0
        val actions = lwqTextFieldKeyboardActions { calls += 1 }

        actions.onSearch?.invoke(scope)

        assertEquals(1, calls)
    }

    @Test
    fun doneGoAndSendImeActionsKeepInvokingCallback() {
        var calls = 0
        val actions = lwqTextFieldKeyboardActions { calls += 1 }

        actions.onDone?.invoke(scope)
        actions.onGo?.invoke(scope)
        actions.onSend?.invoke(scope)

        assertEquals(3, calls)
    }

    @Test
    fun missingCallbackIsSafeForEveryMappedAction() {
        val actions = lwqTextFieldKeyboardActions(null)

        actions.onDone?.invoke(scope)
        actions.onGo?.invoke(scope)
        actions.onSend?.invoke(scope)
        actions.onSearch?.invoke(scope)
    }
}
