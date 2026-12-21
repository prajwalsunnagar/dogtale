package com.dogtale.agent;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dogtale.agent.listeners.NotificationMonitor;

public class MainActivity extends Activity {
    private TextView statusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 48, 40, 40);

        TextView title = new TextView(this);
        title.setText("Dogtale v1.0");
        title.setTextSize(26);
        layout.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(16);
        statusView.setPadding(0, 24, 0, 24);
        layout.addView(statusView);

        Button permissionButton = new Button(this);
        permissionButton.setText("Enable notification access");
        permissionButton.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        layout.addView(permissionButton);

        setContentView(layout);
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean enabled = isNotificationAccessEnabled();
        statusView.setText(enabled
                ? "Notification access: enabled\nDogtale is ready to detect WhatsApp notifications."
                : "Notification access: not enabled\nEnable access to start detecting WhatsApp notifications.");
    }

    private boolean isNotificationAccessEnabled() {
        String listeners = Settings.Secure.getString(
                getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(listeners)) return false;

        String expected = new android.content.ComponentName(
                this, NotificationMonitor.class).flattenToString();
        for (String item : listeners.split(":")) {
            if (expected.equalsIgnoreCase(item)) return true;
        }
        return false;
    }
}
