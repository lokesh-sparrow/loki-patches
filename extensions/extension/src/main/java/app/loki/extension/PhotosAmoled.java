/*
 * Copyright (C) 2026 k4z3x0r (https://github.com/k4z3x0r/kazexor-patches)
 * Modified by https://github.com/lokesh-sparrow/loki-patches
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.loki.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Window;

/** Applies Google Photos' AMOLED window chrome when the corresponding patch is present. */
public final class PhotosAmoled {
    private static final String PHOTOS_PACKAGE = "com.google.android.apps.photos";
    private static final String PATCH_FLAG = "app.loki.menu.photosamoled";
    private static volatile boolean installed;

    private PhotosAmoled() {
    }

    public static void install(Context context) {
        if (context == null
                || !context.getPackageName().startsWith(PHOTOS_PACKAGE)
                || !MenuInfo.on(context, PATCH_FLAG)
                || !(context.getApplicationContext() instanceof Application)) {
            return;
        }

        Application app = (Application) context.getApplicationContext();
        synchronized (PhotosAmoled.class) {
            if (installed) return;
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityCreated(Activity activity, Bundle state) {
                    apply(activity);
                }

                @Override
                public void onActivityResumed(Activity activity) {
                    apply(activity);
                }

                @Override public void onActivityStarted(Activity activity) { }
                @Override public void onActivityPaused(Activity activity) { }
                @Override public void onActivityStopped(Activity activity) { }
                @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
                @Override public void onActivityDestroyed(Activity activity) { }
            });
            installed = true;
        }
    }

    private static void apply(Activity activity) {
        if (activity instanceof MenuActivity) return;
        if ((activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES) {
            return;
        }

        Window window = activity.getWindow();
        if (window == null) return;
        try {
            window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            window.setStatusBarColor(Color.BLACK);
            window.setNavigationBarColor(Color.BLACK);
        } catch (Throwable ignored) {
            // A window that rejects a cosmetic update must not prevent Photos from opening.
        }
    }
}
