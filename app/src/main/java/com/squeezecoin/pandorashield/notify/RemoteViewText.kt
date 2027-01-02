package com.squeezecoin.pandorashield.notify

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.RemoteViews

object RemoteViewText {
    fun collect(context: Context, packageName: String, vararg views: RemoteViews?): String {
        val host = try {
            context.createPackageContext(packageName, Context.CONTEXT_IGNORE_SECURITY)
        } catch (_: Exception) {
            context
        }
        val lines = mutableListOf<String>()
        views.forEach { remote ->
            if (remote == null) return@forEach
            try {
                val root = remote.apply(host, FrameLayout(host))
                collectViews(root, lines)
            } catch (_: Exception) {
                try {
                    val root = remote.apply(context, FrameLayout(context))
                    collectViews(root, lines)
                } catch (_: Exception) {
                }
            }
        }
        return lines.distinct().joinToString("\n")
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
