/*
 * Copyright (C) 2027 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.loki.extension;

import android.content.Context;

/** The account menu's storage card. */
@SuppressWarnings("unused")
public final class PhotosStorage {
    private PhotosStorage() {}

    /**
     * Google's server can send a ready-made storage card ("x% of 15 GB used"), which Photos shows instead of its own.
     * It knows nothing of the Pixel offer, so Photos' own card ("Unlimited storage") stays while that is on. Without it
     * there is no card at all while promos are hidden.
     */
    public static Object serverCard(Object card) {
        try {
            if (card == null) return null;
            if (!unlimited() && !LokiSwitches.hidePromos()) return card;
            LokiLog.debug("photos: Google's own storage card left out");
            return null;
        } catch (Throwable error) {
            return card;
        }
    }

    /** Does this install back up for free, so that Photos' own card says "Unlimited storage"? */
    static boolean unlimited() {
        try {
            Context context = LokiLog.application();
            return context != null && MenuInfo.on(context, "app.loki.menu.pixelspoof") && PhotosDevice.uploadsFree();
        } catch (Throwable error) {
            return false;
        }
    }
}
