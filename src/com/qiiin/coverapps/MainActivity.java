package com.qiiin.coverapps;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // LauncherService kuwi AccessibilityService: diuripke sistem sakwise
        // diaktifke nang Settings, ora isa (lan ora oleh) di-start manual
        // nganggo startForegroundService (crash FGS timeout).
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean on = enabled != null && enabled.contains(getPackageName());
        if (on) {
            Toast.makeText(this, "CoverApps aktif", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "Aktifke CoverApps nang Aksesibilitas",
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception ignored) { }
        }
        finish();
    }
}
