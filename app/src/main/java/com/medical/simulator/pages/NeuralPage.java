package com.medical.simulator.pages;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.medical.simulator.R;
import com.medical.simulator.remote.Streams;
import com.medical.simulator.ui.Choice;
import com.medical.simulator.ui.LaneView;
import com.medical.simulator.ui.Texts;
import com.medical.simulator.ui.Ui;
import com.medical.simulator.ui.ValueControl;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * PPG morphology page (Pi: ui/frames/neural_frame.py): Real reference, LSM-GAN and APFT-GAN windows.
 * The window is made on the Pi (the GAN models in its worker process); the phone only chooses the source and its
 * settings, asks for a new sequence, plays it on the LEDs and shows the Pi's preview (v3 "pv" parts) or the live
 * output. The fitted-Gaussian source is kept on branch archive/full-features-2026-12-11 (the Monitor page plays
 * the three-Gaussian shape).
 * Save to Recordings writes the window into the Pi's Recordings list; Export CSV has the Pi send the window's
 * CSV as "nnx" parts, rebuilt here and saved where the user picks (Android's document picker).
 */
public class NeuralPage extends Page {
    /** How a source takes the heart rate: one requested HR, an HR min-max range, or none. */
    private enum HrControl { SINGLE, RANGE, NONE }

    /**
     * The sources of the Pi's menu (core/waveform_sources.py there), in its order: which controls apply and
     * whether the TX card draws the window over the real sequence it is compared with.
     */
    private enum Source {
        REAL_REFERENCE("Real reference", "real", HrControl.SINGLE, true, false),
        LSM_GAN("LSM-GAN", "lsm", HrControl.NONE, false, true),
        APFT_GAN("APFT-GAN", "apft", HrControl.RANGE, false, true);

        final String key;            // the Pi's nn.mode
        final String labelKey;       // Texts key of the menu label
        final HrControl hr;
        final boolean usesProfile;   // the notch-profile menu applies
        final boolean hasReference;  // a second TX lane: the real sequence the window is compared with

        Source(String key, String labelKey, HrControl hr, boolean usesProfile, boolean hasReference) {
            this.key = key;
            this.labelKey = labelKey;
            this.hr = hr;
            this.usesProfile = usesProfile;
            this.hasReference = hasReference;
        }

        /** The source the Pi names, or null for one this build does not offer (an older Pi app). */
        @Nullable
        static Source of(String key) {
            for (Source s : values()) if (s.key.equals(key)) return s;
            return null;
        }
    }

    private static final String[] PROFILES = {"With notch", "No notch"};
    private static final float SEEK_MAX = 22f;

    private final TextView title, info, sourceTitle, txTitle, seekLabel, status;
    private final Button playBtn, generateBtn, saveRecBtn, exportBtn;
    private final Transfer transfer = new Transfer();
    private final Choice mode, profile;
    private final ValueControl hr, lo, hi, dc, ac;
    private final SeekBar seek;
    private final LaneView txView;
    private final Preview preview = new Preview();
    private Source source = Source.REAL_REFERENCE;
    private boolean busy, playing, canPlay, seekDragging;
    private float seekValue;

    public NeuralPage(@NonNull Context context, @NonNull Host host) {
        super(context, host);
        title = titleText();
        info = subtitleText();
        LinearLayout actions = Ui.row(c);
        saveRecBtn = Ui.outline(c, "", Ui.ACTION_TEXT);
        saveRecBtn.setOnClickListener(v -> host.send(pageCommand("nn", "save", true)));
        LinearLayout.LayoutParams ap = Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, Ui.ACTION_H));
        ap.rightMargin = Ui.dp(c, 5);
        actions.addView(saveRecBtn, ap);
        exportBtn = Ui.outline(c, "", Ui.ACTION_TEXT);
        exportBtn.setOnClickListener(v -> startExport());
        actions.addView(exportBtn, ap);
        playBtn = Ui.primary(c, "");
        playBtn.setOnClickListener(v -> host.send(pageCommand("nn", "play", !playing)));
        actions.addView(playBtn, Ui.lp(Ui.dp(c, 112), Ui.dp(c, Ui.ACTION_H)));
        pageHeader(title, info, actions);

        // ── waveform source ──
        LinearLayout tools = Ui.row(c);
        mode = new Choice(c, sourceLabels(), i -> host.send(pageCommand("nn", "mode", Source.values()[i].key)));
        tools.addView(mode.button, Ui.lp(Ui.dp(c, 132), Ui.dp(c, Ui.TOOL_H)));
        profile = new Choice(c, profileLabels(), i -> host.send(pageCommand("nn", "prof", PROFILES[i])));
        LinearLayout.LayoutParams pp = Ui.lp(Ui.dp(c, 110), Ui.dp(c, Ui.TOOL_H));
        pp.leftMargin = Ui.dp(c, 5);
        tools.addView(profile.button, pp);
        generateBtn = Ui.outline(c, "", Ui.TOOL_TEXT);
        generateBtn.setOnClickListener(v -> host.send(pageCommand("nn", "gen", true)));
        LinearLayout.LayoutParams gp = Ui.lp(Ui.dp(c, 94), Ui.dp(c, Ui.TOOL_H));
        gp.leftMargin = Ui.dp(c, 5);
        tools.addView(generateBtn, gp);
        sourceTitle = cardTitle();
        LinearLayout sourceCard = section(sourceTitle, tools);
        LinearLayout row = Ui.row(c);
        hr = ValueControl.inline(c, "", 40, 180, 1, 0, 75);
        lo = ValueControl.inline(c, "", 60, 100, 1, 0, 70);
        hi = ValueControl.inline(c, "", 60, 100, 1, 0, 80);
        dc = ValueControl.inline(c, "", 0, 1500, 1, 0, 1500);
        ac = ValueControl.inline(c, "", 0, 1500, 1, 0, 45);
        ValueControl[] all = {hr, lo, hi, dc, ac};
        String[] keys = {"hr", "lo", "hi", "dc", "ac"};
        for (int i = 0; i < all.length; i++) {
            final String key = keys[i];
            all[i].setOnValue((value, done) -> {
                if (done) host.send(pageCommand("nn", key, value));   // the Pi re-renders or drops its window
            });
            LinearLayout.LayoutParams lp = Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = Ui.dp(c, 4);
            lp.rightMargin = Ui.dp(c, 4);
            row.addView(all[i], lp);
        }
        sourceCard.addView(row);
        LinearLayout.LayoutParams sl = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sl.bottomMargin = Ui.dp(c, 4);
        root.addView(sourceCard, sl);

        // ── TX (preview or live) and RX ──
        LinearLayout plots = Ui.row(c);
        plots.setGravity(0);
        LinearLayout txTools = Ui.row(c);
        seekLabel = Ui.line(c, "", 10, false, Ui.MUTED);
        txTools.addView(seekLabel);
        seek = new SeekBar(c);
        seek.setMax(Math.round(SEEK_MAX * 10));
        seek.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.INK));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.LINE));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) host.sendThrottled("nnseek", pageCommand("nn", "seek", p / 10.0));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { seekDragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seekDragging = false;
                host.send(pageCommand("nn", "seek", s.getProgress() / 10.0));
            }
        });
        txTools.addView(seek, Ui.lp(Ui.dp(c, 110), Ui.dp(c, Ui.TOOL_H)));
        txTitle = cardTitle();
        LinearLayout tx = section(txTitle, txTools);
        txView = new LaneView(c);
        setTxLanes(source.hasReference ? 2 : 1);
        LinearLayout holder = Ui.plotHolder(c);
        holder.addView(txView, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        tx.addView(holder, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout.LayoutParams tl = Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        tl.rightMargin = Ui.dp(c, 3);
        plots.addView(tx, tl);
        LinearLayout rx = rxCard(null);
        LinearLayout.LayoutParams rl = Ui.lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        rl.leftMargin = Ui.dp(c, 3);
        plots.addView(rx, rl);
        root.addView(plots, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        status = statusLine();
        layoutControls();
        refreshTexts();
    }

    @Override public String view() { return "neural"; }

    @Override public int icon() { return R.drawable.ic_nav_morphology; }

    private static String[] sourceLabels() {
        Source[] sources = Source.values();
        String[] out = new String[sources.length];
        for (int i = 0; i < out.length; i++) out[i] = Texts.t(sources[i].labelKey);
        return out;
    }

    /** One TX lane (the window) or two (a GAN window over its real sequence), as the Pi's TX card draws. */
    private void setTxLanes(int count) {
        int n = Math.max(1, Math.min(2, count));
        if (txView.laneCount() == n) return;
        txView.setLaneCount(n);
        int[] colors = {Ui.IR, Ui.PLOT_TEXT};
        for (int i = 0; i < n; i++) {
            txView.lane(i).color = colors[i];
            txView.lane(i).detail = "mV";
        }
    }

    private static String[] profileLabels() {
        return new String[]{Texts.t("with_notch"), Texts.t("no_notch")};
    }

    @Override
    public void refreshTexts() {
        title.setText(Texts.t("nn_title"));
        sourceTitle.setText(Texts.t("source"));
        mode.setLabels(sourceLabels());
        profile.setLabels(profileLabels());
        generateBtn.setText(Texts.t("generate"));
        saveRecBtn.setText(Texts.t("save_rec"));
        exportBtn.setText(Texts.t("export_csv"));
        hr.setTitle(Texts.t("nn_hr"));
        lo.setTitle(Texts.t("hr_min"));
        hi.setTitle(Texts.t("hr_max"));
        dc.setTitle(Texts.t("dc"));
        ac.setTitle(Texts.t("ac"));
        seekLabel.setText(Texts.t("seek") + "  ");
        txTitle.setText(Texts.t("nn_tx"));
        setRxTitle(Texts.t("nn_rx"));
        paint();
    }

    /** APFT-GAN takes an HR range (min, max) instead of one requested HR, as on the Pi. */
    private void layoutControls() {
        boolean range = source.hr == HrControl.RANGE;
        hr.setVisibility(range ? View.GONE : View.VISIBLE);
        lo.setVisibility(range ? View.VISIBLE : View.GONE);
        hi.setVisibility(range ? View.VISIBLE : View.GONE);
    }

    private void paint() {
        playBtn.setText((playing ? "\u25A0\uFE0E  " : "\u25B6\uFE0E  ") + Texts.t(playing ? "stop_output" : "play_led"));
        Ui.paintPrimary(playBtn, playing);
        playBtn.setEnabled(playing || canPlay);
        generateBtn.setEnabled(!busy);
        saveRecBtn.setEnabled(canPlay);
        exportBtn.setEnabled(canPlay && transfer.id == 0);
        profile.button.setEnabled(source.usesProfile);
        boolean hrOn = !busy && source.hr != HrControl.NONE;
        hr.setEnabled(hrOn);
        lo.setEnabled(hrOn);
        hi.setEnabled(hrOn);
    }

    @Override
    public void onPart(@NonNull String kind, @NonNull JSONObject part) {
        super.onPart(kind, part);
        switch (kind) {
            case "nn": {
                Source reported = Source.of(part.optString("mode", source.key));
                if (reported != null) {     // a source this build does not offer leaves the menu as it is
                    mode.select(reported.ordinal());
                    if (reported != source) {
                        source = reported;
                        layoutControls();
                    }
                }
                profile.select("No notch".equals(part.optString("prof")) ? 1 : 0);
                hr.setRemote(part.optDouble("hr", hr.value()));
                lo.setRemote(part.optDouble("lo", lo.value()));
                hi.setRemote(part.optDouble("hi", hi.value()));
                dc.setRemote(part.optDouble("dc", dc.value()));
                ac.setRemote(part.optDouble("ac", ac.value()));
                seekValue = (float) part.optDouble("seek", seekValue);
                if (!seekDragging) seek.setProgress(Math.round(seekValue * 10));
                busy = part.optBoolean("busy");
                playing = part.optBoolean("play");
                canPlay = part.optBoolean("can");
                paint();
                break;
            }
            case "nnst":
                status.setText(part.optString("s"));
                status.setTextColor(Ui.kindColor(part.optString("c")));
                break;
            case "nni":
                info.setText(part.optString("i"));
                break;
            case "tx": {
                JSONArray lanes = part.optJSONArray("l");
                if (lanes == null) break;
                setTxLanes(lanes.length());     // Real reference draws one lane, a GAN window two
                for (int i = 0; i < txView.laneCount(); i++) {
                    JSONArray lane = lanes.optJSONArray(i);
                    if (lane != null) txView.lane(i).title = lane.optString(0, "");
                }
                break;
            }
            case "pv":
                preview.add(part);
                break;
            case "nnx":
                onTransferPart(part);
                break;
            default:
                break;
        }
    }

    private void startExport() {
        transfer.start(1 + new java.util.Random().nextInt(Integer.MAX_VALUE - 1));
        host.send(pageCommand("nn", "exp", transfer.id));
        paint();
    }

    private void onTransferPart(@NonNull JSONObject part) {
        if (!transfer.add(part)) return;
        status.setText(String.format(java.util.Locale.US, Texts.t("receiving"), transfer.received, transfer.total));
        status.setTextColor(Ui.MUTED);
        if (!transfer.complete()) return;
        final int id = transfer.id;
        String name = transfer.name.isEmpty() ? "model.csv" : transfer.name;
        String text = transfer.text();
        transfer.start(0);
        host.saveTextFile(name, text, () -> host.send(pageCommand("nn", "exp_ok", id)));
        paint();
    }

    /** A CSV the Pi sends as "nnx" parts: {"id", "c" chunk, "m" chunks, "d" text, "n" file name on chunk 0}. */
    private static final class Transfer {
        int id, total, received;
        String name = "";
        String[] chunks = new String[0];

        void start(int newId) {
            id = newId;
            total = received = 0;
            name = "";
            chunks = new String[0];
        }

        boolean add(JSONObject p) {
            int c = p.optInt("c", -1), m = p.optInt("m", 0);
            if (id == 0 || p.optInt("id") != id || m <= 0 || m > 100000 || c < 0 || c >= m) return false;
            if (chunks.length != m) {
                chunks = new String[m];
                received = 0;
            }
            total = m;
            if (chunks[c] == null) received++;
            chunks[c] = p.optString("d", "");
            if (c == 0) name = safeName(p.optString("n", ""));
            return true;
        }

        boolean complete() { return total > 0 && received == total; }

        String text() {
            StringBuilder sb = new StringBuilder();
            for (String chunk : chunks) sb.append(chunk);
            return sb.toString();
        }

        /** The Pi's suggested name, kept to a plain file name. */
        static String safeName(String n) {
            String s = n.replaceAll("[^A-Za-z0-9._-]", "-");
            return s.endsWith(".csv") && s.length() > 4 ? s : "";
        }
    }

    @Override
    public void tick() {
        super.tick();
        Streams s = host.streams();
        if (playing && s.txLive(1500)) {
            txView.setAxis(-8f, 0f);
            s.fill(txView.lane(0), s.txIr, false);
            // A GAN window's real sequence at the same clip time (the Pi sends none for Real reference).
            if (txView.laneCount() > 1) s.fill(txView.lane(1), s.txRed, false);
        } else {
            txView.setAxis(seekValue, seekValue + 8f);
            preview.fill(txView, seekValue);
        }
        txView.setPlaceholder(host.connected() ? "" : Texts.t("disconnected"), "");
        txView.invalidate();
    }

    /** The Pi's previewed window, sent as chunks of 0-999 values per lane (comm/ble_remote.py preview_parts). */
    private static final class Preview {
        int id = -1, lanes;
        int[][][] chunks = new int[0][][];
        double[] lo = new double[0], hi = new double[0], span = new double[0];
        final float[] xs = new float[400], ys = new float[400];

        void add(JSONObject p) {
            int pid = p.optInt("id"), n = p.optInt("n"), l = p.optInt("l"), c = p.optInt("c"), m = p.optInt("m");
            if (pid != id || n != lanes) {
                id = pid;
                lanes = n;
                chunks = new int[n][][];
                lo = new double[n];
                hi = new double[n];
                span = new double[n];
            }
            if (l < 0 || l >= n || m <= 0 || c < 0 || c >= m) return;
            if (chunks[l] == null || chunks[l].length != m) chunks[l] = new int[m][];
            JSONArray v = p.optJSONArray("v");
            int[] values = new int[v == null ? 0 : v.length()];
            for (int i = 0; i < values.length; i++) values[i] = v.optInt(i);
            chunks[l][c] = values;
            lo[l] = p.optDouble("lo");
            hi[l] = p.optDouble("hi");
            span[l] = p.optDouble("t", 8);
        }

        void fill(LaneView view, float start) {
            for (int l = 0; l < view.laneCount(); l++) {
                LaneView.Lane lane = view.lane(l);
                if (l >= lanes || chunks[l] == null) { lane.clear(); continue; }
                int total = 0;
                for (int[] chunk : chunks[l]) {
                    if (chunk == null) { total = -1; break; }
                    total += chunk.length;
                }
                if (total < 2) { lane.clear(); continue; }   // wait until the whole lane has arrived
                int k = 0;
                for (int[] chunk : chunks[l]) {
                    for (int value : chunk) {
                        if (k >= xs.length) break;
                        xs[k] = start + (float) (span[l] * k / (total - 1));
                        ys[k] = (float) (lo[l] + value / 999.0 * (hi[l] - lo[l]));
                        k++;
                    }
                }
                lane.setData(xs, ys, k);
            }
        }
    }
}
