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
    private static final String PREFS = "cfg";

    private static final String[] MODES = {
            "AES-CBC", "ChaCha20", "Twofish", "Speck-CTR", "Yok (şifresiz)"
    };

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
        }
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
