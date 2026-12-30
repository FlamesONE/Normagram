package org.telegram.memo;

import org.json.JSONObject;

public class FilterRulesTest {
    public static void main(String[] args) throws Exception {
        JSONObject data = new JSONObject("""
                {"filters":[{"id":1,"pattern":"(a+)+$","ignore_case":true},
                  {"id":2,"pattern":"^ok","peer":-42,"reversed":true},
                  {"id":3,"pattern":"[","reversed":true}],
                 "filter_exclusions":[{"filter_id":1,"peer":8}],"shadow_ban":[45]}
                """);
        FilterRules rules = new FilterRules(data);
        if (FilterRules.peer(-42, true) != -1000000000042L || FilterRules.peer(-42, false) != -42
                || !rules.hide(7, 3, "AAA") || rules.hide(8, 3, "aaa") || rules.hide(-42, 3, "ok")
                || !rules.hide(-42, 3, "no") || !rules.hide(8, 45, "") || rules.hide(7, 3, "a".repeat(30000) + "!")
                || new FilterRules(data.put("filters_enabled", false)).hide(8, 45, "")) throw new AssertionError();
        System.out.println("PASS Bot API IDs, case, inversion, exceptions, hidden peers, invalid and nested regex");
    }
}
