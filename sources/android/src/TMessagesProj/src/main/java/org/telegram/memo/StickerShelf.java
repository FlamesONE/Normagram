package org.telegram.memo;

import android.content.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.File;
import java.util.*;
import org.telegram.messenger.*;
import org.telegram.messenger.R;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.StickerEmojiCell;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

public final class StickerShelf {
    private final int slot;
    private final long owner;
    private final SharedPreferences prefs;
    private static final long DAY=86400;
    private static final int MAX=20;

    public StickerShelf(int slot) {
        this(slot,Memo.account(slot));
    }

    StickerShelf(int slot,long owner) {
        this.slot=slot;
        this.owner=owner;
        prefs=ApplicationLoader.applicationContext.getSharedPreferences("norma_stickers_"+owner,0);
    }

    private ArrayList<Long> ids(String key) {
        var ids=new ArrayList<Long>();
        for(String value:prefs.getString(key,"").split(",")) {
            try {ids.add(Long.parseLong(value));} catch(NumberFormatException ignored) {}
        }
        return ids;
    }

    private void changed() {
        if (Memo.account(slot)==owner)
            NotificationCenter.getInstance(slot).postNotificationName(NotificationCenter.recentDocumentsDidLoad,false,MediaDataController.TYPE_IMAGE);
    }

    private SharedPreferences.Editor save(TLRPC.Document doc) {
        var data=new SerializedData();
        try {
            doc.serializeToStream(data);
            return prefs.edit().putString("doc"+doc.id,Base64.encodeToString(data.toByteArray(),Base64.NO_WRAP));
        } finally {data.cleanup();}
    }

    private TLRPC.Document read(long id) {
        String encoded=prefs.getString("doc"+id,null);
        if(encoded==null) return null;
        try {
            var stream=new SerializedData(Base64.decode(encoded,Base64.NO_WRAP));
            try {
                var doc=TLRPC.Document.TLdeserialize(stream,stream.readInt32(true),true);
                if(doc!=null && doc.id==id && StickerHistory.added(slot,doc)) return doc;
            } finally {stream.cleanup();}
        } catch(RuntimeException e) {android.util.Log.w("Normagram","Invalid sticker metadata");}
        return null;
    }

    public static void badge(StickerEmojiCell cell,int slot,TLRPC.Document doc) {
        TextView badge=cell.findViewWithTag("norma_local");
        boolean show=new StickerShelf(slot).local(doc.id);
        if(!show) {if(badge!=null) badge.setVisibility(View.GONE);return;}
        if(badge==null) {
            badge=new TextView(cell.getContext());
            badge.setTag("norma_local");
            badge.setTextSize(9);
            badge.setGravity(Gravity.CENTER);
            badge.setBackgroundColor(0xcf212121);
            badge.setTextColor(0xffffffff);
            cell.addView(badge,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        }
        badge.setVisibility(View.VISIBLE);
        badge.setText(getString(R.string.NormaLocalOnly));
    }

    public boolean local(long id) {return prefs.contains("fav"+id);}
    public boolean pinned(long id) {return ids("pins").contains(id);}

    public boolean favorite(TLRPC.Document doc,boolean remove,int count,int limit) {
        if(remove && local(doc.id)) prefs.edit().remove("fav"+doc.id).apply();
        else if(!remove && count>=limit) {
            save(doc).putLong("fav"+doc.id,System.currentTimeMillis()).apply();
            Toast.makeText(ApplicationLoader.applicationContext,getString(R.string.NormaLocalOnly),1).show();
        } else return false;
        changed();
        return true;
    }

    public void pin(TLRPC.Document doc,boolean pin) {
        var pins=ids("pins");
        pins.remove(doc.id);
        if(pin && pins.size()>=MAX) {
            Toast.makeText(ApplicationLoader.applicationContext,getString(R.string.NormaPinLimit),1).show();
            return;
        }
        if(pin) pins.add(0,doc.id);
        save(doc).putString("pins",android.text.TextUtils.join(",",pins)).apply();
        changed();
    }

    public void move(int from,int to) {
        var pins=ids("pins");
        if(from<0 || to<0 || from>=pins.size() || to>=pins.size()) return;
        pins.add(to,pins.remove(from));
        prefs.edit().putString("pins",android.text.TextUtils.join(",",pins)).apply();
        changed();
    }

    public ArrayList<TLRPC.Document> combine(ArrayList<TLRPC.Document> docs,boolean recent) {
        var order=recent?ids("pins"):new ArrayList<Long>();
        if(!recent) {
            for(String k:prefs.getAll().keySet()) if(k.startsWith("fav")) order.add(Long.parseLong(k.substring(3)));
            order.sort((a,b)->Long.compare(prefs.getLong("fav"+b,0),prefs.getLong("fav"+a,0)));
        }
        if(order.isEmpty()) return docs;
        var map=new LinkedHashMap<Long,TLRPC.Document>();
        for(long id:order) {
            var doc=read(id);
            if(doc!=null) map.put(id,doc);
        }
        for(var doc:docs) map.put(doc.id,doc);
        var result=new ArrayList<>(map.values());
        if(recent && result.size()>StickerHistory.limit()) result.subList(StickerHistory.limit(),result.size()).clear();
        return result;
    }

    public void sent(TLRPC.Document doc,long dialog,int mid,long date) {
        if (mid<=0 || date<=GhostSession.now()-30*DAY || owner==0) return;
        String id="use"+doc.id;
        var events=new LinkedHashSet<>(prefs.getStringSet(id,Collections.emptySet()));
        events.removeIf(value->Long.parseLong(value.split("/",2)[0])<=GhostSession.now()-30*DAY);
        if(events.add(date+"/"+dialog+"/"+mid)) save(doc).putStringSet(id,events).apply();
    }

    public ArrayList<TLRPC.Document> frequent() {
        ArrayList<TLRPC.Document> result=new ArrayList<>();
        if (!ChatOptions.on("frequent_stickers")) return result;
        var scores=new HashMap<Long,Integer>();
        long start=GhostSession.now()-30*DAY;
        for(var k:prefs.getAll().keySet()) if(k.startsWith("use")) {
            int count=0;
            for(String value:prefs.getStringSet(k,Collections.emptySet())) if(Long.parseLong(value.split("/",2)[0])>start) count++;
            if(count>0) scores.put(Long.parseLong(k.substring(3)),count);
        }
        var order=new ArrayList<>(scores.keySet());
        order.sort(Comparator.<Long>comparingInt(scores::get).reversed().thenComparingLong(Long::longValue));
        for(long id:order) {
            var doc=read(id);
            if(doc!=null) result.add(doc);
            if(result.size()==40) break;
        }
        return result;
    }

    public void label(TLRPC.Document doc,String tag) {
        var edit=save(doc);
        if(tag.trim().isEmpty()) edit.remove("tag"+doc.id);
        else edit.putString("tag"+doc.id,tag.trim());
        edit.apply();
    }

    public ArrayList<TLRPC.Document> search(String query) {
        ArrayList<TLRPC.Document> result=new ArrayList<>();
        if(query==null || query.trim().isEmpty()) return result;
        String term=fold(query.trim());
        for(String k:prefs.getAll().keySet()) if(k.startsWith("tag") && fold(prefs.getString(k,"")).contains(term)) {
            var doc=read(Long.parseLong(k.substring(3)));
            if(doc!=null) result.add(doc);
        }
        return result;
    }

    private static String fold(String text) {return text.toLowerCase(Locale.ROOT).replace('ё','е');}

    public void menu(TLRPC.Document doc,List<CharSequence> items,List<Integer> icons,List<Integer> actions) {
        if(doc==null || MessageObject.isMaskDocument(doc)) return;
        items.add(getString(pinned(doc.id)?R.string.NormaUnpinSticker:R.string.NormaPinSticker));
        icons.add(R.drawable.msg_pin);actions.add(20);
        items.add(getString(prefs.contains("tag"+doc.id)?R.string.NormaEditTag:R.string.NormaAddTag));
        icons.add(R.drawable.msg_edit);actions.add(21);
        items.add(getString(R.string.Copy));icons.add(R.drawable.msg_copy);actions.add(22);
        if(pinned(doc.id) && ids("pins").size()>1) {
            items.add(getString(R.string.NormaReorder));icons.add(R.drawable.msg_customize);actions.add(23);
        }
    }

    public void run(Context context,TLRPC.Document doc,int action) {
        if(action==20) pin(doc,!pinned(doc.id));
        if(action==21) {
            var input=new EditText(context);
            input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
            input.setText(prefs.getString("tag"+doc.id,""));
            input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
            input.setSingleLine();
            input.setPadding(dp(20),dp(8),dp(20),dp(8));
            new AlertDialog.Builder(context).setTitle(getString(R.string.NormaTags)).setView(input)
                .setPositiveButton(getString(R.string.Save),(d,i)->label(doc,input.getText().toString()))
                .setNegativeButton(getString(R.string.Cancel),null).show();
        }
        if(action==22) copy(context,doc);
        if(action==23) {
            var grid=new GridLayout(context);
            grid.setColumnCount(4);
            grid.setPadding(dp(12),0,dp(12),0);
            var dialog=new AlertDialog.Builder(context).setTitle(getString(R.string.NormaDrag)).setView(grid)
                    .setPositiveButton(getString(R.string.Close),null).create();
            for(long id:ids("pins")) {
                var value=read(id);
                if(value==null) continue;
                var cell=new StickerEmojiCell(context,false,null);
                cell.setSticker(value,"recent",false);
                cell.setTag(id);
                cell.setOnLongClickListener(v->v.startDrag(ClipData.newPlainText("",""),new View.DragShadowBuilder(v),v,0));
                cell.setOnDragListener((v,event)->{
                    if(!(event.getLocalState() instanceof View source) || source.getParent()!=grid) return false;
                    if(event.getAction()==DragEvent.ACTION_DROP && source!=v) {
                        var order=ids("pins");
                        move(order.indexOf(source.getTag()),order.indexOf(v.getTag()));
                        int target=grid.indexOfChild(v);
                        grid.removeView(source);
                        grid.addView(source,target,new GridLayout.LayoutParams(new ViewGroup.LayoutParams(dp(60),dp(60))));
                    }
                    return true;
                });
                grid.addView(cell,dp(60),dp(60));
            }
            dialog.show();
        }
    }

    private void copy(Context context,TLRPC.Document doc) {
        Utilities.globalQueue.postRunnable(()->{
            try {
                var source=FileLoader.getInstance(slot).getPathToAttach(doc,true);
                if(!source.isFile()) source=FileLoader.getInstance(slot).getPathToAttach(doc);
                File out=new File(context.getFilesDir(),"cache/sticker_"+doc.id+"."+FileLoader.getExtensionByMimeType(doc.mime_type));
                out.getParentFile().mkdirs();
                if(!source.isFile() || !AndroidUtilities.copyFile(source,out)) throw new java.io.IOException();
                var uri=FileProvider.getUriForFile(context,ApplicationLoader.getApplicationId()+".provider",out);
                AndroidUtilities.runOnUIThread(()->{
                    if(owner==Memo.account(slot)) context.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newUri(context.getContentResolver(),"Sticker",uri));
                });
            } catch(Exception e) {
                AndroidUtilities.runOnUIThread(()->Toast.makeText(context,getString(R.string.NormaMissingSticker),1).show());
            }
        });
    }
}
