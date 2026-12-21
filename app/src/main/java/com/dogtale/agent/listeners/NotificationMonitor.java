package com.dogtale.agent.listeners;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.os.Bundle;
import android.util.Log;

import com.dogtale.agent.storage.LocalDatabase;

public class NotificationMonitor extends NotificationListenerService {
    private static final String TAG = "Dogtale";
    private static final String WHATSAPP = "com.whatsapp";
    private static final String WHATSAPP_BUSINESS = "com.whatsapp.w4b";

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;

        String packageName = sbn.getPackageName();
        if (!WHATSAPP.equals(packageName) && !WHATSAPP_BUSINESS.equals(packageName)) {
            return;
        }

        Notification notification = sbn.getNotification();
        if (notification == null) return;

        Bundle extras = notification.extras;
        if (extras == null) return;

        CharSequence titleValue = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence textValue = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (textValue == null) {
            textValue = extras.getCharSequence(Notification.EXTRA_TEXT);
        }

        String title = titleValue == null ? "" : titleValue.toString();
        String message = textValue == null ? "" : textValue.toString();

        // Ignore empty/group-summary notifications; retain only useful event data.
        if (title.trim().isEmpty() && message.trim().isEmpty()) return;
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        long postedAt = sbn.getPostTime();
        LocalDatabase.getInstance(this).saveNotification(
                packageName, title, message, postedAt);

        // Do not print message contents to Logcat; notification text can be sensitive.
        Log.i(TAG, "WhatsApp notification detected and stored locally.");
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        // v1 records the arrival event; removal handling can be added later.
    }
}
