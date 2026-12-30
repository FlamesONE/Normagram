package org.telegram.memo;

import android.content.Context;
import android.graphics.PorterDuff;
import android.view.Gravity;
import android.widget.ImageView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;

public final class RowIcons {
    private RowIcons() {}

    static ImageView image(Context context) {
        ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ThemeBind.colorFilter(image, Theme.key_windowBackgroundWhiteGrayIcon, PorterDuff.Mode.SRC_IN);
        return image;
    }

    public static final class Check extends TextCheckCell {
        private final ImageView image;

        public Check(Context context) {
            super(context, 58);
            image = image(context);
            addView(image, LayoutHelper.createFrame(24, 24, Gravity.CENTER_VERTICAL |
                    (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT), 16, 0, 16, 0));
        }

        public void setIcon(int id) {
            image.setImageResource(id);
        }
    }

    public static final class Value extends TextSettingsCell {
        public Value(Context context) {
            super(context);
            setBetterLayout(false);
            getTextView().setSingleLine(false);
            getTextView().setMaxLines(2);
        }

        @Override protected void onMeasure(int width, int height) {
            super.onMeasure(width, height);
            // Stock release cells reserve space for the value but ignore the leading icon.
            int end = getValueTextView().getVisibility() == VISIBLE
                    ? getValueTextView().getMeasuredWidth() + AndroidUtilities.dp(25) : AndroidUtilities.dp(17);
            int titleWidth = Math.max(0, getMeasuredWidth() - AndroidUtilities.dp(58) - end);
            getTextView().measure(MeasureSpec.makeMeasureSpec(titleWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY));
        }
    }

    static int of(String key, int label) {
        int icon = switch (key) {
            case "enabled", "show_ghost_status" -> R.drawable.norma_ghost;
            case "ghost_per_account" -> R.drawable.msg_openprofile;
            case "hide_read", "menu_views" -> R.drawable.msg_markread;
            case "hide_story_views" -> R.drawable.msg_stories_stealth;
            case "hide_online" -> R.drawable.msg_online;
            case "hide_typing", "save_edits", "notes", "edited_mark" -> R.drawable.msg_edit;
            case "offline_after_online" -> R.drawable.msg_leave;
            case "read_after_reply" -> R.drawable.menu_reply;
            case "schedule_messages", "show_seconds", "vault_weekly" -> R.drawable.msg_calendar2;
            case "read_after_reaction", "menu_reactions" -> R.drawable.msg_reactions;
            case "read_after_poll" -> R.drawable.menu_poll_notify;
            case "silent_mode" -> R.drawable.msg_silent;
            case "story_view_mode" -> R.drawable.msg_stories_views;
            case "save_deleted", "recording" -> R.drawable.msg_delete;
            case "save_bots" -> R.drawable.msg_bot;
            case "save_media", "hide_attach" -> R.drawable.msg_sendfile;
            case "save_expired", "hide_timer" -> R.drawable.msg_autodelete;
            case "show_label", "deleted_mark" -> R.drawable.menu_tag_filter;
            case "translucent", "deleted_opacity" -> R.drawable.msg_blur_linear;
            case "show_deleted_time", "unanswered_hours" -> R.drawable.msg_recent;
            case "collapse_deleted", "swipe_right" -> R.drawable.msg_archive;
            case "deleted_in_preview" -> R.drawable.msg_message;
            case "save_view_once" -> R.drawable.msg_spoiler;
            case "save_chat_on_delete" -> R.drawable.msg_download;
            case "save_read_dates" -> R.drawable.msg_seen;
            case "save_last_seen" -> R.drawable.menu_premium_seen;
            case "media_private" -> R.drawable.msg_contact;
            case "media_private_groups", "hide_reactions_groups" -> R.drawable.msg_groups;
            case "media_public_groups" -> R.drawable.menu_website;
            case "media_private_channels" -> R.drawable.msg_secret;
            case "media_public_channels", "hide_similar_channels", "hide_reactions_channels" -> R.drawable.msg_channel;
            case "media_limit_mb", "vault_check" -> R.drawable.menu_storage_path;
            case "media_wifi_mb" -> R.drawable.msg_filehq;
            case "media_mobile_mb" -> R.drawable.menu_phone;
            case "hide_blocked" -> R.drawable.msg_block;
            case "filters_enabled" -> R.drawable.msg_text_check;
            case "filters_in_chats" -> R.drawable.msg_viewchats;
            case "filter_show" -> R.drawable.msg_views;
            case "show_peer_id" -> R.drawable.menu_hashtag;
            case "hide_ads" -> R.drawable.menu_feature_noads;
            case "hide_stories" -> R.drawable.msg_menu_stories;
            case "hide_premium_status" -> R.drawable.menu_feature_premium;
            case "hide_all_chats_folder" -> R.drawable.msg_folders;
            case "confirm_sticker", "recent_stickers_limit" -> R.drawable.msg_sticker;
            case "confirm_gif" -> R.drawable.msg_gif;
            case "confirm_voice", "hide_mic" -> R.drawable.msg_voice_unmuted;
            case "confirm_round" -> R.drawable.msg_videocall;
            case "beacon_words", "delivery" -> R.drawable.msg_notifications;
            case "beacon_muted", "channel_button" -> R.drawable.msg_mute;
            case "keep_deleted_notification" -> R.drawable.msg_pin;
            case "menu_hide" -> R.drawable.menu_select_quote;
            case "show_forwards" -> R.drawable.msg_forward;
            case "hide_commands", "hide_bot_popup" -> R.drawable.msg_bots;
            case "hide_emoji_button" -> R.drawable.msg_smile_status;
            case "hide_gift" -> R.drawable.msg_input_gift;
            case "hide_ai" -> R.drawable.menu_feature_intro;
            case "hide_reactions_private" -> R.drawable.msg_contacts;
            case "hide_share" -> R.drawable.msg_share;
            case "skip_link_warning", "link_preview" -> R.drawable.msg_link;
            case "username_link" -> R.drawable.msg_mention;
            case "filter_zalgo" -> R.drawable.msg_text_outlined;
            case "menu_snapshot" -> R.drawable.msg_photos;
            case "menu_translate" -> R.drawable.msg_translate;
            case "voice_autoplay" -> R.drawable.msg_played;
            case "voice_resume" -> R.drawable.msg_retry;
            case "round_light" -> R.drawable.msg_brightness_high;
            case "frequent_stickers" -> R.drawable.msg_fave;
            case "only_added_stickers" -> R.drawable.menu_sticker_add;
            case "hide_greeting_sticker" -> R.drawable.msg_emoji_cat;
            case "round_video_quality" -> R.drawable.msg_camera;
            case "original_look" -> R.drawable.msg_home;
            case "bubble_width" -> R.drawable.msg_expand;
            case "bubble_radius" -> R.drawable.msg_msgbubble;
            case "avatar_radius" -> R.drawable.msg_customize;
            case "compact_chats", "message_menu" -> R.drawable.msg_list;
            case "night_schedule" -> R.drawable.menu_night_mode_24;
            case "stream_mode" -> R.drawable.msg_screencast_off;
            case "battery" -> R.drawable.settings_power;
            case "vault_save" -> R.drawable.msg_save_story;
            case "vault_load" -> R.drawable.msg_reset;
            default -> 0;
        };
        if (icon != 0) return icon;
        if (label == R.string.NormaArchive) return R.drawable.msg_archive_stories;
        if (label == R.string.NormaCopySaved) return R.drawable.msg_discussion;
        if (label == R.string.NormaDuration) return R.drawable.msg_recent;
        if (label == R.string.NormaAddRule) return R.drawable.msg_add;
        if (label == R.string.NormaHidden) return R.drawable.msg_block2;
        if (label == R.string.NormaCopyFilters) return R.drawable.msg_copy;
        if (label == R.string.NormaImport || label == R.string.NormaPasteFilters) return R.drawable.msg_openin;
        if (label == R.string.NormaExport) return R.drawable.msg_shareout;
        if (label == R.string.RoundCheck) return R.drawable.msg_photo_settings;
        if (label == R.string.NormaAccent) return R.drawable.msg_colors;
        if (label == R.string.NormaChanged) return R.drawable.msg_log;
        if (label == R.string.NormaPresetTitle) return R.drawable.menu_premium_tools;
        if (label == R.string.NormaResetSection) return R.drawable.msg_clear;
        return R.drawable.msg_settings;
    }
}
