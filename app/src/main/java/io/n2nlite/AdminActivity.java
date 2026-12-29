package io.n2nlite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** In-app superuser admin panel: network, peers, history, errors, account. */
public class AdminActivity extends Activity {
    private static final String PREFS = "admin_cfg";

    private LinearLayout root;
    private LinearLayout content;
    private String token = "";
    private String username = "";
    private String currentTab = "network";
    private final String[] TABS = {"network", "peers", "history", "errors", "account"};
    private final String[] TAB_LABELS = {"Ağ", "Eşler", "Geçmiş", "Hatalar", "Hesap"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        token = p.getString("token", "");
        username = p.getString("username", "");
        if (token == null || token.isEmpty()) {
            showLogin("");
        } else {
            verifySession();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private String fmtTime(long epochSec) {
        if (epochSec <= 0) {
            return "-";
        }
        return new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
                .format(new Date(epochSec * 1000L));
    }

    private void clearRoot() {
        root.removeAllViews();
        content = null;
    }

    private TextView addText(String text, int size, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(size);
        if (bold) {
            tv.setTypeface(null, android.graphics.Typeface.BOLD);
        }
        tv.setPadding(0, dp(6), 0, dp(4));
        root.addView(tv);
        return tv;
    }

    private EditText addField(LinearLayout parent, String label, String value, int inputType) {
        TextView tv = new TextView(parent.getContext());
        tv.setText(label);
        tv.setPadding(0, dp(8), 0, 0);
        parent.addView(tv);
        EditText et = new EditText(parent.getContext());
        et.setInputType(inputType);
        et.setText(value == null ? "" : value);
        parent.addView(et);
        return et;
    }

    private Button addButton(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = new Button(parent.getContext());
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        parent.addView(b);
        return b;
    }

    private void saveSession(String tok, String user) {
        token = tok;
        username = user;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("token", tok).putString("username", user).apply();
    }

    private void clearSession() {
        token = "";
        username = "";
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().apply();
    }

    // ------------------------------------------------------------------ login
    private void showLogin(String message) {
        clearRoot();
        addText("Süper Kullanıcı Girişi", 22, true);
        addText("N2n Lite yönetim paneli\nAPI: " + ApiClient.BASE_URL, 12, false);
        final EditText user = addField(root, "Kullanıcı adı", "admin",
                InputType.TYPE_CLASS_TEXT);
        final EditText pass = addField(root, "Parola", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final TextView status = new TextView(this);
        status.setText(message == null ? "" : message);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);
        addButton(root, "Giriş Yap", v -> {
            String u = user.getText().toString().trim();
            String p = pass.getText().toString();
            if (u.isEmpty() || p.isEmpty()) {
                status.setText("Kullanıcı adı ve parola gerekli");
                return;
            }
            status.setText("Giriş yapılıyor...");
            new Thread(() -> {
                try {
                    JSONObject res = ApiClient.login(u, p);
                    final String tok = res.optString("token");
                    final String uname = res.optString("username", u);
                    runOnUiThread(() -> {
                        saveSession(tok, uname);
                        currentTab = "network";
                        showDashboard();
                    });
                } catch (Exception e) {
                    final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                    runOnUiThread(() -> status.setText("Hata: " + msg));
                }
            }, "admin-login").start();
        });
        addText("Not: Süper kullanıcı parolası VPS üzerindeki n2nlite-api servisinde yapılandırılır.", 12, false);
    }

    private void verifySession() {
        clearRoot();
        addText("Oturum doğrulanıyor...", 16, false);
        new Thread(() -> {
            try {
                ApiClient.request("GET", "/api/admin/me", null, token);
                runOnUiThread(() -> {
                    currentTab = "network";
                    showDashboard();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    clearSession();
                    showLogin("Oturum süresi dolmuş, tekrar giriş yapın.");
                });
            }
        }, "admin-me").start();
    }

    // -------------------------------------------------------------- dashboard
    private void showDashboard() {
        clearRoot();
        addText("Yönetim Paneli", 22, true);
        TextView who = new TextView(this);
        who.setText("Süper kullanıcı: " + username + "  •  " + ApiClient.BASE_URL);
        who.setPadding(0, 0, 0, dp(8));
        root.addView(who);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < TABS.length; i++) {
            final String tab = TABS[i];
            Button b = new Button(this);
            b.setText(TAB_LABELS[i]);
            b.setAllCaps(false);
            b.setOnClickListener(v -> switchTab(tab));
            tabs.addView(b);
        }
        hsv.addView(tabs);
        root.addView(hsv);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(8), 0, dp(8));
        root.addView(content);

        Button logout = new Button(this);
        logout.setText("Çıkış Yap");
        logout.setAllCaps(false);
        logout.setOnClickListener(v -> doLogout());
        root.addView(logout);

        switchTab(currentTab);
    }

    private void switchTab(String tab) {
        currentTab = tab;
        if (content == null) {
            return;
        }
        content.removeAllViews();
        if ("account".equals(tab)) {
            renderAccount();
            return;
        }
        TextView loading = new TextView(this);
        loading.setText("Yükleniyor...");
        loading.setPadding(0, dp(12), 0, dp(12));
        content.addView(loading);
        new Thread(() -> {
            try {
                JSONObject res;
                if ("network".equals(tab)) {
                    res = ApiClient.getNetwork(token);
                } else if ("peers".equals(tab)) {
                    res = ApiClient.getPeers(token);
                } else if ("history".equals(tab)) {
                    res = ApiClient.getHistory(token, 150);
                } else {
                    res = ApiClient.getErrors(token, 150);
                }
                runOnUiThread(() -> {
                    if (!tab.equals(currentTab) || content == null) {
                        return;
                    }
                    content.removeAllViews();
                    if ("network".equals(tab)) {
                        renderNetwork(res);
                    } else if ("peers".equals(tab)) {
                        renderPeers(res);
                    } else if ("history".equals(tab)) {
                        renderHistory(res);
                    } else {
                        renderErrors(res);
                    }
                });
            } catch (Exception e) {
                final int status = (e instanceof ApiClient.ApiException)
                        ? ((ApiClient.ApiException) e).status : 0;
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> {
                    if (status == 401) {
                        clearSession();
                        showLogin("Oturum süresi doldu.");
                        return;
                    }
                    if (content != null) {
                        content.removeAllViews();
                        TextView tv = new TextView(AdminActivity.this);
                        tv.setText("Hata: " + msg);
                        tv.setPadding(0, dp(12), 0, dp(12));
                        content.addView(tv);
                        addButton(content, "Tekrar Dene", v -> switchTab(tab));
                    }
                });
            }
        }, "admin-load-" + tab).start();
    }

    // ------------------------------------------------------------------ tabs
    private void renderNetwork(JSONObject res) {
        try {
            JSONObject n = res.getJSONObject("network");
            boolean svc = res.optBoolean("service_active", false);
            boolean mgmt = res.optBoolean("management_ok", false);
            TextView state = new TextView(this);
            state.setText("Supernode servisi: " + (svc ? "AKTİF" : "DURUK")
                    + "  •  Yönetim API: " + (mgmt ? "OK" : "HATA"));
            state.setPadding(0, dp(6), 0, dp(6));
            content.addView(state);

            final EditText name = addField(content, "Ağ adı", n.optString("name"), InputType.TYPE_CLASS_TEXT);
            final EditText code = addField(content, "Ağ kodu (join code)", n.optString("code"), InputType.TYPE_CLASS_TEXT);
            final EditText community = addField(content, "Community", n.optString("community"), InputType.TYPE_CLASS_TEXT);
            final EditText key = addField(content, "Şifreleme anahtarı", n.optString("key"), InputType.TYPE_CLASS_TEXT);
            final EditText supernode = addField(content, "Supernode (host:port)", n.optString("supernode"), InputType.TYPE_CLASS_TEXT);
            final EditText mode = addField(content, "Şifreleme modu (AES-CBC / ChaCha20 / Twofish / Speck-CTR / NONE)",
                    n.optString("encryption_mode"), InputType.TYPE_CLASS_TEXT);
            final CheckBox headerEnc = new CheckBox(this);
            headerEnc.setText("Header encryption");
            headerEnc.setChecked(n.optBoolean("header_enc", false));
            content.addView(headerEnc);
            final EditText subnet = addField(content, "Subnet", n.optString("subnet"), InputType.TYPE_CLASS_TEXT);
            final EditText netmask = addField(content, "Netmask", n.optString("netmask"), InputType.TYPE_CLASS_TEXT);
            final EditText poolStart = addField(content, "IP havuzu başlangıç", n.optString("pool_start"), InputType.TYPE_CLASS_TEXT);
            final EditText poolEnd = addField(content, "IP havuzu bitiş", n.optString("pool_end"), InputType.TYPE_CLASS_TEXT);
            final EditText mtu = addField(content, "MTU", String.valueOf(n.optInt("mtu", 1290)), InputType.TYPE_CLASS_NUMBER);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            addButton(row, "Kaydet", v -> saveNetwork(name, code, community, key, supernode,
                    mode, headerEnc, subnet, netmask, poolStart, poolEnd, mtu));
            addButton(row, "QR Göster", v -> showQr(code.getText().toString().trim()));
            content.addView(row);

            addButton(content, "Ağı Yeniden Başlat (Supernode)", v -> restartNetwork());

            TextView uri = new TextView(this);
            uri.setText("Hızlı bağlantı URI: " + QrUtil.joinUri(n.optString("code")));
            uri.setPadding(0, dp(8), 0, 0);
            content.addView(uri);
        } catch (Exception e) {
            TextView tv = new TextView(this);
            tv.setText("Ağ verisi okunamadı: " + e);
            content.addView(tv);
        }
    }

    private void saveNetwork(EditText name, EditText code, EditText community, EditText key,
                             EditText supernode, EditText mode, CheckBox headerEnc,
                             EditText subnet, EditText netmask, EditText poolStart,
                             EditText poolEnd, EditText mtu) {
        try {
            JSONObject body = new JSONObject();
            body.put("name", name.getText().toString().trim());
            body.put("code", code.getText().toString().trim());
            body.put("community", community.getText().toString().trim());
            body.put("key", key.getText().toString());
            body.put("supernode", supernode.getText().toString().trim());
            body.put("encryption_mode", mode.getText().toString().trim());
            body.put("header_enc", headerEnc.isChecked());
            body.put("subnet", subnet.getText().toString().trim());
            body.put("netmask", netmask.getText().toString().trim());
            body.put("pool_start", poolStart.getText().toString().trim());
            body.put("pool_end", poolEnd.getText().toString().trim());
            try {
                body.put("mtu", Integer.parseInt(mtu.getText().toString().trim()));
            } catch (Exception e) {
                throw new Exception("MTU sayı olmalı");
            }
            new Thread(() -> {
                try {
                    ApiClient.updateNetwork(token, body);
                    runOnUiThread(() -> {
                        Toast.makeText(this, "Ağ ayarları kaydedildi", Toast.LENGTH_SHORT).show();
                        switchTab("network");
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Kaydedilemedi: " + e.getMessage(),
                            Toast.LENGTH_LONG).show());
                }
            }, "admin-save-net").start();
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void restartNetwork() {
        new AlertDialog.Builder(this)
                .setTitle("Ağı yeniden başlat")
                .setMessage("Supernode servisi yeniden başlatılsın mı? Bağlı cihazlar kısa süreliğine kopabilir.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Başlat", (d, w) -> new Thread(() -> {
                    try {
                        JSONObject r = ApiClient.restartNetwork(token);
                        final String msg = r.optString("message", "Tamam");
                        runOnUiThread(() -> {
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                            switchTab("network");
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> Toast.makeText(this, "Hata: " + e.getMessage(),
                                Toast.LENGTH_LONG).show());
                    }
                }, "admin-restart").start())
                .show();
    }

    private void showQr(String code) {
        if (code == null || code.isEmpty()) {
            Toast.makeText(this, "Önce ağ kodunu girin", Toast.LENGTH_SHORT).show();
            return;
        }
        String uri = QrUtil.joinUri(code);
        Bitmap bmp = QrUtil.makeQr(uri, 720);
        if (bmp == null) {
            Toast.makeText(this, "QR oluşturulamadı", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(16));
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int qrSize = dp(280);
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(qrSize, qrSize);
        qrLp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        box.addView(iv, qrLp);
        TextView tv = new TextView(this);
        tv.setText("Ağ kodu: " + code + "\n" + uri);
        tv.setPadding(0, dp(8), 0, 0);
        box.addView(tv);
        new AlertDialog.Builder(this).setTitle("Hızlı Bağlantı QR").setView(box)
                .setPositiveButton("Tamam", null).show();
    }

    private void renderPeers(JSONObject res) {
        try {
            JSONArray peers = res.getJSONArray("peers");
            boolean syncOk = res.optBoolean("sync_ok", false);
            String syncErr = res.optString("sync_error", "");
            TextView state = new TextView(this);
            state.setText("Senkron: " + (syncOk ? "OK" : "HATA: " + syncErr)
                    + "  •  Eş sayısı: " + peers.length());
            state.setPadding(0, dp(4), 0, dp(8));
            content.addView(state);
            addButton(content, "Yenile", v -> switchTab("peers"));

            if (peers.length() == 0) {
                TextView none = new TextView(this);
                none.setText("Henüz eş yok.");
                content.addView(none);
                return;
            }
            for (int i = 0; i < peers.length(); i++) {
                final JSONObject p = peers.getJSONObject(i);
                final long id = p.optLong("id");
                boolean online = p.optBoolean("online", false);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(8), dp(8), dp(8), dp(8));
                card.setBackgroundColor(online ? 0xFFE8F5E9 : 0xFFF2F2F2);

                TextView title = new TextView(this);
                title.setText((online ? "● " : "○ ") + p.optString("name", "edge")
                        + "  (" + (online ? "çevrimiçi" : "çevrimdışı") + ")");
                title.setTypeface(null, android.graphics.Typeface.BOLD);
                title.setTextSize(16);
                card.addView(title);

                String info = "Atanan IP: " + p.optString("assigned_ip", "-")
                        + "\nSon IP: " + p.optString("last_ip", "-")
                        + "\nMAC: " + p.optString("mac", "-")
                        + " • Son MAC: " + p.optString("last_mac", "-")
                        + "\nPlatform: " + p.optString("platform", "-")
                        + " • Adres: " + p.optString("last_sockaddr", "-")
                        + "\nSon görülme: " + fmtTime(p.optLong("last_seen", 0));
                TextView infoTv = new TextView(this);
                infoTv.setText(info);
                infoTv.setPadding(0, dp(4), 0, dp(4));
                card.addView(infoTv);

                final EditText name = addField(card, "Eş adı", p.optString("name", ""), InputType.TYPE_CLASS_TEXT);
                final EditText ip = addField(card, "Atanan IP", p.optString("assigned_ip", ""), InputType.TYPE_CLASS_TEXT);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                addButton(row, "Kaydet", v -> savePeer(id, name, ip));
                addButton(row, "Sil", v -> confirmDeletePeer(id, name.getText().toString()));
                card.addView(row);
                content.addView(card);
            }
        } catch (Exception e) {
            TextView tv = new TextView(this);
            tv.setText("Eş listesi okunamadı: " + e);
            content.addView(tv);
        }
    }

    private void savePeer(long id, EditText name, EditText ip) {
        String n = name.getText().toString().trim();
        String a = ip.getText().toString().trim();
        new Thread(() -> {
            try {
                ApiClient.updatePeer(token, id, n, a);
                runOnUiThread(() -> {
                    Toast.makeText(this, "Eş güncellendi", Toast.LENGTH_SHORT).show();
                    switchTab("peers");
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Hata: " + e.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        }, "admin-save-peer").start();
    }

    private void confirmDeletePeer(long id, String name) {
        new AlertDialog.Builder(this)
                .setTitle("Eşi sil")
                .setMessage((name == null || name.isEmpty() ? "Eş" : name) + " listeden silinsin mi?")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Sil", (d, w) -> new Thread(() -> {
                    try {
                        ApiClient.deletePeer(token, id);
                        runOnUiThread(() -> {
                            Toast.makeText(this, "Eş silindi", Toast.LENGTH_SHORT).show();
                            switchTab("peers");
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> Toast.makeText(this, "Hata: " + e.getMessage(),
                                Toast.LENGTH_LONG).show());
                    }
                }, "admin-del-peer").start())
                .show();
    }

    private void renderHistory(JSONObject res) {
        try {
            JSONArray events = res.getJSONArray("events");
            addButton(content, "Yenile", v -> switchTab("history"));
            if (events.length() == 0) {
                TextView none = new TextView(this);
                none.setText("Geçmiş kaydı yok.");
                content.addView(none);
                return;
            }
            for (int i = 0; i < events.length(); i++) {
                JSONObject e = events.getJSONObject(i);
                String line = "[" + fmtTime(e.optLong("created_at", 0)) + "] "
                        + e.optString("kind", "info") + " — " + e.optString("message", "");
                String detail = e.optString("detail", "");
                if (!detail.isEmpty()) {
                    line += "\n  " + detail;
                }
                TextView tv = new TextView(this);
                tv.setText(line);
                tv.setPadding(0, dp(5), 0, dp(5));
                String kind = e.optString("kind", "");
                if (kind.contains("error") || kind.equals("fail")) {
                    tv.setTextColor(0xFFB71C1C);
                }
                content.addView(tv);
                View sep = new View(this);
                sep.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
                sep.setBackgroundColor(0xFFDDDDDD);
                content.addView(sep);
            }
        } catch (Exception e) {
            TextView tv = new TextView(this);
            tv.setText("Geçmiş okunamadı: " + e);
            content.addView(tv);
        }
    }

    private void renderErrors(JSONObject res) {
        try {
            JSONArray errors = res.getJSONArray("errors");
            addButton(content, "Yenile", v -> switchTab("errors"));
            if (errors.length() == 0) {
                TextView none = new TextView(this);
                none.setText("Hata kaydı yok.");
                content.addView(none);
                return;
            }
            for (int i = 0; i < errors.length(); i++) {
                JSONObject e = errors.getJSONObject(i);
                String line = "[" + e.optString("source", "?") + "/" + e.optString("level", "?") + "] "
                        + e.optString("message", "");
                String detail = e.optString("detail", "");
                if (!detail.isEmpty()) {
                    line += "\n  " + detail;
                }
                TextView tv = new TextView(this);
                tv.setText(line);
                tv.setPadding(0, dp(6), 0, dp(6));
                if ("error".equals(e.optString("level"))) {
                    tv.setTextColor(0xFFB71C1C);
                }
                content.addView(tv);
            }
        } catch (Exception e) {
            TextView tv = new TextView(this);
            tv.setText("Hatalar okunamadı: " + e);
            content.addView(tv);
        }
    }

    private void renderAccount() {
        TextView title = new TextView(this);
        title.setText("Süper Kullanıcı");
        title.setTextSize(18);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, dp(4), 0, dp(4));
        content.addView(title);
        TextView info = new TextView(this);
        info.setText("Kullanıcı: " + username + "\nRol: superuser\nAPI: " + ApiClient.BASE_URL);
        info.setPadding(0, dp(6), 0, dp(10));
        content.addView(info);

        final EditText oldPw = addField(content, "Mevcut parola", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final EditText newPw = addField(content, "Yeni parola (en az 8 karakter)", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final EditText newPw2 = addField(content, "Yeni parola (tekrar)", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        addButton(content, "Parolayı Değiştir", v -> {
            String o = oldPw.getText().toString();
            String n = newPw.getText().toString();
            String n2 = newPw2.getText().toString();
            if (!n.equals(n2)) {
                Toast.makeText(this, "Yeni parolalar eşleşmiyor", Toast.LENGTH_SHORT).show();
                return;
            }
            if (n.length() < 8) {
                Toast.makeText(this, "Yeni parola en az 8 karakter olmalı", Toast.LENGTH_SHORT).show();
                return;
            }
            new Thread(() -> {
                try {
                    ApiClient.changePassword(token, o, n);
                    runOnUiThread(() -> {
                        oldPw.setText("");
                        newPw.setText("");
                        newPw2.setText("");
                        Toast.makeText(this, "Parola değiştirildi", Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Hata: " + e.getMessage(),
                            Toast.LENGTH_LONG).show());
                }
            }, "admin-chpw").start();
        });
    }

    private void doLogout() {
        final String oldToken = token;
        new Thread(() -> {
            try {
                if (!oldToken.isEmpty()) {
                    ApiClient.logout(oldToken);
                }
            } catch (Exception ignored) {
            }
            runOnUiThread(() -> {
                clearSession();
                showLogin("Çıkış yapıldı.");
            });
        }, "admin-logout").start();
    }
}
