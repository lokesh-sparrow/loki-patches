/*
 * Copyright (C) 2026 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.loki.extension;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telephony.TelephonyManager;

/**
 * The call-state entry point that works even when Truecaller's process is not running: the system starts the app
 * for PHONE_STATE. The in-process listener in {@link CallRecorder} sees the same events when it is.
 */
public final class CallStateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        try {
            if (TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(action)) {
                String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
                int code;
                if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
                    code = TelephonyManager.CALL_STATE_RINGING;
                } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
                    code = TelephonyManager.CALL_STATE_OFFHOOK;
                } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {
                    code = TelephonyManager.CALL_STATE_IDLE;
                } else {
                    return;
                }
                CallRecorder.onState(context, code,
                        intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER), null);
            } else if (Intent.ACTION_NEW_OUTGOING_CALL.equals(action)) {
                CallRecorder.onOutgoing(context, intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER));
            }
        } catch (Throwable error) {
            LokiLog.note("call recording: call state could not be read: " + error);
        }
    }
}
