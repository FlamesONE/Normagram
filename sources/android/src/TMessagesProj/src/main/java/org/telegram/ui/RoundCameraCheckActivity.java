package org.telegram.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.memo.MemoShare;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.recorder.normagram.RoundCameraProfile;
import org.telegram.utils.recorder.normagram.RoundProfiles;
import org.telegram.utils.recorder.normagram.RoundVideoSession;

import java.io.File;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

public final class RoundCameraCheckActivity extends BaseFragment {
    private static final int PERMISSION = 704;
    private File[] clips = new File[0];
    private String[] details;
    private java.util.List<RoundProfiles.Run> runs;
    private int selected = 1;
    private boolean running,zoomTest;
    private volatile org.json.JSONObject zoomData;
    private String reportWithZoom(Context context){
        String base=RoundCameraProfile.report(context);
        if(zoomData==null)return base;
        try{return new org.json.JSONObject(base).put("rear_zoom",zoomData).toString(2);}
        catch(org.json.JSONException e){return base;}
    }
    private void sweep(int token){
        if(token!=generation || !running || session==null)return;
        var state=session.getStateInfo().getState();
        if(state==RoundVideoSession.State.RECORDING){
            float t=Math.min(4,session.getRecordedDurationMs()/1175f);
            int n=Math.min(3,(int)t);
            float[] stops={session.zoomScale().clamp(.67f),1,2,3.5f,1};
            float p=t-n;p=p*p*(3-2*p);
            session.setZoomRatio(stops[n]+p*(stops[n+1]-stops[n]));
        }else if(state==RoundVideoSession.State.PREVIEWING)return;
        preview.postDelayed(()->sweep(token),32);
    }
    private RoundVideoSession session;
    private final Runnable timeout = () -> {
        if (session != null) session.markComparisonTimeout();
        recover("timeout");
    };
    private final VideoView[] players = new VideoView[2];
    private final TextView[] labels = new TextView[2];
    private LinearLayout comparison;
    private TextSettingsCell play, next, share, export;
    private int prepared;
    private TextureView preview;
    private ButtonWithCounterView record;
    private TextSettingsCell facingButton, experimentButton;
    private RoundProfiles.Run experiment;
    private java.util.List<RoundProfiles.Run> experiments=java.util.Collections.emptyList();
    private TextView report, status;
    private TextCheckCell trial, steady, advanced;
    private TextView duration;
    private String retryReason;
    private int estimateRevision;
    private boolean front = true;
    private int index;
    private int generation;

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(getString(R.string.RoundCheck));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        ScrollView scroll = new ScrollView(context);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(0, dp(12), 0, dp(44));
        scroll.addView(body);
        TextView heading = text(body, 17);
        heading.setTypeface(AndroidUtilities.bold());
        heading.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlueHeader));
        heading.setText(getString(R.string.RoundCompare));
        text(body, 14).setText(getString(R.string.RoundCompareInfo));
        preview = new TextureView(context);
        body.addView(preview, dp(210), dp(210));
        comparison = new LinearLayout(context);
        body.addView(comparison, -1, -2);
        comparison.setVisibility(View.GONE);
        for (int i = 0; i < 2; i++) {
            LinearLayout column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            comparison.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
            labels[i] = text(column, 14);
            labels[i].setGravity(Gravity.CENTER);
            VideoView player = players[i] = new VideoView(context);
            column.addView(player, -1, dp(170));
            int clip = i;
            player.setOnPreparedListener(media -> {
                if (clip == 0) media.setVolume(0, 0);
                if (++prepared == 2 && comparison.getVisibility() == View.VISIBLE) {
                    players[0].start();
                    players[1].start();
                }
            });
            player.setOnErrorListener((media, what, extra) -> {
                status.setText(getString(R.string.RoundPlaybackFailed));
                stopPlayback();
                return true;
            });
        }
        status = text(body, 14);
        status.setGravity(Gravity.CENTER);
        status.setVisibility(View.GONE);
        facingButton = button(body, R.string.NormaCamera, v -> {
            front = !front;
            estimate();
            steady.setVisibility(front ? View.GONE : View.VISIBLE);
            facingButton.setValue(getString(front ? R.string.RoundFront : R.string.RoundRear), true);
        });
        facingButton.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        facingButton.setTextAndValue(getString(R.string.NormaCamera), getString(front ? R.string.RoundFront : R.string.RoundRear), true);
        trial = check(context, R.string.RoundTrial);
        steady = check(context, R.string.RoundSteady);
        steady.setVisibility(View.GONE);
        if (RoundCameraProfile.onePlus()) {
            body.addView(trial);
            body.addView(steady);
            text(body, 13).setText(getString(R.string.RoundTrialInfo));
        }
        advanced = check(context, R.string.NormaAdvanced);
        body.addView(advanced);
        experimentButton=button(body,R.string.NormaCameraTrial,v->chooseExperiment());
        experimentButton.setVisibility(View.GONE);
        duration = text(body, 13);
        duration.setGravity(Gravity.CENTER);
        record = new ButtonWithCounterView(context, getResourceProvider());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(48));
        params.setMargins(dp(20), dp(16), dp(20), dp(12));
        body.addView(record, params);
        record.setOnClickListener(v -> {
            if (running) cancelRun();
            else {zoomTest=false;experiment=null;start();}
        });
        button(body,R.string.NormaZoomTest,v->{
            zoomTest=true;front=false;experiment=null;
            facingButton.setValue(getString(R.string.RoundRear),true);
            steady.setVisibility(View.VISIBLE);start();
        });
        next = button(body, R.string.RoundNext, v -> {
            selected = selected + 1 >= clips.length ? 1 : selected + 1;
            playPair();
        });
        play = button(body, R.string.RoundPlayPair, v -> playPair());
        export = button(body, R.string.RoundExport, v -> {
            context.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Normagram", report.getText()));
            Toast.makeText(context, getString(R.string.RoundCopied), Toast.LENGTH_SHORT).show();
        });
        share = button(body, R.string.NormaShareReport, v ->
                MemoShare.json(getParentActivity(), "normagram-camera", report.getText().toString()));
        TextCheckCell expand = check(context, R.string.NormaShowReport);
        body.addView(expand);
        expand.setOnClickListener(v -> {
            if (running) return;
            expand.setChecked(!expand.isChecked());
            report.setVisibility(expand.isChecked() ? View.VISIBLE : View.GONE);
        });
        report = text(body, 13);
        report.setVisibility(View.GONE);
        report.setTextIsSelectable(true);
        fragmentView = scroll;
        org.telegram.utils.recorder.normagram.RoundBoost.check(context,false,available->{
            if (getParentActivity()!=null && !running && duration!=null) {estimate();refresh();}
        });
        refresh();
        ready();
        estimate();
        return scroll;
    }

    private TextView text(LinearLayout body, int size) {
        TextView view = new TextView(body.getContext());
        view.setTextSize(size);
        view.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        view.setPadding(dp(20), dp(6), dp(20), dp(6));
        body.addView(view, -1, -2);
        return view;
    }

    private TextCheckCell check(Context context, int label) {
        TextCheckCell view = new TextCheckCell(context, 20);
        view.setTextAndCheck(getString(label), false, true);
        view.setOnClickListener(v -> {
            if (running) return;
            view.setChecked(!view.isChecked());
            estimate();
        });
        view.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), 2));
        return view;
    }

    private TextSettingsCell button(LinearLayout body, int label, View.OnClickListener click) {
        TextSettingsCell view = new TextSettingsCell(body.getContext(), 20);
        view.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), 2));
        view.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlueText));
        view.setText(getString(label), true);
        view.setOnClickListener(v->{if (!running) click.onClick(v);});
        body.addView(view, -1, -2);
        return view;
    }

    private void chooseExperiment() {
        if (running || !advanced.isChecked()) return;
        var options=experiments;
        if (options.isEmpty()) {Toast.makeText(getContext(),getString(R.string.NormaTrialMissing),Toast.LENGTH_SHORT).show();return;}
        String[] names=options.stream().map(run->run.variant()==RoundProfiles.Variant.LOW_LIGHT?getString(R.string.NormaBoost):
                run.name().substring(run.name().lastIndexOf('.')+1)).toArray(String[]::new);
        showDialog(new org.telegram.ui.ActionBar.AlertDialog.Builder(getContext()).setTitle(getString(R.string.NormaCameraTrial))
                .setMessage(getString(R.string.NormaCameraTrialInfo)).setItems(names,(d,i)->{
                    if (running || options!=experiments) return;
                    zoomTest=false;experiment=options.get(i);
                    start();
                }).setNegativeButton(getString(R.string.Cancel),null).create());
    }

    private void estimate() {
        experimentButton.setVisibility(advanced.isChecked()?View.VISIBLE:View.GONE);
        experiments=java.util.Collections.emptyList();
        int revision = ++estimateRevision;
        if (duration == null || running) return;
        boolean facing = front, vendor = trial.isChecked(), superSteady = steady.isChecked(), extra = advanced.isChecked();
        Context context = duration.getContext().getApplicationContext();
        Utilities.globalQueue.postRunnable(() -> {
            try {
                var modes=extra?RoundCameraProfile.experiments(context,facing):java.util.Collections.<RoundProfiles.Run>emptyList();
                int n = RoundCameraProfile.schedule(context, facing, vendor, superSteady, extra).size();
                AndroidUtilities.runOnUIThread(() -> {
                    if (!running && revision==estimateRevision) {
                        experiments=modes;
                        experimentButton.setVisibility(modes.isEmpty()?View.GONE:View.VISIBLE);
                    }
                    if (!running && revision == estimateRevision) duration.setText(
                            String.format(getString(R.string.NormaCheckSeconds), n * 6));
                });
            } catch (Exception e) { FileLog.e(e); }
        });
    }

    private void refresh() {
        refresh(false);
    }

    private void refresh(boolean save) {
        Context context = report.getContext().getApplicationContext();
        export.setEnabled(false);
        share.setEnabled(false);
        Utilities.globalQueue.postRunnable(() -> {
            String json = reportWithZoom(context);
            if (save) {
                android.util.AtomicFile file = new android.util.AtomicFile(new File(context.getFilesDir(), "round_camera_report.json"));
                java.io.FileOutputStream stream = null;
                try {
                    stream = file.startWrite();
                    stream.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    file.finishWrite(stream);
                } catch (java.io.IOException e) {
                    file.failWrite(stream);
                    FileLog.e(e);
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (!running) {
                    report.setText(json);
                    export.setEnabled(true);
                    share.setEnabled(true);
                }
            });
        });
    }

    private String label(int i) {
        var run = runs.get(i);
        if (run.variant()==RoundProfiles.Variant.BEFORE) return getString(R.string.NormaModeBefore);
        if (run.variant()==RoundProfiles.Variant.AFTER) return getString(R.string.NormaModeAfter);
        if (run.variant()==RoundProfiles.Variant.LOW_LIGHT) return getString(R.string.NormaBoost);
        if (run.probe() != null) return "A · " + run.name().substring(run.name().lastIndexOf('.') + 1);
        if (run.variant() == RoundProfiles.Variant.WIDE60) return getString(R.string.NormaWide60);
        if (run.variant() == RoundProfiles.Variant.FIXED24) return getString(R.string.NormaFixed24);
        if (run.variant() == RoundProfiles.Variant.DENOISE) return getString(R.string.NormaTemporal);
        if (run.variant() == RoundProfiles.Variant.SHADOWS) return getString(R.string.NormaShadows);
        if (!front && run.variant() == RoundProfiles.Variant.FPS60) return "A · 60 fps";
        if (run.variant() == RoundProfiles.Variant.STABILIZED) return getString(R.string.NormaStabilized);
        if (run.variant() == RoundProfiles.Variant.FPS60) return getString(R.string.NormaFps60);
        return switch (run.profile()) {
            case C -> "C · Telegram";
            case B -> getString(R.string.RoundCommon);
            case A -> "A · OnePlus";
        };
    }

    private void stopPlayback() {
        prepared = 0;
        for (VideoView player : players) if (player != null) player.stopPlayback();
    }

    private void playPair() {
        stopPlayback();
        preview.setVisibility(View.GONE);
        comparison.setVisibility(View.VISIBLE);
        int left=experiment!=null && selected==2?1:0;
        labels[0].setText(details[left]);
        labels[1].setText(details[selected]);
        players[0].setVideoURI(android.net.Uri.fromFile(clips[left]));
        players[1].setVideoURI(android.net.Uri.fromFile(clips[selected]));
    }

    private void ready() {
        running = false;
        AndroidUtilities.cancelRunOnUIThread(timeout);
        record.setText(getString(R.string.RoundRecordPair));
        facingButton.setEnabled(true);
        advanced.setEnabled(true);
        experimentButton.setEnabled(true);
        trial.setEnabled(true);
        steady.setEnabled(true);
        boolean complete = clips.length > 1 && clips[clips.length - 1] != null;
        preview.setVisibility(View.GONE);
        play.setVisibility(complete ? View.VISIBLE : View.GONE);
        next.setVisibility(complete && clips.length > 2 ? View.VISIBLE : View.GONE);
    }

    private void cancelRun() {
        if (!running) return;
        generation++;
        if (session != null) {
            session.release();
            session = null;
        }
        status.setText(getString(R.string.RoundStopped));
        for (File clip : clips) erase(clip);
        clips = new File[0];
        ready();
        refresh(true);
    }

    private void start() {
        if (running || session != null || getParentActivity() == null) return;
        Context context = preview.getContext();
        String[] permissions = {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO};
        for (String permission : permissions) {
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                getParentActivity().requestPermissions(permissions, PERMISSION);
                return;
            }
        }
        stopPlayback();
        comparison.setVisibility(View.GONE);
        preview.setVisibility(View.VISIBLE);
        status.setVisibility(View.VISIBLE);
        running = true;
        retryReason = null;
        record.setText(getString(R.string.Cancel));
        export.setEnabled(false);
        share.setEnabled(false);
        facingButton.setEnabled(false);
        play.setVisibility(View.GONE);
        next.setVisibility(View.GONE);
        steady.setEnabled(false);
        advanced.setEnabled(false);
        experimentButton.setEnabled(false);
        trial.setEnabled(false);
        for (File file : clips) erase(file);
        clips = new File[0];
        int current = ++generation;
        boolean vendor = trial.isChecked(), superSteady = steady.isChecked(), facing = front, extra = advanced.isChecked();
        AndroidUtilities.runOnUIThread(timeout, 20_000);
        Utilities.globalQueue.postRunnable(() -> {
            try {
                var schedule=experiment==null?RoundCameraProfile.schedule(context,facing,vendor,superSteady,extra)
                        :RoundProfiles.compare(experiment);
                AndroidUtilities.runOnUIThread(() -> {
                    if (generation != current) return;
                    runs = zoomTest?java.util.Collections.singletonList(schedule.get(schedule.size()>1?1:0)):schedule;
                    clips = new File[runs.size()];
                    details = new String[runs.size()];
                    duration.setText(String.format(getString(R.string.NormaCheckSeconds), runs.size() * 6));
                    index = 0;
                    selected = 1;
                    trial.setChecked(false);
                    steady.setChecked(false);
                    recordClip();
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    if (generation != current) return;
                    ready();
                    refresh(true);
                    status.setText(getString(R.string.RoundFailed));
                });
            }
        });
    }

    private void recover(String reason) {
        if (!running) return;
        if (session == null || retryReason != null || index == 0) {
            cancelRun();
            status.setText(getString(R.string.RoundFailed));
            return;
        }
        int current = ++generation;
        retryReason = session.comparisonFailure(reason);
        AndroidUtilities.cancelRunOnUIThread(timeout);
        session.release();
        session = null;
        AndroidUtilities.runOnUIThread(() -> {
            if (current == generation && running) recordClip();
        }, 750);
    }

    private void recordClip() {
        AndroidUtilities.cancelRunOnUIThread(timeout);
        AndroidUtilities.runOnUIThread(timeout, 20_000);
        var run = runs.get(index);
        Context context = preview.getContext();
        status.setText(getString(R.string.RoundRecording) + " " + (index + 1) + "/" + runs.size() + " · " + label(index));
        boolean high = run.profile()!=RoundProfiles.Profile.C;
        int current = ++generation;
        session = new RoundVideoSession.Builder(context, preview)
                .setInitialFacing(front ? RoundVideoSession.CameraFacing.FRONT : RoundVideoSession.CameraFacing.BACK)
                .setCameraComparison(run, retryReason)
                .setOutputDirectory(context.getFilesDir())
                .setOutputResolution(high ? RoundVideoSession.OutputResolution.P640 : RoundVideoSession.OutputResolution.P480)
                .setAudioBitrate(high ? 128_000 : 64_000)
                .setVideoBitrate(high ? 2_500_000 : 1_200_000)
                .setFrameRate(retryReason == null && run.variant() == RoundProfiles.Variant.FPS60
                        ? RoundVideoSession.FrameRate.FPS_60 : RoundVideoSession.FrameRate.FPS_30)
                .setCameraResolution(RoundVideoSession.CameraResolution.HIGH)
                .setMaximumDurationMs(5_000)
                .setOutputListener(new RoundVideoSession.OutputListener() {})
                .setListener(new RoundVideoSession.Listener() {
                    @Override public void onPreviewReady(long durationMs, long start, long end) {
                        if (current == generation && session != null) session.finish(true);
                    }
                    @Override public void onCompleted(RoundVideoSession.Result result) {
                        if (current != generation || session == null) {
                            erase(result.getFile());
                            return;
                        }
                        erase(clips[index]);
                        AndroidUtilities.cancelRunOnUIThread(timeout);
                        String mode = runs.get(index).name();
                        File destination = new File(context.getFilesDir(), "round_check_" + mode + ".mp4");
                        if (!result.getFile().renameTo(destination)) {
                            erase(result.getFile());
                            recover("file_error");
                            return;
                        }
                        clips[index] = destination;
                        String actual = runs.get(index).profile() == session.getCameraProfile() ? "" : " → " + session.getCameraProfile();
                        if (session.getActiveFrameRate() != null) actual += " · " + session.getActiveFrameRate().getValue() + " fps";
                        String reason=session.comparisonFailure(null);
                        if (reason!=null) actual+=" · "+reason;
                        details[index] = label(index) + actual + "\n" + session.getOutputResolution().getSize() + "p · " +
                                AndroidUtilities.formatFileSize(destination.length());
                        if(zoomTest)zoomData=session.zoomReport();
                        retryReason = null;
                        session.release();
                        session = null;
                        if (index + 1 < runs.size()) {
                            refresh(true);
                            index++;
                            AndroidUtilities.runOnUIThread(() -> {
                                if (current == generation) recordClip();
                            }, 350);
                        } else {
                            status.setText(getString(R.string.RoundPairAudio));
                            ready();
                            estimate();
                            refresh(true);
                            if (clips.length > 1) playPair();
                            else status.setText(getString(zoomTest?R.string.NormaZoomDone:R.string.NormaOnlyStock));
                        }
                    }
                    @Override public void onError(Exception e) {
                        FileLog.e(e);
                        if (current != generation) return;
                        recover("camera_error");
                    }
                }).build();
        if(zoomTest){zoomData=null;session.startZoomTrace();}
        session.start();
        if(zoomTest)sweep(current);
    }

    @Override public void onRequestPermissionsResultFragment(int code, String[] permissions, int[] grants) {
        if (code != PERMISSION) return;
        if (grants.length == 2 && grants[0] == 0 && grants[1] == 0) start();
        else { status.setVisibility(View.VISIBLE); status.setText(getString(R.string.RoundFailed)); }
    }

    private static void erase(File file) {
        if (file != null && file.exists() && !file.delete()) FileLog.e("Cannot remove camera comparison clip");
    }

    private final org.telegram.utils.recorder.normagram.RoundLight light = new org.telegram.utils.recorder.normagram.RoundLight();

    @Override public void onResume() {
        super.onResume();
        light.start(getContext());
    }

    @Override public void onPause() {
        light.stop();
        super.onPause();
        generation++;
        stopPlayback();
        cancelRun();
    }

    @Override public void onFragmentDestroy() {
        light.stop();
        generation++;
        AndroidUtilities.cancelRunOnUIThread(timeout);
        if (session != null) session.release();
        session = null;
        stopPlayback();
        estimateRevision++;
        super.onFragmentDestroy();
    }
}
