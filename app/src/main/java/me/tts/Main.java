package me.tts;

import android.Manifest;
import android.app.Activity;
import android.media.*;
import android.os.Bundle;
import android.widget.*;
import com.k2fsa.sherpa.onnx.*;
import java.io.*;
import java.nio.*;
import java.nio.file.Files;

public class Main extends Activity {
    static final int RATE = 24000;
    OfflineTts tts;
    AudioTrack track;
    volatile boolean recording;
    TextView log;
    EditText text;
    Spinner voice;
    Button speak, record;

    void log(String m) { runOnUiThread(() -> log.append(m + "\n")); }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);
        root.setFitsSystemWindows(true);
        text = new EditText(this);
        text.setText("Hello! This voice runs completely offline.");
        text.setMinLines(4);
        voice = new Spinner(this);
        voice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[] {"Bria", "Loona", "My voice"}));
        speak = new Button(this);
        speak.setText("Speak");
        speak.setEnabled(false);
        record = new Button(this);
        record.setText("Record my voice");
        Button stop = new Button(this);
        stop.setText("Stop playback");
        log = new TextView(this);
        for (android.view.View v : new android.view.View[] {text, voice, speak, stop, record, log}) root.addView(v);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        speak.setOnClickListener(v -> speak());
        stop.setOnClickListener(v -> { if (track != null) track.pause(); });
        record.setOnClickListener(v -> {
            if (recording) { recording = false; return; }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != 0) {
                requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
                return;
            }
            record();
        });
        log("Loading model...");
        new Thread(this::load).start();
    }

    void load() {
        try {
            String d = "pocket/";
            OfflineTtsPocketModelConfig p = new OfflineTtsPocketModelConfig();
            p.setLmFlow(d + "lm_flow.int8.onnx");
            p.setLmMain(d + "lm_main.int8.onnx");
            p.setEncoder(d + "encoder.onnx");
            p.setDecoder(d + "decoder.int8.onnx");
            p.setTextConditioner(d + "text_conditioner.onnx");
            p.setVocabJson(d + "vocab.json");
            p.setTokenScoresJson(d + "token_scores.json");
            OfflineTtsModelConfig m = new OfflineTtsModelConfig();
            m.setPocket(p);
            m.setNumThreads(4);
            OfflineTtsConfig c = new OfflineTtsConfig();
            c.setModel(m);
            tts = new OfflineTts(getAssets(), c);
            log("Ready");
            runOnUiThread(() -> speak.setEnabled(true));
        } catch (Throwable e) {
            log("Load failed: " + e);
        }
    }

    File mine() { return new File(getFilesDir(), "me.pcm"); }

    void record() {
        recording = true;
        record.setText("Stop recording");
        log("Recording... talk clearly for 10-20 seconds");
        new Thread(() -> {
            try {
                int size = Math.max(8192, AudioRecord.getMinBufferSize(RATE, 16, 2));
                AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                r.startRecording();
                while (recording && out.size() < RATE * 2 * 30) {
                    int n = r.read(b, 0, b.length);
                    if (n <= 0) break;
                    out.write(b, 0, n);
                }
                r.release();
                Files.write(mine().toPath(), out.toByteArray());
                log("Saved " + out.size() / (RATE * 2) + " s. Pick \"My voice\".");
            } catch (Throwable e) {
                log("Recording failed: " + e);
            }
            recording = false;
            runOnUiThread(() -> record.setText("Record my voice"));
        }).start();
    }

    void speak() {
        String s = text.getText().toString().trim();
        int choice = voice.getSelectedItemPosition();
        if (s.isEmpty()) return;
        if (choice == 2 && !mine().exists()) { log("Record your voice first"); return; }
        speak.setEnabled(false);
        log("Generating...");
        new Thread(() -> {
            try {
                float[] ref;
                int rate = RATE;
                if (choice == 2) {
                    ShortBuffer in = ByteBuffer.wrap(Files.readAllBytes(mine().toPath()))
                            .order(ByteOrder.nativeOrder()).asShortBuffer();
                    ref = new float[in.remaining()];
                    for (int i = 0; i < ref.length; i++) ref[i] = in.get(i) / 32768f;
                } else {
                    WaveData w = WaveReader.Companion.readWave(getAssets(),
                            "pocket/test_wavs/" + (choice == 0 ? "bria.wav" : "loona.wav"));
                    ref = w.getSamples();
                    rate = w.getSampleRate();
                }
                GenerationConfig g = new GenerationConfig();
                g.setReferenceAudio(ref);
                g.setReferenceSampleRate(rate);
                GeneratedAudio a = tts.generateWithConfig(s, g);
                play(a.getSamples(), a.getSampleRate());
                log("Done");
            } catch (Throwable e) {
                log("Error: " + e);
            }
            runOnUiThread(() -> speak.setEnabled(true));
        }).start();
    }

    void play(float[] x, int rate) {
        if (track != null) track.release();
        track = new AudioTrack.Builder()
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(x.length * 4)
                .build();
        track.write(x, 0, x.length, AudioTrack.WRITE_BLOCKING);
        track.play();
    }
}
