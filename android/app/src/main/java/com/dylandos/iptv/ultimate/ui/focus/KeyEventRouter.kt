package com.dylandos.iptv.ultimate.ui.focus

import androidx.compose.ui.input.key.Key

/**
 * Firestick 4K remote key codes.
 * DPAD_CENTER / OK = 23, BACK = 4, MENU = 82
 * Media keys: PLAY_PAUSE = 85, FF = 90, RW = 89 (alt: 87/86)
 */
object FirestickKeyMap {
    val DPAD_UP         = Key(19)
    val DPAD_DOWN       = Key(20)
    val DPAD_LEFT       = Key(21)
    val DPAD_RIGHT      = Key(22)
    val DPAD_CENTER     = Key(23)
    val BACK            = Key(4)
    val MENU            = Key(82)
    val PLAY_PAUSE      = Key(85)
    val FAST_FORWARD    = Key(90)
    val REWIND          = Key(89)
    val FAST_FORWARD2   = Key(87)
    val REWIND2         = Key(86)

    fun isConfirmKey(key: Key): Boolean =
        key == DPAD_CENTER || key == Key.Enter || key == Key.NumPadEnter

    fun isBackKey(key: Key): Boolean =
        key == BACK || key == Key.Escape

    fun isPlaybackKey(key: Key): Boolean =
        key == PLAY_PAUSE || key == FAST_FORWARD || key == REWIND ||
        key == FAST_FORWARD2 || key == REWIND2
}
