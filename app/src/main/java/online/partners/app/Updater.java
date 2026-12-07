package online.partners.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Keeps the app up to date without a store: reads https://SITE/api/app/latest, downloads a newer APK in the
 * background (only from the site itself, over https, and only if its SHA-256 matches), then offers it to install.
 * The system still asks the user to confirm, and only accepts an APK signed with the same key and package name.
 */
final class Updater {
    private static final String PREFS = "partners";
    private final Activity activity;
    private final SharedPreferences prefs;
    private BroadcastReceiver receiver;
    private long downloadId = -1;
    private JSONObject pending;

    Updater(Activity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Right after an update: show what is new once, then remember that it was seen. */
    void showWhatsNew() {
        int seen = prefs.getInt("seenVersion", 0);
        prefs.edit().putInt("seenVersion", BuildConfig.VERSION_CODE).apply();
        if (seen == 0 || seen >= BuildConfig.VERSION_CODE) return; // first install, or nothing new
        String notes = prefs.getString("notes-" + BuildConfig.VERSION_CODE, null);
        new AlertDialog.Builder(activity)
                .setTitle("What's new in Partners?")
                .setMessage("Version " + BuildConfig.VERSION_NAME + (notes == null || notes.isEmpty() ? "" : "\n\n" + notes))
                .setPositiveButton("Continue to Partners", null)
                .show();
    }

    /** Looks for a newer version in the background; the game stays usable the whole time. */
    void check(String host) {
        if (host == null) return;
        new Thread(() -> {
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL("https://" + host + "/api/app/latest").openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setRequestProperty("Cache-Control", "no-cache");
                if (connection.getResponseCode() != 200) return;
                JSONObject manifest = new JSONObject(readAll(connection.getInputStream()));
                if (manifest.getInt("versionCode") <= BuildConfig.VERSION_CODE) return;
                URL apk = new URL(manifest.getString("apkUrl"));
                if (!"https".equals(apk.getProtocol()) || !host.equals(apk.getHost())) return; // only from the site itself
                String sha = manifest.getString("sha256").toLowerCase(Locale.ROOT);
                if (!sha.matches("[0-9a-f]{64}")) return;
                File file = fileFor(manifest.getInt("versionCode"));
                if (file.exists() && sha.equals(sha256(file))) activity.runOnUiThread(() -> offer(manifest, file));
                else activity.runOnUiThread(() -> download(manifest, apk, file));
            } catch (Exception ignored) {
                // No manifest yet, or no connection: nothing to do.
            }
        }).start();
    }

    private File fileFor(int versionCode) {
        return new File(activity.getExternalFilesDir("updates"), "partners-" + versionCode + ".apk");
    }

    private void download(JSONObject manifest, URL apk, File file) {
        if (downloadId != -1) return;
        file.delete();
        DownloadManager manager = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(apk.toString()))
                .setTitle("Partners update")
                .setDestinationInExternalFilesDir(activity, "updates", file.getName())
                .setAllowedOverMetered(true);
        downloadId = manager.enqueue(request);
        pending = manifest;
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != downloadId) return;
                downloadId = -1;
                new Thread(() -> {
                    try {
                        if (manifest.getString("sha256").equalsIgnoreCase(sha256(file))) activity.runOnUiThread(() -> offer(manifest, file));
                        else file.delete(); // damaged or tampered with: never offered
                    } catch (Exception ignored) {
                        file.delete();
                    }
                }).start();
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else activity.registerReceiver(receiver, filter);
    }

    private void offer(JSONObject manifest, File file) {
        try {
            JSONArray list = manifest.optJSONArray("releaseNotes");
            StringBuilder notes = new StringBuilder();
            for (int i = 0; list != null && i < list.length(); i++) notes.append("\u2022 ").append(list.getString(i)).append("\n");
            prefs.edit().putString("notes-" + manifest.getInt("versionCode"), notes.toString().trim()).apply();
            AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                    .setTitle("Partners update available")
                    .setMessage("Version " + manifest.optString("versionName", "?") + " is ready to install.\n\n" + notes)
                    .setPositiveButton("Install update", (d, w) -> install(file));
            if (manifest.optBoolean("mandatory", false)) dialog.setCancelable(false);
            else dialog.setNegativeButton("Later", null);
            dialog.show();
        } catch (Exception ignored) {
            // A malformed manifest simply isn't shown.
        }
    }

    private void install(File file) {
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(activity, "Allow Partners to install updates, then tap Install again.", Toast.LENGTH_LONG).show();
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName())));
                return;
            }
            PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(activity.getPackageName());
            int id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id)) {
                try (OutputStream out = session.openWrite("partners.apk", 0, file.length()); InputStream in = new FileInputStream(file)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                    session.fsync(out);
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent result = PendingIntent.getBroadcast(activity, id, new Intent(activity, InstallReceiver.class), flags);
                session.commit(result.getIntentSender());
            }
        } catch (Exception e) {
            Toast.makeText(activity, "Could not start the update.", Toast.LENGTH_LONG).show();
        }
    }

    void close() {
        if (receiver != null) {
            try {
                activity.unregisterReceiver(receiver);
            } catch (RuntimeException ignored) {
                // Already gone.
            }
            receiver = null;
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
