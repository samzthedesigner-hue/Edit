package com.aegis.audiolab;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import java.util.*;

public class MixActivity extends Activity {
    Uri voiceUri, songUri;
    MediaPlayer voice, song;
    SeekBar voiceVol, songVol, from, to, scrub;
    TextView vvLabel, svLabel, fromLabel, toLabel, timeLabel, status;
    CheckBox wav;
    LinearLayout root;
    boolean playing;
    long startedAt;
    String lastStatus = ProcessService.status;
    final Handler handler = new Handler();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(MainActivity.BG);
        scroll.setFitsSystemWindows(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        scroll.addView(root);

        button("🎙  Choose voice / main audio", () -> pick(1));
        button("🎵  Choose background song", () -> pick(2));
        timeLabel = label();
        scrub = slider(1, 0);
        button("▶  Play / Pause preview", () -> {
            if (playing) stop();
            else {
                if (scrub.getProgress() >= end()) scrub.setProgress(0);
                startedAt = SystemClock.elapsedRealtime() - scrub.getProgress();
                playing = true;
            }
        });
        vvLabel = label();
        voiceVol = slider(100, 100);
        svLabel = label();
        songVol = slider(100, 30);
        fromLabel = label();
        from = slider(1, 0);
        toLabel = label();
        to = slider(1, 1);
        wav = new CheckBox(this);
        wav.setText("Save as WAV (otherwise MP3)");
        root.addView(wav);
        button("💾  Export", this::export);
        status = label();
        setContentView(scroll);
        refresh();
    }

    int end() {
        return Math.max(voice == null ? 0 : voice.getDuration(), to.getProgress());
    }

    final Runnable tick = new Runnable() {
        public void run() {
            if (playing) {
                int pos = (int) (SystemClock.elapsedRealtime() - startedAt);
                scrub.setProgress(pos);
                if (pos >= end()) stop();
                else {
                    if (voice != null) sync(voice, pos < voice.getDuration(), pos);
                    if (song != null) sync(song, pos >= from.getProgress() && pos < to.getProgress(),
                            (pos - from.getProgress()) % Math.max(1, song.getDuration()));
                }
            }
            if (!lastStatus.equals(ProcessService.status)) {
                lastStatus = ProcessService.status;
                status.setText(lastStatus);
            }
            handler.postDelayed(this, 200);
        }
    };

    void sync(MediaPlayer p, boolean on, int at) {
        if (!on) {
            if (p.isPlaying()) p.pause();
        } else if (!p.isPlaying()) {
            p.seekTo(at);
            p.start();
        } else if (Math.abs(p.getCurrentPosition() - at) > 700) p.seekTo(at);
    }

    void stop() {
        playing = false;
        if (voice != null && voice.isPlaying()) voice.pause();
        if (song != null && song.isPlaying()) song.pause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (voice != null) voice.release();
        if (song != null) song.release();
        super.onDestroy();
    }

    void pick(int code) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        startActivityForResult(i, code);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        Uri u = data.getData();
        if (code == 3) {
            start(u);
            return;
        }
        MediaPlayer p = MediaPlayer.create(this, u);
        if (p == null) {
            status.setText("❌ Can't open that file");
            return;
        }
        if (code == 1) {
            if (voice != null) voice.release();
            voice = p;
            voiceUri = u;
            // Song can carry on up to 1 minute after the voice ends
            int max = p.getDuration() + 60000;
            scrub.setMax(max);
            from.setMax(max);
            to.setMax(max);
            from.setProgress(0);
            to.setProgress(p.getDuration());
        } else {
            if (song != null) song.release();
            song = p;
            songUri = u;
            song.setLooping(true);
        }
        refresh();
    }

    void export() {
        if (ProcessService.running) status.setText("Another job is still running");
        else if (voice == null || song == null) status.setText("Choose both audio files");
        else if (to.getProgress() <= from.getProgress())
            status.setText("Song end must be after its start");
        else {
            stop();
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(wav.isChecked() ? "audio/wav" : "audio/mpeg");
            i.putExtra(Intent.EXTRA_TITLE, "audiolab_mix_" + System.currentTimeMillis()
                    + (wav.isChecked() ? ".wav" : ".mp3"));
            startActivityForResult(i, 3);
        }
    }

    void start(Uri output) {        HashMap<String, String> form = new HashMap<>();
        form.put("format", wav.isChecked() ? "wav" : "mp3");
        form.put("voiceVol", String.valueOf(voiceVol.getProgress() / 100.0));
        form.put("songVol", String.valueOf(songVol.getProgress() / 100.0));
        form.put("from", String.valueOf(from.getProgress()));
        form.put("to", String.valueOf(to.getProgress()));
        Intent i = new Intent(this, ProcessService.class);
        i.putExtra("path", "mix");
        i.putExtra("form", form);
        i.putParcelableArrayListExtra("input",
                new ArrayList<>(Arrays.asList(voiceUri, songUri)));
        i.putExtra("output", output);
        ProcessService.running = true;
        ProcessService.status = "Starting…";
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    void refresh() {
        if (to == null) return;
        vvLabel.setText("Voice volume: " + voiceVol.getProgress() + "%");
        svLabel.setText("Song volume: " + songVol.getProgress() + "%");
        fromLabel.setText("Song starts at " + time(from.getProgress()));
        toLabel.setText("Song ends at " + time(to.getProgress()));
        timeLabel.setText("Preview: " + time(scrub.getProgress()));
        float v = voiceVol.getProgress() / 100f, s = songVol.getProgress() / 100f;
        if (voice != null) voice.setVolume(v, v);
        if (song != null) song.setVolume(s, s);
    }

    String time(int ms) {
        return String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60);
    }

    SeekBar slider(int max, int value) {
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(value);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int p, boolean user) {
                if (user && bar == scrub) startedAt = SystemClock.elapsedRealtime() - p;
                refresh();
            }
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onStopTrackingTouch(SeekBar bar) { }
        });
        root.addView(s, new LinearLayout.LayoutParams(-1, dp(44)));
        return s;
    }

    TextView label() {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        root.addView(t);
        return t;
    }

    void button(String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
