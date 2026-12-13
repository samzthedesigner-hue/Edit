package com.aegis.audiolab;

import android.app.Activity;
import android.content.ClipData;
import android.media.MediaRecorder;
import android.os.ParcelFileDescriptor;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    static final int BG = Color.parseColor("#0A1633"), CARD = Color.parseColor("#15275A"),
            ACCENT = Color.parseColor("#3B82F6"), MUTED = Color.parseColor("#9FB3D9");
    static final String[] NAMES = {"🎬  Extract / Convert", "✂️  Trim", "🔗  Merge",
            "🔇  Remove Noise", "🎚️  Edit & Effects", "🤫  Cut Silences",
            "✨  Enhance Voice", "🗜️  Compress", "🗑️  Cut Out Part", "🎼  Pitch & Tone"};
    static final String[] PATHS = {"convert", "trim", "merge", "denoise", "edit",
            "silence", "enhance", "compress", "cut", "tone"};

    final ArrayList<Uri> files = new ArrayList<>();
    final TextView[] tools = new TextView[10];
    final Handler handler = new Handler();
    int tool = 0;
    boolean busy = false;
    String lastStatus = "";
    LinearLayout options, fileList;
    TextView fileInfo, status, pick, run;
    ProgressBar bar;
    RadioButton wav;
    EditText start, end, volume, speed, fade;
    CheckBox normalize;
    SeekBar strength, size, pitch, bass, treble;
    TextView record, play, share;
    MediaRecorder recorder;
    Uri recording;

    final Runnable poll = new Runnable() {
        public void run() {
            if (busy != ProcessService.running) setBusy(ProcessService.running);
            int ready = ProcessService.lastOutput == null ? View.GONE : View.VISIBLE;
            play.setVisibility(ready);
            share.setVisibility(ready);
            if (!lastStatus.equals(ProcessService.status)) {
                lastStatus = ProcessService.status;
                status.setText(lastStatus);
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        LinearLayout root = column();
        root.setPadding(dp(18), dp(18), dp(18), dp(30));
        scroll.addView(root);

        root.addView(text("Audio Lab", 30, Color.WHITE));
        root.addView(text("Edit, clean and extract audio, offline", 14, MUTED));

        LinearLayout row = null;
        for (int i = 0; i < NAMES.length; i++) {
            final int n = i;
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setBaselineAligned(false);
                add(root, row, 10);
            }
            tools[i] = button(NAMES[i], CARD);
            tools[i].setOnClickListener(v -> select(n));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(72), 1);
            p.setMargins(i % 2 == 0 ? 0 : dp(5), 0, i % 2 == 0 ? dp(5) : 0, 0);
            row.addView(tools[i], p);
        }

        TextView mix = button("🎶  Add Background Song", CARD);
        mix.setOnClickListener(v -> startActivity(new Intent(this, MixActivity.class)));
        add(root, mix, 10);

        LinearLayout panel = column();
        panel.setBackground(round(CARD));
        panel.setPadding(dp(16), dp(16), dp(16), dp(16));
        add(root, panel, 18);

        pick = button("📁  Choose file", BG);
        pick.setOnClickListener(v -> pickFile());
        add(panel, pick, 0);
        fileInfo = text("", 13, MUTED);
        add(panel, fileInfo, 6);
        fileList = column();
        add(panel, fileList, 0);
        options = column();
        add(panel, options, 6);

        RadioGroup format = new RadioGroup(this);
        format.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton mp3 = new RadioButton(this);
        mp3.setText("MP3   ");
        mp3.setId(View.generateViewId());
        wav = new RadioButton(this);
        wav.setText("WAV");
        wav.setId(View.generateViewId());
        format.addView(mp3);
        format.addView(wav);
        format.check(mp3.getId());
        add(panel, format, 10);

        run = button("Process & Save", ACCENT);
        run.setOnClickListener(v -> chooseOutput());
        add(root, run, 18);
        bar = new ProgressBar(this);
        bar.setVisibility(View.GONE);
        add(root, bar, 12);
        status = text("", 14, MUTED);
        status.setGravity(Gravity.CENTER);
        add(root, status, 8);

        record = button("🔴  Record voice", CARD);
        record.setOnClickListener(v -> toggleRecord());
        add(root, record, 14);
        play = button("▶  Play last result", CARD);
        play.setOnClickListener(v -> openResult(Intent.ACTION_VIEW));
        add(root, play, 10);
        share = button("↗  Share last result", CARD);
        share.setOnClickListener(v -> openResult(Intent.ACTION_SEND));
        add(root, share, 10);

        setContentView(scroll);
        select(0);
        askPermissions();
    }

    void askPermissions() {
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO",
                    "android.permission.READ_MEDIA_VIDEO",
                    "android.permission.POST_NOTIFICATIONS",
                    "android.permission.RECORD_AUDIO"}, 3);
        else
            requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE",
                    "android.permission.RECORD_AUDIO"}, 3);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(poll);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(poll);
        super.onPause();
    }

    void select(int n) {
        if (busy || ProcessService.running) return;
        tool = n;
        files.clear();
        for (int i = 0; i < NAMES.length; i++) tools[i].setBackground(round(i == n ? ACCENT : CARD));
        showFiles();
        options.removeAllViews();
        if (n == 1 || n == 8) {
            start = field("Start (seconds or mm:ss)", "0");
            end = field("End (seconds or mm:ss)", "");
        } else if (n == 3) {
            options.addView(text("Noise reduction strength", 14, Color.WHITE));
            strength = new SeekBar(this);
            strength.setMax(39);
            strength.setProgress(31);
            add(options, strength, 6);
        } else if (n == 4) {
            volume = field("Volume (0 to 5)", "1.0");
            speed = field("Speed (0.5 to 2)", "1.0");
            fade = field("Fade in (seconds)", "0");
            normalize = new CheckBox(this);
            normalize.setText("Normalize loudness");
            options.addView(normalize);
        } else if (n == 7) {
            size = bar("File size: smaller ← → better (MP3 only)", 4, 2);
        } else if (n == 9) {
            pitch = bar("Pitch (lower ← → higher)", 24, 12);
            bass = bar("Bass", 20, 10);
            treble = bar("Treble", 20, 10);
        }
    }

    void pickFile() {
        if (busy) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
        startActivityForResult(i, 1);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        if (code == 4) {
            startRecording(data.getData());
            return;
        }
        if (code == 2) {
            process(data.getData());
            return;
        }
        Uri u = data.getData();
        if (tool != 2) files.clear();
        if (files.contains(u)) status.setText("That file is already added");
        else if (files.size() < 5) files.add(u);
        else status.setText("Maximum is 5 files");
        showFiles();
    }

    void toggleRecord() {
        if (recorder != null) {
            stopRecording();
        } else if (checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            askPermissions();
        } else if (!busy) {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("audio/mp4");
            i.putExtra(Intent.EXTRA_TITLE, "recording_" + System.currentTimeMillis() + ".m4a");
            startActivityForResult(i, 4);
        }
    }

    void startRecording(Uri u) {
        try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(u, "w")) {
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(128000);
            recorder.setOutputFile(fd.getFileDescriptor());
            recorder.prepare();
            recorder.start();
            recording = u;
            record.setText("⏹  Stop recording");
            status.setText("Recording… keep the app open");
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Exception e) {
            if (recorder != null) recorder.release();
            recorder = null;
            status.setText("❌ Can't record");
        }
    }

    void stopRecording() {
        try {
            recorder.stop();
            if (tool != 2) files.clear();
            if (files.size() < 5) files.add(recording);
            ProcessService.lastOutput = recording;
            status.setText("Recording saved and attached ✓");
        } catch (RuntimeException e) {
            status.setText("Recording too short");
        }
        recorder.release();
        recorder = null;
        record.setText("🔴  Record voice");
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showFiles();
    }

    @Override
    protected void onStop() {
        if (recorder != null) stopRecording();
        super.onStop();
    }

    void openResult(String action) {
        Uri u = ProcessService.lastOutput;
        if (u == null) return;
        String type = getContentResolver().getType(u);
        if (type == null) type = "audio/*";
        Intent i = new Intent(action);
        if (action.equals(Intent.ACTION_SEND)) {
            i.setType(type);
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.setClipData(ClipData.newRawUri("", u));
        } else i.setDataAndType(u, type);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, "Open with"));
        } catch (Exception e) {
            status.setText("No app can open this");
        }
    }

    SeekBar bar(String label, int max, int value) {
        add(options, text(label, 13, MUTED), 8);
        SeekBar b = new SeekBar(this);
        b.setMax(max);
        b.setProgress(value);
        add(options, b, 4);
        return b;
    }

    void showFiles() {
        fileList.removeAllViews();
        if (files.isEmpty())
            fileInfo.setText(tool == 2 ? "Add 2 to 5 files, one at a time, in order"
                    : "No file selected");
        else fileInfo.setText(files.size() + " file(s) attached");

        for (int k = 0; k < files.size(); k++) {
            final Uri u = files.get(k);
            LinearLayout chip = new LinearLayout(this);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackground(round(BG));
            chip.setPadding(dp(14), 0, 0, 0);

            TextView name = text((k + 1) + ".  " + fileName(u), 14, Color.WHITE);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            chip.addView(name, new LinearLayout.LayoutParams(0, -2, 1));

            TextView x = text("✕", 18, MUTED);
            x.setGravity(Gravity.CENTER);
            x.setOnClickListener(v -> {
                if (busy) return;
                files.remove(u);
                showFiles();
            });
            chip.addView(x, new LinearLayout.LayoutParams(dp(48), dp(48)));
            add(fileList, chip, 8);
        }
    }

    String fileName(Uri u) {
        try (Cursor c = getContentResolver().query(u,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        return "Selected file";
    }

    void chooseOutput() {
        if (busy) return;
        if (files.size() < (tool == 2 ? 2 : 1)) {
            status.setText("Choose your file(s) first");
            return;
        }
        if ((tool == 1 || tool == 8) && end.getText().toString().trim().isEmpty()) {
            status.setText("Enter an end time");
            return;
        }
        String ext = wav.isChecked() ? "wav" : "mp3";
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(ext.equals("wav") ? "audio/wav" : "audio/mpeg");
        i.putExtra(Intent.EXTRA_TITLE, "audiolab_" + System.currentTimeMillis() + "." + ext);
        startActivityForResult(i, 2);
    }

    void process(Uri output) {
        HashMap<String, String> form = new HashMap<>();
        form.put("format", wav.isChecked() ? "wav" : "mp3");
        try {
            if (tool == 1 || tool == 8) {
                form.put("start", seconds(start));
                form.put("end", seconds(end));
            } else if (tool == 7) {
                form.put("kbps", new String[]{"32", "48", "64", "96", "128"}[size.getProgress()]);
            } else if (tool == 9) {
                form.put("pitch", String.valueOf(pitch.getProgress() - 12));
                form.put("bass", String.valueOf(bass.getProgress() - 10));
                form.put("treble", String.valueOf(treble.getProgress() - 10));
            } else if (tool == 3) {
                form.put("strength", String.valueOf(strength.getProgress() + 1));
            } else if (tool == 4) {
                form.put("volume", volume.getText().toString().trim());
                form.put("speed", speed.getText().toString().trim());
                form.put("fade_in", fade.getText().toString().trim());
                form.put("normalize", String.valueOf(normalize.isChecked()));
            }
        } catch (NumberFormatException e) {
            try {
                DocumentsContract.deleteDocument(getContentResolver(), output);
            } catch (Exception ignored) { }
            status.setText("Check the time values");
            return;
        }

        Intent i = new Intent(this, ProcessService.class);
        i.putExtra("path", PATHS[tool]);
        i.putExtra("form", form);
        i.putParcelableArrayListExtra("input", new ArrayList<>(files));
        i.putExtra("output", output);
        ProcessService.running = true;
        ProcessService.status = "Starting…";
        setBusy(true);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    String seconds(EditText e) {
        double total = 0;
        for (String part : e.getText().toString().trim().split(":"))
            total = total * 60 + Double.parseDouble(part);
        return String.valueOf(total);
    }

    void setBusy(boolean b) {
        busy = b;
        bar.setVisibility(b ? View.VISIBLE : View.GONE);
        run.setAlpha(b ? 0.5f : 1f);
        if (b) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    EditText field(String label, String value) {
        add(options, text(label, 13, MUTED), 6);
        EditText e = new EditText(this);
        e.setText(value);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        options.addView(e);
        return e;
    }

    TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    TextView button(String s, int color) {
        TextView t = text(s, 15, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(15), dp(12), dp(15));
        t.setBackground(round(color));
        return t;
    }

    GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(16));
        return g;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        parent.addView(child, p);
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
