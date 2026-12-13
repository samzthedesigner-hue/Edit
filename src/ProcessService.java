package com.aegis.audiolab;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.*;

public class ProcessService extends Service {
    static volatile boolean running;
    static volatile String status = "";

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public int onStartCommand(Intent i, int flags, int id) {
        running = true;
        if (Build.VERSION.SDK_INT >= 26)
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("jobs", "Processing", NotificationManager.IMPORTANCE_LOW));
        Notification n = note("Starting…", true);
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(1, n);

        final String path = i.getStringExtra("path");
        final HashMap<String, String> form = (HashMap<String, String>) i.getSerializableExtra("form");
        final ArrayList<Uri> input = i.getParcelableArrayListExtra("input");
        final Uri output = i.getParcelableExtra("output");
        new Thread(() -> work(path, form, input, output)).start();
        return START_NOT_STICKY;
    }

    void work(String path, Map<String, String> form, List<Uri> input, Uri output) {
        PowerManager.WakeLock lock = ((PowerManager) getSystemService(POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audiolab:job");
        lock.acquire(6 * 60 * 60 * 1000L);
        File dir = new File(getCacheDir(), "job" + System.currentTimeMillis());
        String result;
        try {
            dir.mkdirs();
            List<String> cmd = new ArrayList<>(Arrays.asList(
                    getApplicationInfo().nativeLibraryDir + "/libffmpeg.so",
                    "-y", "-nostdin", "-loglevel", "error", "-progress", "pipe:1"));
            update("Reading files…");
            for (int k = 0; k < input.size(); k++) {
                File f = new File(dir, "in" + k);
                try (InputStream in = getContentResolver().openInputStream(input.get(k));
                     OutputStream out = new FileOutputStream(f)) {
                    copy(in, out);
                }
                cmd.add("-i");
                cmd.add(f.getPath());
            }
            options(cmd, path, form, input.size());
            File made = new File(dir, "out." + form.get("format"));
            cmd.addAll(Arrays.asList("-vn", "-ar", "44100", made.getPath()));

            update("Processing on your phone…");
            java.lang.Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String line, error = "";
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("out_time=") && line.length() > 17)
                        status = "Processed " + line.substring(9, 17);
                    else if (!line.matches("[a-z0-9_]+=.*")) error = line;
                }
            }
            if (p.waitFor() != 0) throw new IOException("FFmpeg: " + error);

            update("Saving…");
            try (InputStream in = new FileInputStream(made);
                 OutputStream out = getContentResolver().openOutputStream(output)) {
                copy(in, out);
            }
            result = "✅ Saved successfully";
        } catch (Exception e) {
            try {
                DocumentsContract.deleteDocument(getContentResolver(), output);
            } catch (Exception ignored) { }
            result = "❌ " + e.getMessage();
        } finally {
            File[] temp = dir.listFiles();
            if (temp != null) for (File f : temp) f.delete();
            dir.delete();
            if (lock.isHeld()) lock.release();
        }
        status = result;
        running = false;
        stopForeground(true);
        getSystemService(NotificationManager.class).notify(2, note(result, false));
        stopSelf();
    }

    void options(List<String> cmd, String path, Map<String, String> form, int count) {
        if (path.equals("trim")) {
            Collections.addAll(cmd, "-ss", form.get("start"), "-to", form.get("end"));
        } else if (path.equals("merge")) {
            StringBuilder g = new StringBuilder(), names = new StringBuilder();
            for (int k = 0; k < count; k++) {
                g.append("[" + k + ":a]aformat=sample_rates=44100:channel_layouts=stereo[a" + k + "];");
                names.append("[a" + k + "]");
            }
            g.append(names).append("concat=n=" + count + ":v=0:a=1[out]");
            Collections.addAll(cmd, "-filter_complex", g.toString(), "-map", "[out]");
        } else if (path.equals("denoise")) {
            Collections.addAll(cmd, "-af",
                    "highpass=f=80,afftdn=nr=" + form.get("strength") + ":nf=-35");
        } else if (path.equals("edit")) {
            String a = "volume=" + form.get("volume") + ",atempo=" + form.get("speed");
            String fade = form.get("fade_in");
            if (!fade.isEmpty() && !fade.equals("0")) a += ",afade=t=in:d=" + fade;
            if (form.get("normalize").equals("true")) a += ",loudnorm";
            Collections.addAll(cmd, "-af", a);
        }
    }

    Notification note(String text, boolean ongoing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "jobs") : new Notification.Builder(this);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return b.setContentTitle("AudioLab").setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentIntent(open).setOngoing(ongoing).build();
    }

    void update(String s) {
        status = s;
        getSystemService(NotificationManager.class).notify(1, note(s, true));
    }

    void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
    }
}
