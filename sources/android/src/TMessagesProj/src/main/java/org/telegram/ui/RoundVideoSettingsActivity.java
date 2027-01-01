package org.telegram.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.utils.settings.SharedSettings;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.memo.RowIcons;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.utils.recorder.normagram.RoundVideoSession;
import org.telegram.utils.recorder.normagram.RoundCameraProfile;
import org.telegram.utils.recorder.normagram.RoundRate;

/** Configures round-video recording. */
public class RoundVideoSettingsActivity extends BaseFragment {
    private static final int TYPE_HEADER = 0;
    private static final int TYPE_CHECK = 1;
    private static final int TYPE_VALUE = 2;
    private static final int TYPE_INFO = 3;

    private static final int ROW_GENERAL_HEADER = 0;
    private static final int ROW_PRESET = 1;
    private static final int ROW_FAST = 2;
    private static final int ROW_OUTPUT_RESOLUTION = 3;
    private static final int ROW_CAMERA_RESOLUTION = 4;
    private static final int ROW_FRAME_RATE = 5;
    private static final int ROW_BITRATE = 6;
    private static final int ROW_AUDIO = 7;
    private static final int ROW_MIC = 8;
    private static final int ROW_DENOISE = 9;
    private static final int ROW_STABILIZATION = 10;
    private static final int ROW_GENERAL_INFO = 11;
    private static final int ROW_COMPOSITION_HEADER = 12;
    private static final int ROW_COMPOSITION = 13;
    private static final int ROW_COMPOSITION_INFO = 14;
    private static final int ROW_DIAGNOSTICS = 15;
    private static final int ROW_ZOOM=16,ROW_STOCK=17,ROW_LIGHT=18,ROW_LIGHT_INFO=19;
    private boolean canBoost;
    private static final int[] BITRATES = {750_000, 1_000_000, 1_200_000, 1_500_000, 2_000_000, 2_500_000};
    private static final int[] AUDIO = {64_000, 96_000, 128_000};
    private static final int[] SIZES = {640, 480, 360};
    private static final String[] PRESETS = {"max", "balanced", "data_saver", "custom"};
    private static final int[] LABELS = {R.string.RoundMax, R.string.RoundBalanced, R.string.RoundSaver, R.string.RoundCustom};

    public static String presetLabel() {
        for (int i = 0; i < PRESETS.length; i++) {
            if (PRESETS[i].equals(SharedSettings.roundVideoQuality.get())) return LocaleController.getString(LABELS[i]);
        }
        return LocaleController.getString(R.string.RoundCustom);
    }

    private static void preset(int index) {
        SharedSettings.roundVideoQuality.set(PRESETS[index]);
        if (index == 3) return;
        SharedSettings.roundVideoSize.set(SIZES[index]);
        RoundRate.select(index==0 && RoundCameraProfile.defaultWide()?60:30);
        SharedSettings.roundVideoVideoBitrate.set(new int[]{2_500_000, 1_200_000, 750_000}[index]);
        SharedSettings.roundAudioBitrate.set(AUDIO[2 - index]);
        SharedSettings.roundVideoCameraResolution.set(RoundVideoSession.CameraResolution.values()[index]);
    }

    private RecyclerListView listView;
    private ListAdapter adapter;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(LocaleController.getString(R.string.RoundVideoSettings));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FrameLayout frameLayout = new FrameLayout(context);
        fragmentView = frameLayout;

        listView = new RecyclerListView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        listView.setLayoutManager(new LinearLayoutManager(context));
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(adapter = new ListAdapter(context));
        org.telegram.utils.recorder.normagram.RoundBoost.check(context,false,available->{
            if (getParentActivity()==null) return;
            canBoost=available;
            adapter.notifyDataSetChanged();
        });
        listView.setOnItemClickListener((view, position) -> onRowClicked(position));
        frameLayout.addView(listView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT
        ));
        return fragmentView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Nullable
    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    private void onRowClicked(int position) {
        if (position == ROW_STOCK) {
            SharedSettings.stockRoundCamera.set(!SharedSettings.stockRoundCamera.get());
            adapter.notifyItemChanged(position);
            return;
        }
        if (position == ROW_FAST) {
            SharedSettings.fastRounds.set(!SharedSettings.fastRounds.get());
            adapter.notifyItemChanged(position);
            return;
        }
        if(position==ROW_ZOOM){SharedSettings.rememberZoom.set(!SharedSettings.rememberZoom.get());adapter.notifyItemChanged(position);return;}
        if (position==ROW_LIGHT) {
            showChoice(R.string.NormaBoost,new CharSequence[]{LocaleController.getString(R.string.NormaAuto),
                    LocaleController.getString(R.string.NormaBoostOff)},i->{
                org.telegram.memo.MemoPrefs.lowLight(i==0);
                if (i==0) org.telegram.utils.recorder.normagram.RoundBoost.check(getContext(),true,available->{
                    canBoost=available;
                    if (getParentActivity()!=null) adapter.notifyDataSetChanged();
                });
            });
        } else if (position == ROW_DIAGNOSTICS) {
            presentFragment(new RoundCameraCheckActivity());
        } else if (position == ROW_PRESET) {
            CharSequence[] choices = new CharSequence[LABELS.length];
            for (int i = 0; i < LABELS.length; i++) choices[i] = LocaleController.getString(LABELS[i]);
            showChoice(R.string.RoundQuality, choices, RoundVideoSettingsActivity::preset);
        } else if (position == ROW_OUTPUT_RESOLUTION) {
            showChoice(R.string.RoundVideoOutputResolution, new CharSequence[]{"640 × 640", "480 × 480", "360 × 360"},
                    i -> SharedSettings.roundVideoSize.set(SIZES[i]));
        } else if (position == ROW_CAMERA_RESOLUTION) {
            showChoice(
                    R.string.RoundVideoCameraResolution,
                    new CharSequence[]{
                            LocaleController.getString(R.string.RoundVideoCameraResolutionHigh),
                            LocaleController.getString(R.string.RoundVideoCameraResolutionMedium),
                            LocaleController.getString(R.string.RoundVideoCameraResolutionLow)
                    },
                    index -> SharedSettings.roundVideoCameraResolution.set(
                            RoundVideoSession.CameraResolution.values()[index]
                    )
            );
        } else if (position == ROW_FRAME_RATE) {
            showChoice(
                    R.string.RoundVideoFrameRate,
                    new CharSequence[]{LocaleController.getString(R.string.NormaWide30),
                            LocaleController.getString(RoundCameraProfile.defaultWide()?R.string.NormaWide60:R.string.NormaCamera60)},
                    index -> RoundRate.select(index==0?30:60)
            );
        } else if (position == ROW_BITRATE || position == ROW_AUDIO) {
            boolean audio = position == ROW_AUDIO;
            int[] rates = audio ? AUDIO : BITRATES;
            CharSequence[] labels = new CharSequence[rates.length];
            for (int i = 0; i < rates.length; i++) labels[i] = formatBitrate(rates[i]);
            showChoice(audio ? R.string.RoundAudioRate : R.string.RoundVideoBitrate, labels,
                    i -> (audio ? SharedSettings.roundAudioBitrate : SharedSettings.roundVideoVideoBitrate).set(rates[i]));
        } else if (position == ROW_MIC || position == ROW_DENOISE) {
            var setting = position == ROW_MIC ? SharedSettings.roundAudioMic : SharedSettings.roundAudioDenoise;
            setting.set(!setting.get());
            adapter.notifyItemChanged(position);
        } else if (position == ROW_STABILIZATION) {
            SharedSettings.roundStabilization.set(!SharedSettings.roundStabilization.get());
            adapter.notifyItemChanged(position);
        } else if (position == ROW_COMPOSITION) {
            SharedSettings.roundVideoComposition.set(!SharedSettings.roundVideoComposition.get());
            adapter.notifyItemChanged(position);
        }
    }

    private void showChoice(int titleResId, CharSequence[] choices, ChoiceHandler handler) {
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(LocaleController.getString(titleResId));
        builder.setItems(choices, (dialog, index) -> {
            if (titleResId != R.string.RoundQuality && titleResId!=R.string.NormaBoost && titleResId!=R.string.RoundVideoFrameRate) preset(3);
            handler.onChoice(index);
            adapter.notifyDataSetChanged();
        });
        showDialog(builder.create());
    }

    private static String formatBitrate(int bitrate) {
        if (bitrate % 1_000_000 == 0) {
            return (bitrate / 1_000_000) + " Mbps";
        }
        if (bitrate > 1_000_000) {
            return String.format(java.util.Locale.US, "%.1f Mbps", bitrate / 1_000_000f);
        }
        return (bitrate / 1_000) + " kbps";
    }

    private interface ChoiceHandler {
        void onChoice(int index);
    }

    private static String cameraResolutionLabel(RoundVideoSession.CameraResolution resolution) {
        if (resolution == RoundVideoSession.CameraResolution.HIGH) {
            return LocaleController.getString(R.string.RoundVideoCameraResolutionHigh);
        } else if (resolution == RoundVideoSession.CameraResolution.MEDIUM) {
            return LocaleController.getString(R.string.RoundVideoCameraResolutionMedium);
        }
        return LocaleController.getString(R.string.RoundVideoCameraResolutionLow);
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {
        private final Context context;

        private ListAdapter(Context context) {
            this.context = context;
        }

        @Override
        public int getItemCount() {
            return canBoost?20:18;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int position = holder.getAdapterPosition();
            return position==ROW_STOCK || position==ROW_FAST || position==ROW_ZOOM || position==ROW_LIGHT || position == ROW_PRESET || position == ROW_DIAGNOSTICS || position == ROW_AUDIO || position == ROW_MIC || position == ROW_DENOISE
                    || position == ROW_OUTPUT_RESOLUTION
                    || position == ROW_CAMERA_RESOLUTION
                    || position == ROW_FRAME_RATE
                    || position == ROW_BITRATE
                    || position == ROW_COMPOSITION || position == ROW_STABILIZATION;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view;
            if (viewType == TYPE_HEADER) {
                view = new HeaderCell(context);
            } else if (viewType == TYPE_CHECK) {
                view = new RowIcons.Check(context);
            } else if (viewType == TYPE_VALUE) {
                TextSettingsCell cell = new RowIcons.Value(context);
                cell.setCanDisable(true);
                view = cell;
            } else {
                view = new TextInfoPrivacyCell(context);
            }
            view.setLayoutParams(new RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
            ));
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder.getItemViewType() == TYPE_HEADER) {
                HeaderCell cell = (HeaderCell) holder.itemView;
                cell.setText(position == ROW_GENERAL_HEADER
                        ? LocaleController.getString(R.string.RoundVideoGeneral)
                        : LocaleController.getString(R.string.RoundVideoComposition));
            } else if (holder.getItemViewType() == TYPE_CHECK) {
                var cell = (RowIcons.Check) holder.itemView;
                cell.setIcon(switch (position) {
                    case ROW_FAST -> R.drawable.msg_speed;
                    case ROW_ZOOM -> R.drawable.msg_zoomin;
                    case ROW_MIC -> R.drawable.msg_voice_unmuted;
                    case ROW_DENOISE -> R.drawable.msg_noise_on;
                    case ROW_STABILIZATION -> R.drawable.msg_photo_cropfix;
                    default -> R.drawable.msg_video;
                });
                if (position == ROW_STOCK) {
                    cell.setTextAndValueAndCheck(LocaleController.getString(R.string.NormaStockCamera),
                            LocaleController.getString(R.string.NormaStockCameraInfo), SharedSettings.stockRoundCamera.get(), true, false);
                    return;
                }
                if (position == ROW_FAST) {
                    cell.setTextAndValueAndCheck(LocaleController.getString(R.string.RoundFast),
                            LocaleController.getString(R.string.RoundFastInfo), SharedSettings.fastRounds.get(), true, true);
                    return;
                }
                if(position==ROW_ZOOM){cell.setTextAndCheck(LocaleController.getString(R.string.NormaRememberZoom),SharedSettings.rememberZoom.get(),false);return;}
                if (position == ROW_STABILIZATION) {
                    cell.setTextAndValueAndCheck(LocaleController.getString(R.string.NormaStabilization),
                            LocaleController.getString(R.string.NormaStabilizationInfo), SharedSettings.roundStabilization.get(), true, false);
                    return;
                }
                int label = position == ROW_MIC ? R.string.RoundMic : position == ROW_DENOISE ? R.string.RoundDenoise : R.string.RoundVideoCompositionEnabled;
                boolean checked = position == ROW_MIC ? SharedSettings.roundAudioMic.get() : position == ROW_DENOISE ?
                        SharedSettings.roundAudioDenoise.get() : SharedSettings.roundVideoComposition.get();
                cell.setTextAndCheck(LocaleController.getString(label), checked, position == ROW_MIC);
            } else if (holder.getItemViewType() == TYPE_VALUE) {
                TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                cell.setIcon(switch (position) {
                    case ROW_LIGHT -> R.drawable.msg_brightness_high;
                    case ROW_PRESET -> R.drawable.msg_filehq;
                    case ROW_AUDIO -> R.drawable.msg_voice_speaker;
                    case ROW_DIAGNOSTICS -> R.drawable.msg_photo_settings;
                    case ROW_OUTPUT_RESOLUTION -> R.drawable.msg_expand;
                    case ROW_CAMERA_RESOLUTION -> R.drawable.msg_camera;
                    case ROW_FRAME_RATE -> R.drawable.msg_speed;
                    default -> R.drawable.msg_video;
                });
                if (position==ROW_LIGHT) {
                    cell.setTextAndValue(LocaleController.getString(R.string.NormaBoost),LocaleController.getString(
                            org.telegram.memo.MemoPrefs.lowLight()?R.string.NormaAuto:R.string.NormaBoostOff),false);
                } else if (position == ROW_PRESET) {
                    cell.setTextAndValue(LocaleController.getString(R.string.RoundQuality), presetLabel(), true);
                } else if (position == ROW_AUDIO) {
                    cell.setTextAndValue(LocaleController.getString(R.string.RoundAudioRate), formatBitrate(SharedSettings.roundAudioBitrate.get()), true);
                } else if (position == ROW_DIAGNOSTICS) {
                    cell.setText(LocaleController.getString(R.string.RoundCheck), false);
                } else if (position == ROW_OUTPUT_RESOLUTION) {
                    cell.setTextAndValue(
                            LocaleController.getString(R.string.RoundVideoOutputResolution),
                            SharedSettings.roundVideoSize.get() + " × " + SharedSettings.roundVideoSize.get(),
                            true
                    );
                } else if (position == ROW_CAMERA_RESOLUTION) {
                    cell.setTextAndValue(
                            LocaleController.getString(R.string.RoundVideoCameraResolution),
                            cameraResolutionLabel(SharedSettings.roundVideoCameraResolution.get()),
                            true
                    );
                } else if (position == ROW_FRAME_RATE) {
                    cell.setTextAndValue(
                            LocaleController.getString(R.string.RoundVideoFrameRate),
                            SharedSettings.wide() ? LocaleController.getString(R.string.NormaWideShort) : SharedSettings.roundVideoFps.get()==60 ? "60 FPS" : "30 FPS",
                            true
                    );
                } else {
                    cell.setTextAndValue(
                            LocaleController.getString(R.string.RoundVideoBitrate),
                            formatBitrate(SharedSettings.roundVideoVideoBitrate.get()),
                            false
                    );
                }
            } else {
                TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                if (position==ROW_LIGHT_INFO) {cell.setText(LocaleController.getString(R.string.NormaBoostInfo));return;}
                cell.setText(position == ROW_GENERAL_INFO
                        ? LocaleController.getString(SharedSettings.wide() && org.telegram.utils.recorder.normagram.RoundCameraProfile.defaultWide()?R.string.NormaFullHeight60:R.string.NormaCameraGeneralInfo)
                        : LocaleController.getString(R.string.RoundVideoCompositionInfo));
            }
        }

        @Override
        public int getItemViewType(int position) {
            if (position == ROW_GENERAL_HEADER || position == ROW_COMPOSITION_HEADER) {
                return TYPE_HEADER;
            }
            if (position==ROW_STOCK || position==ROW_FAST || position==ROW_ZOOM || position == ROW_COMPOSITION || position == ROW_STABILIZATION || position == ROW_MIC || position == ROW_DENOISE) {
                return TYPE_CHECK;
            }
            if (position==ROW_LIGHT_INFO || position == ROW_GENERAL_INFO || position == ROW_COMPOSITION_INFO) {
                return TYPE_INFO;
            }
            return TYPE_VALUE;
        }
    }
}
