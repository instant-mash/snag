package com.snagapp.downloader

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.os.Build
import android.os.Bundle

/**
 * Snag's bottom sheets live in see-through activities. Android's default activity/task animation
 * would show a full-screen window sliding in and out around the sheet, so these turn it off; the
 * sheet's own slide animation is all the user sees.
 */
@Suppress("DEPRECATION")
fun Activity.disableOpenAnimation() {
    if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
    else overridePendingTransition(0, 0)
}

@Suppress("DEPRECATION")
fun Activity.disableCloseAnimation() {
    if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
    else overridePendingTransition(0, 0)
}

/** Launch options with no window animation, for starting a sheet from outside an activity. */
fun noAnimationOptions(context: Context): Bundle? =
    ActivityOptions.makeCustomAnimation(context, 0, 0).toBundle()
