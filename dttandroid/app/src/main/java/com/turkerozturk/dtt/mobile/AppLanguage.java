package com.turkerozturk.dtt.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import java.util.Locale;

/** One language for native screens and notifications, independent of server profiles. */
final class AppLanguage {
    private AppLanguage() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("display", Context.MODE_PRIVATE);
    }

    static boolean turkish(Context context) {
        return "tr".equals(prefs(context).getString("language", "en"));
    }

    static Context wrap(Context context) {
        Configuration config = new Configuration(context.getResources().getConfiguration());
        config.setLocale(turkish(context) ? Locale.forLanguageTag("tr-TR") : Locale.ENGLISH);
        return context.createConfigurationContext(config);
    }

    static void choose(MainActivity activity, boolean turkish) {
        if (turkish == turkish(activity)) return;
        prefs(activity).edit().putString("language", turkish ? "tr" : "en").apply();
        activity.recreate();
    }
}
