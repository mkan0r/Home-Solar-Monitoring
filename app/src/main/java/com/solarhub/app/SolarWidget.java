package com.solarhub.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.widget.RemoteViews;

import com.solarhub.app.core.Json;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/** Home-screen widget: solar, house and grid right now, plus today's savings. */
public class SolarWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "com.solarhub.app.WIDGET_REFRESH";

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) manager.updateAppWidget(id, build(context, false));
        RefreshJobService.schedule(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (ACTION_REFRESH.equals(intent.getAction())) {
            AppWidgetManager m = AppWidgetManager.getInstance(context);
            for (int id : m.getAppWidgetIds(new ComponentName(context, SolarWidget.class))) {
                m.updateAppWidget(id, build(context, true));
            }
            RefreshJobService.runNow(context);
        }
    }

    static void updateAll(Context context) {
        AppWidgetManager m = AppWidgetManager.getInstance(context);
        int[] ids = m.getAppWidgetIds(new ComponentName(context, SolarWidget.class));
        if (ids == null || ids.length == 0) return;
        RemoteViews v = build(context, false);
        for (int id : ids) m.updateAppWidget(id, v);
    }

    static String kw(Double w) {
        if (w == null) return "—";
        return String.format(Locale.US, "%.2f", w / 1000.0);
    }

    static RemoteViews build(Context ctx, boolean refreshing) {
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_solar);
        Map<String, Object> c = new Store(ctx).combined();
        Map<String, Object> live = Json.obj(c, "live");
        Map<String, Object> today = Json.obj(c, "today");

        v.setTextViewText(R.id.w_solar, kw(Json.num(live, "solarW")));
        v.setTextViewText(R.id.w_house, kw(Json.num(live, "houseW")));

        Double grid = Json.num(live, "gridW");
        if (grid == null) {
            v.setTextViewText(R.id.w_grid, "—");
            v.setTextViewText(R.id.w_grid_label, "Grid");
            v.setTextColor(R.id.w_grid, Color.parseColor("#13233B"));
        } else if (grid >= 0) {
            v.setTextViewText(R.id.w_grid, kw(grid));
            v.setTextViewText(R.id.w_grid_label, "From grid");
            v.setTextColor(R.id.w_grid, Color.parseColor("#C42A5A"));
        } else {
            v.setTextViewText(R.id.w_grid, kw(-grid));
            v.setTextViewText(R.id.w_grid_label, "To grid");
            v.setTextColor(R.id.w_grid, Color.parseColor("#13875F"));
        }

        Double saved = Json.num(today, "savingsPhp");
        Double solarKwh = Json.num(today, "solarKwh");
        StringBuilder foot = new StringBuilder();
        if (solarKwh != null) foot.append(String.format(Locale.US, "Solar today %.1f kWh", solarKwh));
        if (saved != null) foot.append(foot.length() > 0 ? ", " : "").append(String.format(Locale.US, "saved ₱%,.0f", saved));
        v.setTextViewText(R.id.w_footer, foot.length() == 0 ? "Open the app to set up" : foot.toString());

        Double at = Json.num(c, "generatedAtMs");
        String when = refreshing ? "Refreshing…"
                : at == null ? "" : new SimpleDateFormat("h:mm a", Locale.US).format(new Date(at.longValue()));
        Object warnings = c.get("warnings");
        if (!refreshing && warnings instanceof java.util.List && !((java.util.List<?>) warnings).isEmpty()) when = "⚠ " + when;
        v.setTextViewText(R.id.w_updated, when + "  ↻");

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(ctx, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        Intent refresh = new Intent(ctx, SolarWidget.class);
        refresh.setAction(ACTION_REFRESH);
        v.setOnClickPendingIntent(R.id.w_updated, PendingIntent.getBroadcast(ctx, 2, refresh,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }
}
