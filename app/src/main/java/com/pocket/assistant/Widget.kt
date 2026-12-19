package com.pocket.assistant

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home-screen widget: tap the bar to ask, or 🗣 for a voice chat. */
class PocketWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(ctx, 11,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_ASK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        val voice = PendingIntent.getActivity(ctx, 12,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_VOICE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        for (id in ids) {
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            v.setOnClickPendingIntent(R.id.widget_root, open)
            v.setOnClickPendingIntent(R.id.widget_ask, open)
            v.setOnClickPendingIntent(R.id.widget_voice, voice)
            manager.updateAppWidget(id, v)
        }
    }
}
