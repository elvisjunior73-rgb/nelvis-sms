// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026-2027 NELVIS ASSURANCES ET CRÉDIT
package fr.nelvis.sms.open;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsMessage;
import org.json.JSONObject;

public class Receipt extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent.getData() == null) return;
        String id = intent.getData().getLastPathSegment();
        if ("sent".equals(intent.getAction())) {
            int code = getResultCode();
            record(context, id, code == Activity.RESULT_OK ? "sent" : "failed",
                code == Activity.RESULT_OK ? "" : "Code Android " + code);
        }
        if ("delivery".equals(intent.getAction())) {
            byte[] pdu = intent.getByteArrayExtra("pdu");
            String format = intent.getStringExtra("format");
            if (pdu != null && "3gpp".equals(format)) {
                SmsMessage report = SmsMessage.createFromPdu(pdu, format);
                if (report != null && report.isStatusReportMessage() && report.getStatus() == 0)
                    record(context, id, "delivered", "");
            }
        }
    }

    static void record(Context context, String id, String state, String detail) {
        try {
            JSONObject data = new JSONObject().put("id", id).put("state", state).put("detail", detail);
            Gateway.reports(context).edit().putString(id + ":" + state, data.toString()).commit();
        } catch (org.json.JSONException error) {
            throw new IllegalStateException(error);
        }
    }
}
