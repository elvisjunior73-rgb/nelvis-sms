// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026-2027 NELVIS ASSURANCES ET CRÉDIT
package fr.nelvis.sms.open;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.IBinder;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

public class Gateway extends Service {
    private ScheduledExecutorService executor;
    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("settings", MODE_PRIVATE);
    }
    static SharedPreferences reports(Context context) {
        return context.getSharedPreferences("reports", MODE_PRIVATE);
    }
    static boolean validAddress(String address, boolean lan) {
        try {
            URI uri = URI.create(address);
            String host = uri.getHost();
            if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null ||
                uri.getRawFragment() != null || !uri.getRawPath().matches("(/[A-Za-z0-9._-]+)*")) return false;
            if ("https".equals(uri.getScheme())) return true;
            return lan && "http".equals(uri.getScheme()) && host.matches(
                "(?:10\\.[0-9]{1,3}|192\\.168|172\\.(?:1[6-9]|2[0-9]|3[01]))\\.[0-9]{1,3}\\.[0-9]{1,3}");
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel("gateway", "Passerelle SMS", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, notification("Connexion au serveur…"));
        executor = Executors.newSingleThreadScheduledExecutor();
        executor.scheduleWithFixedDelay(this::poll, 0, 5, TimeUnit.SECONDS);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    private Notification notification(String status) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "gateway").setContentTitle("NELVIS SMS")
            .setContentText(status).setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private void poll() {
        String status;
        try {
            if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                throw new IOException("Autorisation SMS manquante.");
            }
            SharedPreferences config = settings(this);
            String address = config.getString("server", "");
            String token = config.getString("token", "");
            if (!validAddress(address, config.getBoolean("lan", false))) throw new IOException("Adresse invalide.");
            for (Map.Entry<String, ?> entry : reports(this).getAll().entrySet()) {
                try {
                    post(address, token, "/api/device/result", new JSONObject((String) entry.getValue()));
                } catch (IOException error) {
                    String reason = String.valueOf(error.getMessage());
                    if (!reason.endsWith("HTTP 404") && !reason.endsWith("HTTP 409")) throw error; // inconnu du serveur : on l’oublie
                }
                reports(this).edit().remove(entry.getKey()).commit();
            }
            SmsManager manager = smsManager();
            JSONObject sms = post(address, token, "/api/device/claim", new JSONObject()).optJSONObject("sms");
            if (sms != null && !Thread.currentThread().isInterrupted()) send(manager, sms);
            status = "Connectée · vérification des SMS en attente";
        } catch (Exception error) {
            status = error instanceof IOException ? error.getMessage() : "Erreur de passerelle. Vérifie la SIM et la configuration.";
        }
        if (!Thread.currentThread().isInterrupted())
            getSystemService(NotificationManager.class).notify(1, notification(status));
    }

    @SuppressWarnings("deprecation")
    private SmsManager smsManager() throws IOException {
        int subscription = SubscriptionManager.getDefaultSmsSubscriptionId();
        if (subscription < 0 || subscription == Integer.MAX_VALUE)
            throw new IOException("Sélectionne la SIM SMS par défaut.");
        return SmsManager.getSmsManagerForSubscriptionId(subscription);
    }

    private void send(SmsManager manager, JSONObject sms) throws Exception {
        String id = sms.getString("id");
        String number = sms.getString("number");
        String body = sms.getString("message");
        try {
            if (manager.divideMessage(body).size() != 1) {
                Receipt.record(this, id, "failed", "Message trop long pour un seul SMS.");
                return;
            }
            manager.sendTextMessage(number, null, body, callback(id, "sent", false), callback(id, "delivery", true));
        } catch (SecurityException | IllegalArgumentException | UnsupportedOperationException error) {
            Receipt.record(this, id, "failed", error.getClass().getSimpleName());
        }
    }

    private PendingIntent callback(String id, String type, boolean mutable) {
        Intent intent = new Intent(this, Receipt.class).setAction(type)
            .setData(Uri.parse("nelvis://receipt/" + id));
        return PendingIntent.getBroadcast(this, 0, intent,
            mutable ? PendingIntent.FLAG_MUTABLE : PendingIntent.FLAG_IMMUTABLE);
    }

    static JSONObject post(String address, String token, String path, JSONObject data) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) URI.create(address + path).toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(data.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = connection.getResponseCode();
            if (code == 401) throw new IOException("Jeton refusé par le serveur.");
            if (code != 200) throw new IOException("Réponse du serveur : HTTP " + code);
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[2048];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > 32768) throw new IOException("Réponse trop longue.");
                    output.write(buffer, 0, count);
                }
                return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (java.net.SocketException | java.net.SocketTimeoutException error) {
            throw new IOException("Serveur inaccessible. Vérifie le réseau et l’adresse.", error);
        } finally {
            connection.disconnect();
        }
    }

    @Override public void onTimeout(int startId, int serviceType) {
        stopSelf();
    }
    @Override public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
