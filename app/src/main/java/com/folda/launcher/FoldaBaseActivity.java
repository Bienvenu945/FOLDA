package com.folda.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.widget.Toast;

import java.util.Locale;

/**
 * Shared base Activity for FOLDA v2.0.0.
 * Centralizes persisted locale (81 languages + RTL), System/Dark/Light theme mode,
 * and legible system bar icon appearance across Home and every local studio.
 */
public abstract class FoldaBaseActivity extends Activity {
    public static final String[] SUPPORTED_LOCALES = {
            "af", "am", "ar", "as", "az", "be", "bg", "bn", "bs", "ca", "cs", "da", "de",
            "el", "en", "es", "et", "eu", "fa", "fi", "fil", "fr", "fr-CA", "ga", "gl", "gu",
            "he", "hi", "hr", "hu", "hy", "id", "is", "it", "ja", "ka", "kk", "km", "kn",
            "ko", "ky", "lo", "lt", "lv", "mk", "ml", "mn", "mr", "ms", "my", "nb", "ne",
            "nl", "or", "pa", "pl", "pt-BR", "pt-PT", "ro", "ru", "si", "sk", "sl", "sq",
            "sr", "sr-Latn", "sv", "sw", "ta", "te", "th", "tr", "uk", "ur", "uz", "vi",
            "zh", "zh-CN", "zh-HK", "zh-TW", "zu"
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        String tag = PrefsStore.getLocale(newBase);
        String themeMode = PrefsStore.getThemeMode(newBase);
        Configuration config = new Configuration(newBase.getResources().getConfiguration());

        if (tag != null && !tag.isEmpty()) {
            Locale locale = Locale.forLanguageTag(tag);
            Locale.setDefault(locale);
            config.setLocale(locale);
            config.setLayoutDirection(locale);
        }

        if (PrefsStore.THEME_DARK.equals(themeMode)) {
            config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                    | Configuration.UI_MODE_NIGHT_YES;
        } else if (PrefsStore.THEME_LIGHT.equals(themeMode)) {
            config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                    | Configuration.UI_MODE_NIGHT_NO;
        }

        super.attachBaseContext(newBase.createConfigurationContext(config));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applySystemBars();
    }

    protected void applySystemBars() {
        boolean isDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        FoldaUiKit.applySystemBarAppearance(getWindow(), !isDark);
    }

    protected void toast(String message) {
        if (message == null || message.isEmpty()) return;
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    protected void toast(int resId) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show();
    }
}
