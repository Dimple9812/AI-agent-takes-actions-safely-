package com.oncall.agent;

import com.oncall.tools.ToolDef;

import java.util.Map;

/** The policy engine's verdict on one tool call, decided before anything runs. */
public record Decision(Verdict verdict, ToolDef tool, Map<String, String> args, String reason) {

    public enum Verdict { ALLOW, DRY_RUN, NEEDS_APPROVAL, BLOCK }

    public static Decision block(ToolDef tool, Map<String, String> args, String reason) {
        return new Decision(Verdict.BLOCK, tool, args, reason);
    }
}
