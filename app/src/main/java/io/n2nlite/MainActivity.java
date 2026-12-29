package io.n2nlite;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.net.InetAddress;
import java.util.Random;

public class MainActivity extends Activity {
    private static final int REQ_VPN = 1001;
    private static final int REQ_NOTIF = 1002;
    private static final int REQ_SCAN = 1003;
    private static final String PREFS = "cfg";

    private static final String[] MODES = {
            "AES-CBC", "ChaCha20", "Twofish", "Speck-CTR", "Yok (şifresiz)"
    };

    private EditText codeEdit;
    private TextView quickStatus;
    private EditText supernodeEdit;
    private EditText communityEdit;
    private EditText keyEdit;
    private EditText ipEdit;
    private EditText maskEdit;
    private EditText macEdit;
    private EditText mtuEdit;
    private Spinner modeSpinner;
    private CheckBox headerEncCheck;
    private TextView statusText;

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String s = intent.getStringExtra(N2nService.EXTRA_STATUS);
            updateStatus(s);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        loadPrefs();

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private View buildUi() {
        int pad = dp(16);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView quickLabel = new TextView(this);
        quickLabel.setText("Hızlı Bağlantı");
        quickLabel.setTextSize(18);
        quickLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        quickLabel.setPadding(0, 0, 0, dp(4));
        root.addView(quickLabel);

        codeEdit = addField(root, "Ağ kodu", "örn. N2N-XXXXXX", InputType.TYPE_CLASS_TEXT);
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        Button quickBtn = new Button(this);
        quickBtn.setText("Kod ile Bağlan");
        quickBtn.setAllCaps(false);
        quickBtn.setOnClickListener(v -> onQuickConnectClicked(codeEdit.getText().toString()));
        Button scanBtn = new Button(this);
        scanBtn.setText("QR Tara");
        scanBtn.setAllCaps(false);
        scanBtn.setOnClickListener(v -> startActivityForResult(
                new Intent(this, QrScanActivity.class), REQ_SCAN));
        quickRow.addView(quickBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        quickRow.addView(scanBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(quickRow);
        quickStatus = new TextView(this);
        quickStatus.setPadding(0, dp(4), 0, dp(8));
        root.addView(quickStatus);

        supernodeEdit = addField(root, "Supernode (host:port)", "örn. 1.2.3.4:7777", InputType.TYPE_CLASS_TEXT);
        communityEdit = addField(root, "Community", "örn. mynet", InputType.TYPE_CLASS_TEXT);
        keyEdit = addField(root, "Şifreleme anahtarı", "community ile aynı ağdaki anahtar", InputType.TYPE_CLASS_TEXT);
        ipEdit = addField(root, "Cihaz IP", "örn. 10.10.0.2", InputType.TYPE_CLASS_TEXT);
        maskEdit = addField(root, "Netmask", "örn. 255.255.255.0", InputType.TYPE_CLASS_TEXT);
        macEdit = addField(root, "MAC adresi", "örn. 02:11:22:33:44:02", InputType.TYPE_CLASS_TEXT);
        mtuEdit = addField(root, "MTU", "1290", InputType.TYPE_CLASS_NUMBER);

        Button randomMac = new Button(this);
        randomMac.setText("Rastgele MAC üret");
        randomMac.setOnClickListener(v -> macEdit.setText(randomMac()));
        root.addView(randomMac);

        TextView modeLabel = new TextView(this);
        modeLabel.setText("Şifreleme modu");
        modeLabel.setPadding(0, dp(12), 0, 0);
        root.addView(modeLabel);
        modeSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, MODES);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(adapter);
        root.addView(modeSpinner);

        headerEncCheck = new CheckBox(this);
        headerEncCheck.setText("Header encryption (deneysel, karşı taraf da açmalı)");
        root.addView(headerEncCheck);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(16), 0, 0);
        Button connect = new Button(this);
        connect.setText("Bağlan");
        connect.setOnClickListener(v -> onConnectClicked());
        Button disconnect = new Button(this);
        disconnect.setText("Kes");
        disconnect.setOnClickListener(v -> onDisconnectClicked());
        buttons.addView(connect, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        buttons.addView(disconnect, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(buttons);

        statusText = new TextView(this);
        statusText.setTextSize(16);
        statusText.setPadding(0, dp(16), 0, 0);
        root.addView(statusText);

        Button adminBtn = new Button(this);
        adminBtn.setText("Yönetim Paneli (Süper Kullanıcı)");
        adminBtn.setAllCaps(false);
        adminBtn.setPadding(0, dp(12), 0, 0);
        adminBtn.setOnClickListener(v -> startActivity(new Intent(this, AdminActivity.class)));
        root.addView(adminBtn);

        TextView info = new TextView(this);
        info.setText("n2n v3 (edge) istemcisi. Trafik mümkünse eşler arasında doğrudan, "
                + "mümkün değilse supernode üzerinden akar. IP ve MAC her cihazda farklı olmalı; "
                + "community, anahtar, şifreleme modu ve supernode aynı olmalı.");
        info.setPadding(0, dp(12), 0, 0);
        root.addView(info);

        return scroll;
    }

    private EditText addField(LinearLayout parent, String label, String hint, int inputType) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setPadding(0, dp(10), 0, 0);
        parent.addView(tv);
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setInputType(inputType);
        parent.addView(et);
        return et;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(N2nService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statusReceiver, f);
        }
        updateStatus(N2nService.lastStatus);
    }

    @Override
    protected void onStop() {
        try {
            unregisterReceiver(statusReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onStop();
    }

    private void loadPrefs() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        codeEdit.setText(p.getString("network_code", ""));
        supernodeEdit.setText(p.getString("supernode", ""));
        communityEdit.setText(p.getString("community", "mynet"));
        keyEdit.setText(p.getString("key", ""));
        ipEdit.setText(p.getString("ip", "10.10.0.2"));
        maskEdit.setText(p.getString("netmask", "255.255.255.0"));
        String mac = p.getString("mac", "");
        if (mac.isEmpty()) {
            mac = randomMac();
        }
        macEdit.setText(mac);
        mtuEdit.setText(String.valueOf(p.getInt("mtu", 1290)));
        String mode = p.getString("mode", "AES-CBC");
        int idx = 0;
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i].equals(mode)) {
                idx = i;
                break;
            }
        }
        modeSpinner.setSelection(idx);
        headerEncCheck.setChecked(p.getBoolean("headerEnc", false));
    }

    private void savePrefs() {
        SharedPreferences.Editor e = getSharedPreferences(PREFS, MODE_PRIVATE).edit();
        e.putString("network_code", codeEdit.getText().toString().trim());
        e.putString("supernode", supernodeEdit.getText().toString().trim());
        e.putString("community", communityEdit.getText().toString().trim());
        e.putString("key", keyEdit.getText().toString());
        e.putString("ip", ipEdit.getText().toString().trim());
        e.putString("netmask", maskEdit.getText().toString().trim());
        e.putString("mac", macEdit.getText().toString().trim().toLowerCase());
        int mtu = 1290;
        try {
            mtu = Integer.parseInt(mtuEdit.getText().toString().trim());
        } catch (Exception ignored) {
        }
        e.putInt("mtu", mtu);
        e.putString("mode", selectedMode());
        e.putBoolean("headerEnc", headerEncCheck.isChecked());
        e.apply();
    }

    private String selectedMode() {
        int pos = modeSpinner.getSelectedItemPosition();
        if (pos == 4) {
            return "NONE";
        }
        if (pos < 0 || pos >= 4) {
            return "AES-CBC";
        }
        return MODES[pos];
    }

    private void onConnectClicked() {
        String err = validate();
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        savePrefs();
        Intent prep = VpnService.prepare(this);
        if (prep != null) {
            startActivityForResult(prep, REQ_VPN);
        } else {
            startVpnService();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                startVpnService();
            } else {
                Toast.makeText(this, "VPN izni verilmedi", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_SCAN) {
            if (resultCode == RESULT_OK && data != null) {
                String code = data.getStringExtra("code");
                if (code != null && !code.trim().isEmpty()) {
                    codeEdit.setText(code.trim());
                    onQuickConnectClicked(code.trim());
                }
            }
        }
    }

    private void onQuickConnectClicked(String rawCode) {
        final String code = QrUtil.parseJoinCode(rawCode);
        if (code.isEmpty()) {
            quickStatus.setText("Ağ kodu girin veya QR taran");
            return;
        }
        codeEdit.setText(code);
        quickStatus.setText("Ağ kodu sorgulanıyor...");
        final String deviceId = ApiClient.getOrCreateDeviceId(this);
        final String name = (Build.MANUFACTURER + " " + Build.MODEL).trim();
        final String mac = macEdit.getText().toString().trim().toLowerCase();
        new Thread(() -> {
            try {
                org.json.JSONObject r = ApiClient.allocate(code, deviceId, name, mac, "android");
                runOnUiThread(() -> applyQuickConfig(code, r));
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> {
                    quickStatus.setText("Hızlı bağlantı hatası: " + msg);
                    Toast.makeText(this, "Hızlı bağlantı hatası: " + msg, Toast.LENGTH_LONG).show();
                });
            }
        }, "quick-connect").start();
    }

    private void applyQuickConfig(String code, org.json.JSONObject r) {
        try {
            supernodeEdit.setText(r.optString("supernode", ""));
            communityEdit.setText(r.optString("community", ""));
            keyEdit.setText(r.optString("key", ""));
            ipEdit.setText(r.optString("ip", ""));
            maskEdit.setText(r.optString("netmask", "255.255.255.0"));
            String mac = r.optString("mac", "");
            if (!mac.isEmpty()) {
                macEdit.setText(mac.toLowerCase());
            }
            mtuEdit.setText(String.valueOf(r.optInt("mtu", 1290)));
            headerEncCheck.setChecked(r.optBoolean("header_enc", false));
            String mode = r.optString("encryption_mode", "AES-CBC");
            int idx = 0;
            if ("NONE".equals(mode)) {
                idx = 4;
            } else {
                for (int i = 0; i < 4; i++) {
                    if (MODES[i].equals(mode)) {
                        idx = i;
                        break;
                    }
                }
            }
            modeSpinner.setSelection(idx);
            savePrefs();
            quickStatus.setText("Ağ kodu uygulandı: " + code
                    + " • IP: " + ipEdit.getText().toString());
            Toast.makeText(this, "Ağ ayarları ağ kodundan yüklendi", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            quickStatus.setText("Ağ ayarları uygulanamadı: " + e);
            return;
        }
        // Fast path: after applying the network profile, ask for VPN consent (if needed)
        // and start the tunnel immediately.
        onConnectClicked();
    }

    private void startVpnService() {
        String supernode = supernodeEdit.getText().toString().trim();
        if (!supernode.contains(":")) {
            supernode = supernode + ":7777";
        }
        Intent i = new Intent(this, N2nService.class);
        i.setAction(N2nService.ACTION_START);
        i.putExtra("supernode", supernode);
        i.putExtra("community", communityEdit.getText().toString().trim());
        i.putExtra("key", keyEdit.getText().toString());
        i.putExtra("ip", ipEdit.getText().toString().trim());
        i.putExtra("netmask", maskEdit.getText().toString().trim());
        i.putExtra("mac", macEdit.getText().toString().trim().toLowerCase());
        int mtu = 1290;
        try {
            mtu = Integer.parseInt(mtuEdit.getText().toString().trim());
        } catch (Exception ignored) {
        }
        i.putExtra("mtu", mtu);
        i.putExtra("mode", selectedMode());
        i.putExtra("headerEnc", headerEncCheck.isChecked());
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(i);
            } else {
                startService(i);
            }
            updateStatus("CONNECTING");
        } catch (Throwable t) {
            Toast.makeText(this, "Servis başlatılamadı: " + t, Toast.LENGTH_LONG).show();
        }
    }

    private void onDisconnectClicked() {
        Intent i = new Intent(this, N2nService.class);
        i.setAction(N2nService.ACTION_STOP);
        try {
            startService(i);
        } catch (Throwable ignored) {
        }
    }

    private String validate() {
        String supernode = supernodeEdit.getText().toString().trim();
        if (supernode.isEmpty()) {
            return "Supernode adresi gerekli (host:port)";
        }
        String host = supernode;
        String port = "7777";
        int c = supernode.lastIndexOf(':');
        if (c >= 0) {
            host = supernode.substring(0, c);
            port = supernode.substring(c + 1);
        }
        if (host.isEmpty()) {
            return "Supernode host boş olamaz";
        }
        try {
            int p = Integer.parseInt(port);
            if (p < 1 || p > 65535) {
                return "Supernode port geçersiz";
            }
        } catch (Exception e) {
            return "Supernode port geçersiz";
        }
        String community = communityEdit.getText().toString().trim();
        if (community.isEmpty() || community.length() > 20) {
            return "Community 1-20 karakter olmalı";
        }
        String mode = selectedMode();
        if (!"NONE".equals(mode) && keyEdit.getText().toString().isEmpty()) {
            return "Şifreleme için anahtar gerekli (veya modu 'Yok' seçin)";
        }
        if (!isIpv4(ipEdit.getText().toString().trim())) {
            return "IP adresi geçersiz";
        }
        String mask = maskEdit.getText().toString().trim();
        if (!isIpv4(mask) || N2nService.prefixLength(mask) <= 0) {
            return "Netmask geçersiz";
        }
        if (!isMac(macEdit.getText().toString().trim().toLowerCase())) {
            return "MAC adresi geçersiz (örn. 02:11:22:33:44:02)";
        }
        try {
            int mtu = Integer.parseInt(mtuEdit.getText().toString().trim());
            if (mtu < 576 || mtu > 1500) {
                return "MTU 576-1500 arası olmalı";
            }
        } catch (Exception e) {
            return "MTU geçersiz";
        }
        return null;
    }

    private static boolean isIpv4(String ip) {
        if (ip == null) {
            return false;
        }
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        try {
            for (String p : parts) {
                if (p.isEmpty() || p.length() > 3) {
                    return false;
                }
                int n = Integer.parseInt(p);
                if (n < 0 || n > 255 || !String.valueOf(n).equals(p)) {
                    return false;
                }
            }
            InetAddress.getByName(ip);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isMac(String mac) {
        if (mac == null || mac.length() != 17) {
            return false;
        }
        for (int i = 0; i < 17; i++) {
            char ch = mac.charAt(i);
            if ((i + 1) % 3 == 0) {
                if (ch != ':') {
                    return false;
                }
            } else if (!((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f'))) {
                return false;
            }
        }
        return true;
    }

    private static String randomMac() {
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        sb.append("02");
        for (int i = 1; i < 6; i++) {
            sb.append(':');
            sb.append(String.format("%02x", r.nextInt(256)));
        }
        return sb.toString();
    }

    private void updateStatus(String s) {
        if (statusText == null) {
            return;
        }
        String label;
        if (s == null) {
            s = "DISCONNECT";
        }
        switch (s) {
            case "CONNECTED":
                label = "Bağlandı";
                break;
            case "CONNECTING":
                label = "Bağlanıyor...";
                break;
            case "SUPERNODE_DISCONNECT":
                label = "Supernode bağlantısı koptu";
                break;
            case "FAILED":
                label = "Bağlantı başarısız";
                break;
            case "DISCONNECT":
            default:
                label = "Bağlı değil";
                break;
        }
        statusText.setText("Durum: " + label + "  [" + s + "]");
    }
}
