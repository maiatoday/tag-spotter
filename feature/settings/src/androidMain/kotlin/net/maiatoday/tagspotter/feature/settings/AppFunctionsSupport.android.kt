package net.maiatoday.tagspotter.feature.settings

import android.os.Build

actual fun isAppFunctionsSupported(): Boolean = Build.VERSION.SDK_INT >= 36
