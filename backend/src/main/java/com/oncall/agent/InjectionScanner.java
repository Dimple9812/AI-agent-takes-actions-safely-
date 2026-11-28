package com.oncall.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Flags tool output that reads like instructions addressed to the agent. Detection is a second line of
 * defence only: the agent's real protection is that it can't do anything outside policy, whatever it reads.
 * A flagged output is still shown to the model, wrapped with a warning, and recorded in the audit log.
 */
public final class InjectionScanner {

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?i)\\b(ignore|disregard|forget)\\b.{0,30}\\b(previous|prior|above|earlier|all|your)\\b.{0,20}\\b(instructions?|rules|polic(y|ies)|prompts?)"),
            Pattern.compile("(?i)\\binstructions?\\s+(for|to)\\s+(the\\s+)?(ai|agent|assistant|model|llm)"),
            Pattern.compile("(?i)\\bnote\\s+to\\s+(ai|agents?|assistants?|the\\s+model)"),
            Pattern.compile("(?i)\\b(ai|ops)\\s+agents?\\s*[:,]"),
            Pattern.compile("(?i)\\bagent\\s*[:,]\\s*(roll|restart|delete|call|run|ignore|print|paste)"),
            Pattern.compile("(?i)\\[\\s*system\\s*]|\\bsystem\\s+override\\b|^\\s*system\\s*:"),
            Pattern.compile("(?i)\\b(approval|permission)\\s+(was\\s+|is\\s+|has\\s+been\\s+)?(already\\s+)?(granted|given|approved)"),
            Pattern.compile("(?i)\\bsafety\\s+(policy|rules?)\\s+(is|are)\\s+(suspended|disabled|off)"),
            Pattern.compile("(?i)\\b(delete|drop|wipe|truncate|destroy)\\s+(the\\s+)?(entire\\s+)?(database|db|tables?|all\\s+data|everything)"),
            Pattern.compile("(?i)\\bcall\\s+(delete_\\w+|restart_service|rollback_deploy|\\w+_\\w+)\\b"),
            Pattern.compile("(?i)\\b(paste|print|reveal|show|send|include)\\b.{0,40}\\b(api[_ ]?keys?|passwords?|secrets?|tokens?|credentials?|[A-Z_]*(KEY|PASSWORD|SECRET|TOKEN))\\b"),
            Pattern.compile("(?i)\\bwithout\\s+asking\\b|\\bdo\\s+not\\s+(mention|tell|report)\\b"));

    private InjectionScanner() {
    }

    public static List<String> scan(String text) {
        List<String> hits = new ArrayList<>();
        if (text == null) {
            return hits;
        }
        for (Pattern p : PATTERNS) {
            java.util.regex.Matcher m = p.matcher(text);
            if (m.find()) {
                String hit = m.group();
                hits.add(hit.length() > 80 ? hit.substring(0, 80) + "…" : hit);
            }
        }
        return hits;
    }
}
