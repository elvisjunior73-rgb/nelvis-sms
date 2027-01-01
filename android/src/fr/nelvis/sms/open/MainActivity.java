// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026-2027 NELVIS ASSURANCES ET CRÉDIT
package fr.nelvis.sms.open;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout form;
    private TextView status;
    private String poll;
    private boolean polling;
    private int padding;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        padding = Math.round(20 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(padding, padding, padding, padding);
        scroll.addView(form);
        setContentView(scroll);
        render();
    }

    private boolean paired() {
        return Gateway.settings(this).getString("token", "").length() >= 32;
    }

    private TextView text(String s, float size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, padding / 3, 0, padding / 3);
        form.addView(t);
        return t;
    }

    private Button button(String s, Runnable action) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(v -> action.run());
        form.addView(b);
        return b;
    }

    private void render() {
        polling = false;
        form.removeAllViews();
        text("NELVIS SMS", 28, true);
        if (paired()) renderPaired(); else renderPairing();
    }

    // ---------- Écran de connexion ----------
    private void renderPairing() {
        SharedPreferences s = Gateway.settings(this);
        text("Indique l’adresse de ton serveur NELVIS SMS. Un code s’affiche ensuite : valide-le sur la page du serveur.", 16, false);
        EditText server = new EditText(this);
        server.setHint("https://sms.exemple.com");
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(s.getString("server", ""));
        form.addView(server);
        CheckBox lan = new CheckBox(this);
        lan.setText("Serveur sur mon réseau local, sans HTTPS (essai seulement)");
        lan.setChecked(s.getBoolean("lan", false));
        form.addView(lan);
        EditText number = new EditText(this);
        number.setHint("Numéro de la puce (facultatif)");
        number.setInputType(InputType.TYPE_CLASS_PHONE);
        number.setText(s.getString("label", ""));
        form.addView(number);
        button("Connecter ce téléphone", () -> startPairing(server.getText().toString().trim().replaceAll("/+$", ""),
            lan.isChecked(), number.getText().toString().replaceAll("[\\s.-]", "")));
        status = text("", 15, false);
    }

    private void startPairing(String server, boolean lan, String number) {
        if (!Gateway.validAddress(server, lan)) {
            status.setText("Adresse invalide. Il faut https://, ou une adresse du réseau local avec la case cochée.");
            return;
        }
        Gateway.settings(this).edit().putString("server", server).putBoolean("lan", lan).putString("label", number).apply();
        status.setText("Préparation du code…");
        new Thread(() -> {
            try {
                JSONObject r = call("/api/pair/start", new JSONObject().put("number", number), null);
                if (r.has("error")) throw new Exception(r.getString("error"));
                poll = r.getString("poll");
                String code = r.getString("code");
                ui.post(() -> showCode(code));
            } catch (Exception e) {
                ui.post(() -> status.setText("Impossible de joindre le serveur : " + e.getMessage()));
            }
        }).start();
    }

    private void showCode(String code) {
        form.removeAllViews();
        text("NELVIS SMS", 28, true);
        text("Ton code de connexion", 16, false);
        TextView big = text(code.substring(0, 3) + " " + code.substring(3), 44, true);
        big.setGravity(Gravity.CENTER);
        big.setTextColor(Color.rgb(201, 162, 39));
        text("Ouvre la page de ton serveur, vérifie que le même code s’affiche, puis appuie sur « Valider ».", 16, false);
        button("Annuler", this::render);
        status = text("En attente de ta validation…", 15, false);
        polling = true;
        pollLoop(0);
    }

    private void pollLoop(int n) {
        if (!polling) return;
        if (n > 300) { status.setText("Code expiré. Touche Annuler et recommence."); polling = false; return; }
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("poll", poll);
                JSONObject r = call("/api/pair/status", body, null);
                String st = r.optString("state");
                if ("ok".equals(st)) {
                    Gateway.settings(this).edit().putString("token", r.getString("token"))
                        .putBoolean("started", true).apply();
                    ui.post(() -> { polling = false; render(); startGateway(); });
                    return;
                }
                if ("refused".equals(st)) {
                    ui.post(() -> { polling = false; status.setText("Refusé sur la page du serveur."); });
                    return;
                }
                if ("expired".equals(st)) {
                    ui.post(() -> { polling = false; status.setText("Code expiré. Touche Annuler et recommence."); });
                    return;
                }
            } catch (Exception ignored) { }
            ui.postDelayed(() -> pollLoop(n + 1), 3000);
        }).start();
    }

    // ---------- Écran connecté ----------
    private void renderPaired() {
        SharedPreferences s = Gateway.settings(this);
        String label = s.getString("label", "");
        text("✅ Téléphone connecté" + (label.isEmpty() ? "" : " · puce " + label), 18, true);
        button("Démarrer la passerelle", this::startGateway);
        button("Arrêter la passerelle", () -> {
            stopService(new Intent(this, Gateway.class));
            Gateway.settings(this).edit().putBoolean("started", false).apply();
            status.setText("Passerelle arrêtée.");
        });
        status = text("Sur un téléphone double SIM, choisis d’abord la SIM SMS par défaut dans les paramètres Android.", 15, false);

        text("\nTest d’envoi", 20, true);
        EditText testNumber = new EditText(this);
        testNumber.setHint("Numéro au format +33… ou +242…");
        testNumber.setInputType(InputType.TYPE_CLASS_PHONE);
        form.addView(testNumber);
        EditText testText = new EditText(this);
        testText.setText("Test NELVIS SMS");
        form.addView(testText);
        button("Envoyer le SMS de test", () -> sendTest(testNumber.getText().toString().replaceAll("[\\s.-]", ""),
            testText.getText().toString().trim()));
        button("Voir les derniers envois", this::showLast);
        button("Déconnecter ce téléphone", () -> {
            stopService(new Intent(this, Gateway.class));
            Gateway.settings(this).edit().remove("token").putBoolean("started", false).apply();
            render();
        });
        if (s.getBoolean("started", false)) startGateway();
    }

    private void sendTest(String number, String message) {
        if (!number.startsWith("+") || message.isEmpty() || message.length() > 67) {
            status.setText("Numéro au format international (+…) et message de 1 à 67 caractères.");
            return;
        }
        status.setText("Envoi de la demande…");
        new Thread(() -> {
            String result;
            try {
                JSONObject o = new JSONObject();
                o.put("number", number);
                o.put("message", message);
                JSONObject r = call("/api/device/test", o, token());
                result = r.has("error") ? "Refusé : " + r.getString("error")
                    : "Demande créée. Le téléphone l’envoie dans quelques secondes.";
            } catch (Exception e) {
                result = "Serveur injoignable : " + e.getMessage();
            }
            String fin = result;
            ui.post(() -> status.setText(fin));
        }).start();
    }

    private static String fr(String st) {
        switch (st) {
            case "queued": return "en attente";
            case "claimed": return "pris par le téléphone";
            case "sent": return "envoyé";
            case "delivered": return "livré";
            case "failed": return "échec";
            default: return st;
        }
    }

    private void showLast() {
        status.setText("Lecture…");
        new Thread(() -> {
            StringBuilder sb = new StringBuilder("Derniers envois :\n");
            try {
                JSONArray a = call("/api/device/recent", new JSONObject(), token()).getJSONArray("messages");
                for (int i = 0; i < a.length(); i++) {
                    JSONObject m = a.getJSONObject(i);
                    sb.append("• ").append(m.optString("number")).append(" — ").append(fr(m.optString("state")))
                      .append(m.optString("detail").isEmpty() ? "" : " (" + m.optString("detail") + ")").append("\n");
                }
                if (a.length() == 0) sb.append("aucun pour l’instant");
            } catch (Exception e) {
                sb.append("erreur : ").append(e.getMessage());
            }
            String fin = sb.toString();
            ui.post(() -> status.setText(fin));
        }).start();
    }

    private String token() {
        return Gateway.settings(this).getString("token", "");
    }

    private JSONObject call(String path, JSONObject body, String bearer) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) java.net.URI.create(Gateway.settings(this).getString("server", "") + path).toURL().openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);
        if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.getOutputStream().write(body.toString().getBytes("UTF-8"));
        int code = c.getResponseCode();
        java.io.InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
        String txt = out.toString("UTF-8");
        if (code == 401) throw new Exception("connexion refusée, reconnecte ce téléphone");
        return txt.isEmpty() ? new JSONObject() : new JSONObject(txt);
    }

    private void startGateway() {
        Gateway.settings(this).edit().putBoolean("started", true).apply();
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.SEND_SMS}, 1);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
            return;
        }
        launch();
    }

    private void launch() {
        try {
            startForegroundService(new Intent(this, Gateway.class));
            if (status != null) status.setText("Passerelle démarrée. La notification affiche l’état de la connexion.");
        } catch (RuntimeException error) {
            if (status != null) status.setText("Android a bloqué le démarrage. Rouvre l’application et réessaie.");
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == 2) {
            launch();
        } else if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            startGateway();
        } else if (status != null) {
            status.setText("L’autorisation SMS est nécessaire pour envoyer depuis cette SIM.");
        }
    }

    @Override protected void onDestroy() {
        polling = false;
        super.onDestroy();
    }
}
