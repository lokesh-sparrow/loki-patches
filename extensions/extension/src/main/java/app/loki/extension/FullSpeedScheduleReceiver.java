/*
 * Adapted from the Full-Speed Background Network implementation in
 * https://github.com/mjyoke1111/gphotos-ultimate
 * Original project/author: mjyoke1111; license: GPL-3.0 (see LICENSE).
 * Changes: integrated into Loki Patches and enabled by default.
 */

package app.loki.extension;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;


/**
 * Non-exported broadcast receiver triggered at Full-Speed Network schedule window boundaries
 * ({@link FullSpeedNetworkManager#ACTION_SCHEDULE_TICK}) and timed boost expiration
 * ({@link FullSpeedNetworkManager#ACTION_TIMED_EXPIRE}).
 */
public final class FullSpeedScheduleReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (FullSpeedNetworkManager.ACTION_STOP_NOW.equals(action)) {
            LokiLog.debug("FullSpeedScheduleReceiver: Stop Boost action triggered");
            FullSpeedNetworkManager.setEnabled(context, false);
            FullSpeedNetworkManager.clearTimedBoost(context);
            return;
        }
        if (FullSpeedNetworkManager.ACTION_SCHEDULE_TICK.equals(action)
                || FullSpeedNetworkManager.ACTION_TIMED_EXPIRE.equals(action)) {
            LokiLog.debug("FullSpeedScheduleReceiver triggered: " + action);
            FullSpeedNetworkManager.syncState(context);
        }
    }
}
