package org.telegram.memo;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import org.json.*;
import org.telegram.messenger.R;
import java.util.*;

final class Rules {
    record Problem(int label,int at) {}
    record Merge(JSONObject patch,int added,int same,int broken) {}

    static JSONArray array(JSONObject root,String key) {
        JSONArray items=root.optJSONArray(key);
        return items==null?new JSONArray():items;
    }

    static JSONArray array(String key) {return array(MemoPrefs.data(),key);}

    static JSONObject snapshot() throws JSONException {
        var copy=new JSONObject();
        for (String key:new String[]{"filters","filter_exclusions"}) copy.put(key,new JSONArray(array(key).toString()));
        return copy;
    }

    static List<Long> exceptions(long id) {
        var peers=new ArrayList<Long>();
        var all=array("filter_exclusions");
        for (int i=0;i<all.length();i++) {
            var entry=all.optJSONObject(i);
            if (entry!=null && entry.optLong("filter_id")==id) peers.add(entry.optLong("peer"));
        }
        return peers;
    }

    static void save(long id,JSONObject rule,List<Long> except) throws JSONException {
        var filters=new JSONArray();
        var excluded=new JSONArray();
        boolean placed=false;
        var old=array("filters");
        for (int i=0;i<old.length();i++) {
            var item=old.optJSONObject(i);
            if (item==null) continue;
            if (item.optLong("id")!=id) filters.put(item);
            else if (rule!=null) {filters.put(rule);placed=true;}
        }
        if (rule!=null && !placed) filters.put(rule);
        var all=array("filter_exclusions");
        for (int i=0;i<all.length();i++) {
            var entry=all.optJSONObject(i);
            if (entry!=null && entry.optLong("filter_id")!=id) excluded.put(entry);
        }
        if (rule!=null) for (long peer:except) excluded.put(new JSONObject().put("filter_id",id).put("peer",peer));
        SettingsTransfer.apply(new JSONObject().put("filters",filters).put("filter_exclusions",excluded));
    }

    /** Returns the plain text of an escaped phrase, or null for a real expression. */
    static String phrase(String pattern) {
        var text=new StringBuilder();
        for (int i=0;i<pattern.length();i++) {
            char c=pattern.charAt(i);
            if (c=='\\') {
                if (++i==pattern.length()) return null;
                c=pattern.charAt(i);
                if (c<128 && Character.isLetterOrDigit(c)) return null;
            } else if ("\\.+*?()|[]{}^$".indexOf(c)>=0) return null;
            text.append(c);
        }
        return text.toString();
    }

    static String title(JSONObject rule) {
        String pattern=rule.optString("pattern"), phrase=phrase(pattern);
        return phrase==null?pattern:phrase;
    }

    static Problem check(String pattern) {
        var open=new ArrayDeque<Integer>();
        int set=-1;
        for (int i=0;i<pattern.length();i++) {
            char c=pattern.charAt(i);
            if (c=='\\') {
                if (++i==pattern.length()) return new Problem(R.string.NormaRuleSlash,i);
            } else if (set>=0) {
                if (c==']' && i>set+1 && !(i==set+2 && pattern.charAt(set+1)=='^')) set=-1;
            } else if (c=='[') set=i;
            else if (c=='(') open.push(i);
            else if (c==')' && open.poll()==null) return new Problem(R.string.NormaRuleExtra,i+1);
        }
        if (set>=0) return new Problem(R.string.NormaRuleOpen,set+1);
        if (!open.isEmpty()) return new Problem(R.string.NormaRuleOpen,open.peek()+1);
        try {
            FilterRules.compile(pattern,false);
            return null;
        } catch (PatternSyntaxException e) {
            int at=e.getPattern()==null?0:Math.max(0,pattern.indexOf(e.getPattern()));
            return new Problem(String.valueOf(e.getDescription()).contains("repetition")?R.string.NormaRuleRepeat:R.string.NormaRuleOther,at+1);
        } catch (IllegalArgumentException e) {
            return new Problem(R.string.NormaRuleLong,1024);
        }
    }

    private static String identity(JSONObject rule) {
        return rule.optString("pattern")+"\n"+rule.optBoolean("ignore_case")+rule.optBoolean("reversed")+rule.optLong("peer");
    }

    static Merge merge(JSONObject current,JSONObject incoming) throws JSONException {
        var filters=new JSONArray(array(current,"filters").toString());
        var excluded=new JSONArray(array(current,"filter_exclusions").toString());
        var banned=new JSONArray(array(current,"shadow_ban").toString());
        var known=new HashSet<String>();
        var ids=new HashSet<Long>();
        long next=System.currentTimeMillis();
        for (int i=0;i<filters.length();i++) {
            var rule=filters.optJSONObject(i);
            if (rule!=null) {known.add(identity(rule));ids.add(rule.optLong("id"));}
        }
        int added=0,same=0,broken=0;
        var renamed=new HashMap<Long,Long>();
        var source=array(incoming,"filters");
        for (int i=0;i<source.length();i++) {
            var rule=source.optJSONObject(i);
            String pattern=rule==null?"":rule.optString("pattern");
            if (pattern.isEmpty() || check(pattern)!=null) {broken++;continue;}
            if (!known.add(identity(rule))) {same++;continue;}
            long old=rule.optLong("id"), id=old;
            while (id==0 || !ids.add(id)) id=next++;
            renamed.put(old,id);
            filters.put(new JSONObject(rule.toString()).put("id",id));
            added++;
        }
        var except=array(incoming,"filter_exclusions");
        for (int i=0;i<except.length();i++) {
            var entry=except.optJSONObject(i);
            Long id=entry==null?null:renamed.get(entry.optLong("filter_id"));
            if (id!=null && entry.optLong("peer")!=0) excluded.put(new JSONObject().put("filter_id",id).put("peer",entry.optLong("peer")));
        }
        var people=new HashSet<Long>();
        for (int i=0;i<banned.length();i++) people.add(banned.optLong(i));
        var hidden=array(incoming,"shadow_ban");
        for (int i=0;i<hidden.length();i++) {
            long id=hidden.optLong(i);
            if (id==0) broken++;
            else if (people.add(id)) {banned.put(id);added++;}
            else same++;
        }
        return new Merge(new JSONObject().put("filters",filters).put("filter_exclusions",excluded).put("shadow_ban",banned),added,same,broken);
    }

    static JSONArray without(JSONArray source,long value) {
        var next=new JSONArray();
        for (int i=0;i<source.length();i++) if (source.optLong(i)!=value) next.put(source.optLong(i));
        return next;
    }

    static String quote(String phrase) {return Pattern.quote(phrase);}

    private Rules() {}
}
