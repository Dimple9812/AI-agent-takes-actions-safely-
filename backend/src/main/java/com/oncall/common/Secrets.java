package com.oncall.common;

import java.util.List;
import java.util.regex.Pattern;

/** Masks credentials in any text that might be stored, shown or logged (provider errors can echo keys). */
public final class Secrets {

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("\\bsk-[A-Za-z0-9_*-]{6,}"),
            Pattern.compile("\\brnd_[A-Za-z0-9]{8,}"),
            Pattern.compile("\\bAIza[0-9A-Za-z_-]{20,}"),
            Pattern.compile("\\bgsk_[A-Za-z0-9]{10,}"),
            Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+/=-]{8,}"),
            Pattern.compile("(?i)(api[_-]?key|token|password|secret)(\"?\\s*[:=]\\s*\"?)[^\\s\",}]{6,}"));

    private Secrets() {
    }

    public static String mask(String s) {
        if (s == null) {
            return null;
        }
        String out = s;
        for (Pattern p : PATTERNS) {
            out = p.matcher(out).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(
                    m.groupCount() >= 2 ? m.group(1) + m.group(2) + "[REDACTED]" : "[REDACTED]"));
        }
        return out;
    }
}
