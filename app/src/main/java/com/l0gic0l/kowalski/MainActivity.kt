package com.l0gic0l.kowalski

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import com.l0gic0l.kowalski.ui.AppModel
import com.l0gic0l.kowalski.ui.Opening
import com.l0gic0l.kowalski.ui.Shell
import com.l0gic0l.kowalski.ui.motion.AnimationSpeed
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model by viewModels<AppModel>()
    private val opening = mutableStateOf<Opening?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AnimationSpeed.refresh(this)
        KowalskiApp.of(this).wake()
        if (savedInstanceState == null) opening.value = openingOf(intent)
        // The same recomposer setContent would make, except that animations run at the app's own speed.
        setContent(parent = window.decorView.createLifecycleAwareWindowRecomposer(AnimationSpeed, lifecycle)) { Shell(model, opening) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openingOf(intent)?.let { opening.value = it }
    }

    override fun onStart() {
        super.onStart()
        KowalskiApp.of(this).backstage.seen = true
        // The kit may have been fetched or deleted over there.
        lifecycleScope.launch { model.kit.look() }
        AnimationSpeed.refresh(this)
    }

    override fun onStop() {
        super.onStop()
        KowalskiApp.of(this).backstage.seen = false
    }

    companion object {
        internal fun openingOf(intent: Intent?): Opening? = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { Opening(text = it) } ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { Opening(file = it) }
            Intent.ACTION_VIEW -> if (intent.data?.scheme == "content") Opening(file = intent.data) else intent.data?.takeIf { it.scheme == "kowalski" && it.host == "join" }?.lastPathSegment?.let { Opening(code = it) }
            else -> null
        }
    }
}
