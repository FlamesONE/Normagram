package org.telegram.memo;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;

import java.util.ArrayList;
import java.util.List;


record ArchiveQuery(long owner, boolean edits, boolean sent, long dialog, long author, int type,
                    long from, long until, String term) {
    record Row(MemoStore.Key key, int sent, long event, long author, String text, String media, boolean found, boolean protectedContent) {
        long time(boolean bySent) { return bySent ? sent : event; }
        int kind() {
            if (media == null || media.isEmpty()) return 1;
            if (media.startsWith("JPEG") || media.startsWith("image/")) return 2;
            if (media.startsWith("video/")) return 3;
            if (media.startsWith("audio/")) return 4;
            return 5;
        }
    }
    static final int LIMIT = 40;
    private static final String CHANGES =
            "SELECT dialog,mid,sent,date,sender,body,media,0,protected,seq FROM (" +
            "SELECT dialog,mid,sent,date,sender,body,media,protected,rowid seq FROM edit_versions WHERE account=? UNION ALL " +
            "SELECT dialog,mid,NULL,date,0,body,'',1,-rowid FROM edits WHERE account=?)";
    private static final String DELETED =
            "SELECT dialog,mid,date,deletedAt,sender,body,media,deletedHow='found',protected,0 FROM deleted WHERE account=?";

    List<Row> list(SQLiteDatabase db, int offset, int limit, CancellationSignal signal) {
        return list(db,offset,limit,signal,0);
    }

    List<Row> list(SQLiteDatabase db,int offset,int limit,CancellationSignal signal,long topic) {
        String column = sent ? "3" : "4";
        String ownerId = Long.toString(owner);
        String[] args = edits ? new String[]{ownerId,ownerId} : new String[]{ownerId};
        String needle=SearchText.fold(term);
        String filter="";
        if (!edits) {
            String time = sent ? "date" : "deletedAt";
            if (from>0) filter+=" AND "+time+">="+from;
            if (until>0) {
                String upper = time+"<"+until;
                filter += from>0 ? " AND "+upper : " AND ("+upper+" OR "+time+" IS NULL)";
            }
            if (type!=0) filter+=" AND CASE WHEN media IS NULL OR media='' THEN 1 "+
                    "WHEN media GLOB 'JPEG*' OR media GLOB 'image/*' THEN 2 "+
                    "WHEN media GLOB 'video/*' THEN 3 WHEN media GLOB 'audio/*' THEN 4 ELSE 5 END="+type;
            if (topic!=0) filter+=" AND topic="+topic;
            if (author!=0) filter+=" AND sender="+author;
            if (!needle.isEmpty()) {
                filter+=" AND instr(searchable,?)>0";
                args=new String[]{ownerId,needle};
            }
        }
        String scope=dialog==0?ChatLock.except(owner):"dialog="+dialog;
        String sql = (edits ? CHANGES : DELETED) + (scope.isEmpty() ? "" : (edits ? " WHERE " : " AND ")+scope)
                + filter+" ORDER BY "+column+" DESC,dialog,mid DESC"+(edits?",4 DESC,10 DESC":"");
        if (!edits) {
            sql+=" LIMIT "+limit+" OFFSET "+offset;
            offset=0;
        }
        var result = new ArrayList<Row>();
        var seen = new java.util.HashSet<MemoStore.Key>();
        try (Cursor c = db.rawQuery(sql,args,signal)) {
            while (c.moveToNext()) {
                signal.throwIfCanceled();
                var key = new MemoStore.Key(owner,c.getLong(0),c.getInt(1));
                Row row = new Row(key,c.getInt(2),c.getLong(3),c.getLong(4),
                        c.isNull(5)?"":c.getString(5),c.isNull(6)?"":c.getString(6),c.getInt(7)==1,c.getInt(8)!=0);
                long time = row.time(sent);
                if (author!=0 && row.author!=author || type!=0 && type!=row.kind()
                        || time<from || until>0 && time>=until) continue;
                if (edits && !needle.isEmpty() && !SearchText.index(row.text,row.media).contains(needle)) continue;
                if (edits && !seen.add(key) || offset-- > 0) continue;
                result.add(row);
                if (result.size()==limit) break;
            }
        }
        return result;
    }
}
