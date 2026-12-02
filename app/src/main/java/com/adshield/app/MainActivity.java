package com.adshield.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.provider.Settings;
import android.os.Build;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.NumberFormat;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_VPN = 10;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status, sub, blocked, total, listSize, recent;
    private Button toggle;
    private View shield;

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        status = findViewById(R.id.status);
        sub = findViewById(R.id.sub);
        blocked = findViewById(R.id.blocked);
        total = findViewById(R.id.total);
        listSize = findViewById(R.id.list_size);
        recent = findViewById(R.id.recent);
        toggle = findViewById(R.id.toggle);
        shield = findViewById(R.id.shield);

        toggle.setOnClickListener(v -> {
            if (AdBlockVpnService.running || Prefs.isEnabled(this)) stopBlocking();
            else startBlocking();
        });
        findViewById(R.id.update).setOnClickListener(v -> updateList());
        findViewById(R.id.youtube).setOnClickListener(v -> openBrowser("https://m.youtube.com/"));
        findViewById(R.id.browser).setOnClickListener(v -> openBrowser(null));
        findViewById(R.id.playlists).setOnClickListener(v ->
                startActivity(new Intent(this, PlaylistsActivity.class)));
        Switch autoplay = findViewById(R.id.autoplay_switch);
        autoplay.setChecked(Prefs.blockAutoplay(this));
        autoplay.setOnCheckedChangeListener((b, on) -> {
            Prefs.setBlockAutoplay(this, on);
            Toast.makeText(this, on ? R.string.autoplay_on : R.string.autoplay_off, Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.help).setOnClickListener(v -> showHelp());

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        new Thread(() -> {
            if (Blocklist.size() == 0) Blocklist.load(getApplicationContext());
            ui.post(this::refresh);
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresher);
        if (AdBlockVpnService.running) warnPrivateDns();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(refresher);
    }

    /** True if Private DNS is set to a specific provider, which stops AdShield from working. */
    private boolean privateDnsStrict() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp != null && lp.getPrivateDnsServerName() != null) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** Shows the Private DNS warning. Returns true if it was shown. */
    private boolean warnPrivateDns() {
        if (!privateDnsStrict()) return false;
        new AlertDialog.Builder(this)
                .setTitle(R.string.pdns_title)
                .setMessage(R.string.pdns_message)
                .setPositiveButton(R.string.pdns_open, (d, w) -> {
                    try {
                        startActivity(new Intent("android.settings.PRIVATE_DNS_SETTINGS"));
                    } catch (Exception e) {
                        try {
                            startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                        } catch (Exception ignored) {
                            startActivity(new Intent(Settings.ACTION_SETTINGS));
                        }
                    }
                })
                .setNegativeButton(R.string.close, null)
                .show();
        return true;
    }

    private void startBlocking() {
        if (warnPrivateDns()) return;
        Intent consent = VpnService.prepare(this);
        if (consent != null) {
            try {
                startActivityForResult(consent, REQ_VPN);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, R.string.vpn_unsupported, Toast.LENGTH_LONG).show();
            }
        } else {
            onActivityResult(REQ_VPN, RESULT_OK, null);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_VPN) return;
        if (resultCode == RESULT_OK) {
            startForegroundService(new Intent(this, AdBlockVpnService.class)
                    .setAction(AdBlockVpnService.ACTION_START));
            askBatteryExemption();
        } else {
            Toast.makeText(this, R.string.need_permission, Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    /** Asks Android not to stop AdShield when the screen is off (battery optimization). */
    private void askBatteryExemption() {
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm == null || pm.isIgnoringBatteryOptimizations(getPackageName())) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.battery_title)
                .setMessage(R.string.battery_message)
                .setPositiveButton(R.string.battery_ok, (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        try {
                            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        } catch (Exception ignored) {
                        }
                    }
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void stopBlocking() {
        startService(new Intent(this, AdBlockVpnService.class).setAction(AdBlockVpnService.ACTION_STOP));
        ui.postDelayed(this::refresh, 300);
    }

    private void refresh() {
        boolean on = AdBlockVpnService.running;
        NumberFormat nf = NumberFormat.getIntegerInstance();
        status.setText(on ? R.string.status_on : R.string.status_off);
        sub.setText(on ? R.string.sub_on : R.string.sub_off);
        toggle.setText(on ? R.string.turn_off : R.string.turn_on);
        toggle.setBackgroundResource(on ? R.drawable.btn_off : R.drawable.btn_on);
        shield.setBackgroundResource(on ? R.drawable.circle_on : R.drawable.circle_off);
        blocked.setText(nf.format(AdBlockVpnService.blockedCount.get()));
        total.setText(nf.format(AdBlockVpnService.totalCount.get()));
        listSize.setText(getString(R.string.list_size, nf.format(Blocklist.size())));

        List<String> r = AdBlockVpnService.recentBlocked();
        if (r.isEmpty()) {
            recent.setText(R.string.recent_empty);
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(12, r.size()); i++) {
                if (i > 0) sb.append('\n');
                sb.append("✕  ").append(r.get(i));
            }
            recent.setText(sb);
        }
    }

    private void updateList() {
        Toast.makeText(this, R.string.updating, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String msg;
            try {
                int n = Blocklist.update(getApplicationContext());
                msg = getString(R.string.update_ok, NumberFormat.getIntegerInstance().format(n));
            } catch (Exception e) {
                msg = getString(R.string.update_fail);
            }
            String m = msg;
            ui.post(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    private void openBrowser(String url) {
        Intent i = new Intent(this, BrowserActivity.class);
        if (url != null) i.putExtra(BrowserActivity.EXTRA_URL, url);
        startActivity(i);
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.help_title)
                .setMessage(R.string.help_message)
                .setPositiveButton(R.string.close, null)
                .show();
    }
}
