package com.squeezecoin.pandorashield.notify

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.RemoteViews

object RemoteViewText {
    fun collect(context: Context, packageName: String, vararg views: RemoteViews?): String {
        // Do not inflate third-party RemoteViews. A crafted layout can crash the listener.
        return ""
    }

    private fun collectViews(view: View, out: MutableList<String>) {
        if (view is TextView) {
            val text = view.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) out += text
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collectViews(view.getChildAt(i), out)
        }
    }
}
