package com.lwq.baoku

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One delivery of an intent to [MainActivity].
 *
 * A deep link is a command, not a value: `lwq://task/7` sent twice is two separate requests.
 * [Intent] compares structurally, so storing the intent itself in Compose state would make the
 * second delivery look like "nothing changed" and the detail page would never open again.
 * [id] is what makes every delivery a distinct state value.
 */
data class DeepLinkDelivery(val intent: Intent, val id: Long)

class MainActivity : ComponentActivity() {
    private var deepLinkDelivery by mutableStateOf<DeepLinkDelivery?>(null)
    private var deliveryCount = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cold start: this is the launching intent, which Navigation consumes on its own while
        // it sets up the graph (see BaokuApp). Publishing it here only seeds the same observable
        // state the hot path uses, so the two paths cannot drift apart.
        publish(intent)
        enableEdgeToEdge()
        setContent { BaokuApp(deepLinkDelivery) }
    }

    // A VIEW intent for a running app reaches this instance instead of reaching onCreate, and
    // before this override nobody looked at it: the task list stayed on screen. `setIntent`
    // keeps `getIntent()` truthful for anything that reads the activity's intent later.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        publish(intent)
    }

    /** Latest intent, tagged with a monotonic id so repeated deliveries stay observable. */
    private fun publish(intent: Intent?) {
        if (intent == null) return
        deliveryCount += 1
        deepLinkDelivery = DeepLinkDelivery(intent, deliveryCount)
    }
}
