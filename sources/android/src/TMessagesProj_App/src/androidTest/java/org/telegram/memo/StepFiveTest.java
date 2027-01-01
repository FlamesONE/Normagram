package org.telegram.memo;
import org.telegram.tlgen.*;

import android.test.InstrumentationTestCase;

import org.json.JSONObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.LauncherIconController;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

public class StepFiveTest extends InstrumentationTestCase {
    private JSONObject merge(String patch) throws Exception {
        return MemoBackup.merge(new JSONObject(),new JSONObject(patch));
    }

    public void testLimits() throws Exception {
        var o=merge("{\"bubble_width\":319,\"bubble_radius\":18,\"avatar_radius\":0,\"deleted_opacity\":101,\"night_start\":24,\"compact_chats\":true}");
        assertEquals(430,o.getInt("bubble_width"));
        assertEquals(17,o.getInt("bubble_radius"));
        assertEquals(50,o.getInt("avatar_radius"));
        assertEquals(62,o.getInt("deleted_opacity"));
        assertEquals(22,o.getInt("night_start"));
        assertTrue(o.getBoolean("compact_chats"));
        o=merge("{\"bubble_width\":720,\"avatar_radius\":20,\"deleted_opacity\":30}");
        assertEquals(720,o.getInt("bubble_width"));
        assertEquals(20,o.getInt("avatar_radius"));
        assertEquals(30,o.getInt("deleted_opacity"));
    }

    public void testMarks() throws Exception {
        for (String[] pair:new String[][]{{"","trash"},{"✕","cross"},{"👁","eye"},{" ","none"},{"удалено","удалено"}}) {
            var o=merge(new JSONObject().put("deleted_mark",pair[0]).toString());
            assertEquals(pair[1],o.getString("deleted_mark"));
            assertEquals(pair[0],MemoBackup.portableMark(pair[1]));
        }
        assertEquals("trash",merge("{\"deleted_mark\":\"12345678901234567\"}").getString("deleted_mark"));
    }

    public void testAccents() throws Exception {
        var base=merge("{\"account_accents\":{\"12\":\"#e17076\",\"x\":\"#ffffff\",\"13\":\"red\"}}");
        assertEquals("{\"12\":\"#e17076\"}",base.getJSONObject("account_accents").toString());
        assertEquals(0,MemoBackup.merge(base,new JSONObject("{\"account_accents\":{\"12\":\"\"}}")).getJSONObject("account_accents").length());
    }

    public void testApply() throws Exception {
        var old=SettingsTransfer.export();
        try {
            SettingsTransfer.apply(new JSONObject("{\"bubble_width\":344,\"bubble_radius\":6,\"avatar_radius\":25,\"deleted_opacity\":40,\"compact_chats\":true}"));
            assertEquals(800,Look.width(1000));
            assertEquals(6,SharedConfig.bubbleRadius);
            assertEquals(10f,Look.corner(20,40));
            assertEquals(4f,Look.corner(4,40));
            assertEquals(.4f,Look.opacity(),.001f);
            assertTrue(Look.lift()>0);
            var file=new JSONObject(SettingsTransfer.file());
            assertEquals(6,file.getInt("bubble_radius"));
            assertEquals(344,file.getInt("bubble_width"));
        } finally {SettingsTransfer.apply(old);}
        assertEquals(old.getInt("bubble_radius"),SharedConfig.bubbleRadius);
        assertEquals(old.getInt("bubble_width")>=430?1000:Look.width(1000),Look.width(1000));
    }

    public void testAppearanceRowsFitNarrowScreen() throws Throwable {
        runTestOnUiThread(() -> {
            var context = getInstrumentation().getTargetContext();
            int width = org.telegram.messenger.AndroidUtilities.dp(320);
            int spec = android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY);
            var row = new RowIcons.Value(context);
            row.setIcon(RowIcons.of("deleted_mark", R.string.NormaMarkStyle));
            row.setTextAndValue("Метка удалённого сообщения", "Корзина", true);
            row.measure(spec, 0);
            row.layout(0, 0, width, row.getMeasuredHeight());
            var title = row.getTextView();
            var value = row.getValueTextView();
            assertTrue(value.getWidth() > 0);
            assertTrue(title.getRight() <= value.getLeft() || value.getRight() <= title.getLeft());

            var slider = new LookSlider(context, RowIcons.of("deleted_opacity", R.string.NormaOpacity),
                    "Прозрачность удалённых сообщений", 30, 100, 62, 62, v -> v + "%", (v, done) -> {});
            slider.measure(spec, 0);
            slider.layout(0, 0, width, slider.getMeasuredHeight());
            assertTrue(slider.getChildAt(0).getBottom() <= slider.getChildAt(1).getTop());
            assertTrue(slider.getChildAt(1).getHeight() > 0);
        });
    }

    public void testOriginalLook() throws Exception {
        boolean old=Look.original();
        try {
            for (boolean on:new boolean[]{true,false}) {
                SettingsTransfer.apply(new JSONObject().put("original_look",on));
                assertEquals(on,LauncherIconController.isEnabled(LauncherIconController.LauncherIcon.TELEGRAM));
                assertEquals(!on,LauncherIconController.isEnabled(LauncherIconController.LauncherIcon.DEFAULT));
                assertEquals(on?"Telegram":"Normagram",LocaleController.getString(R.string.AppName));
            }
        } finally {SettingsTransfer.apply(new JSONObject().put("original_look",old));}
    }

    public void testOwnConnectionUntilPushArrives() {
        assertFalse(Push.configured());
        assertTrue(Push.own(false));
        assertTrue(ConnectionsManager.getInstance(0).isPushConnectionEnabled());
    }

    public void testWeekly() {
        assertEquals(List.of("Normagram-weekly-20261201-000000.normagram"),VaultJob.outdated(List.of("Normagram-weekly-20261215-000000.normagram",
                "Normagram-weekly-20261201-000000.normagram","photo.jpg","Normagram-weekly-old.normagram","History.normagram",
                "Normagram-weekly-20261222-000000.normagram","Normagram-weekly-20261229-000000.normagram")));
        assertTrue(VaultJob.outdated(List.of("Normagram-weekly-20261215-000000.normagram")).isEmpty());
    }

    public void testJob() throws Exception {
        var out=new ByteArrayOutputStream();
        VaultJob.save(out,"тест",()->{});
        assertTrue(Crypt.sealed(out.toByteArray()));
        var plan=VaultJob.open(new ByteArrayInputStream(out.toByteArray()),"тест",()->{});
        assertEquals(0,plan.summary().added());
        assertEquals(0,plan.summary().files());
        VaultJob.remove(plan.source().getParentFile());
        assertFalse(plan.source().exists());
        assertTrue(VaultJob.health(()->{}).records()>=plan.summary().existing()-1);
    }

    public void testShotNames() {
        var m=new TLRPC.TL_message();
        m.id=7;m.message="привет";m.dialog_id=-50;m.post_author="Анна";m.flags|=65536;
        m.peer_id=new TLGen_Peer_peerChat();m.peer_id.chat_id=50;
        m.from_id=new TLGen_Peer_peerUser();m.from_id.user_id=46;m.flags|=256;
        m.fwd_from=new TLGen_MessageFwdHeader_messageFwdHeader();m.fwd_from.from_name="Павел";m.fwd_from.flags|=32;m.flags|=4;
        var copy=MessageShot.clone(m);
        assertEquals("Павел",copy.fwd_from.from_name);
        MessageShot.hide(copy);
        assertNull(copy.fwd_from);
        assertNull(copy.post_author);
        assertEquals("привет",copy.message);
        assertEquals("Павел",m.fwd_from.from_name);
    }

    public void testShotRefusesProtected() {
        var m=new TLRPC.TL_message();
        m.id=7;m.message="x";m.dialog_id=46;m.peer_id=new TLGen_Peer_peerUser();m.peer_id.user_id=46;
        m.from_id=m.peer_id;m.media=new TLRPC.TL_messageMediaEmpty();
        assertTrue(MessageShot.allowed(new MessageObject(0,m,false,false)));
        m.noforwards=true;
        assertFalse(MessageShot.allowed(new MessageObject(0,m,false,false)));
    }
}
