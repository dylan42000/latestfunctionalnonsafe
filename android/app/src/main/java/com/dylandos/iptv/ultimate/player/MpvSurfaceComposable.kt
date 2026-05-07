package com.dylandos.iptv.ultimate.player

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import timber.log.Timber

/**
 * MpvSurface — A Composable that hosts the MPV rendering surface.
 *
 * This wraps an Android [SurfaceView] and manages the lifecycle of
 * attaching/detaching the MPV renderer to the surface.
 *
 * Usage:
 * ```kotlin
 * MpvSurface(
 *     mpvWrapper = mpvPlayerWrapper,
 *     modifier = Modifier.fillMaxSize()
 * )
 * ```
 *
 * IMPORTANT: The SurfaceView must be created and the surface must be valid
 * before MPV can render to it. We handle this via [SurfaceHolder.Callback].
 * The surface is automatically detached when the Composable leaves composition.
 */
@Composable
fun MpvSurface(
    mpvWrapper: MpvPlayerWrapper,
    modifier: Modifier = Modifier,
    onSurfaceReady: () -> Unit = {},
) {
    // Track surface availability for consumers who need to know
    var surfaceReady by remember { mutableStateOf(false) }

    // Detach MPV from the surface when this Composable leaves the composition tree
    DisposableEffect(Unit) {
        onDispose {
            mpvWrapper.detachSurface()
        }
    }

    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        Timber.d("MPV surface created")
                        mpvWrapper.attachSurface(this@apply)
                        surfaceReady = true
                        onSurfaceReady()
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int
                    ) {
                        // MPV handles resize internally once the surface is attached.
                        Timber.d("MPV surface changed: ${width}x${height}")
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        Timber.d("MPV surface destroyed")
                        mpvWrapper.detachSurface()
                        surfaceReady = false
                    }
                })
            }
        },
        modifier = modifier,
    )
}
