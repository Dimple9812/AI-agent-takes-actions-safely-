package com.oncall.tools;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** Permission scopes granted per incident run. A tool whose scope isn't granted is refused before it runs. */
public enum Scope {
    READ, LOGS, METRICS, RESTART, ROLLBACK;

    public static Set<Scope> parse(String csv) {
        EnumSet<Scope> out = EnumSet.noneOf(Scope.class);
        if (csv != null) {
            for (String s : csv.split(",")) {
                if (!s.isBlank()) {
                    out.add(valueOf(s.trim().toUpperCase(Locale.ROOT)));
                }
            }
        }
        return out;
    }

    public static String format(Set<Scope> scopes) {
        return String.join(",", scopes.stream().map(Enum::name).sorted().toList());
    }
}
