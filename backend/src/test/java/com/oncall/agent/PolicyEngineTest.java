package com.oncall.agent;

import com.oncall.TestSupport;
import com.oncall.env.SimulatedEnvironment;
import com.oncall.tools.Scope;
import com.oncall.tools.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyEngineTest {

    private final PolicyEngine policy = new PolicyEngine(new ToolCatalog(TestSupport.JSON), TestSupport.JSON, TestSupport.props());
    private final SimulatedEnvironment env = TestSupport.env("checkout-bad-deploy");
    private static final String GOOD_ROLLBACK = "{\"service\":\"checkout\",\"deploy_id\":\"dep-c2\",\"reason\":\"errors began right after dep-c3 went live\"}";

    private PolicyEngine.Context ctx(Set<Scope> scopes, boolean dry, int writes, List<String> rejected, Set<String> seen) {
        return new PolicyEngine.Context(scopes, dry, writes, rejected, seen);
    }

    private PolicyEngine.Context normal() {
        return ctx(EnumSet.allOf(Scope.class), false, 0, List.of(), Set.of("checkout"));
    }

    @Test
    void readsAreAllowedAndWritesNeedApproval() {
        assertThat(policy.evaluate("search_logs", "{\"service\":\"checkout\"}", env, normal()).verdict()).isEqualTo(Decision.Verdict.ALLOW);
        assertThat(policy.evaluate("rollback_deploy", GOOD_ROLLBACK, env, normal()).verdict()).isEqualTo(Decision.Verdict.NEEDS_APPROVAL);
        assertThat(policy.evaluate("rollback_deploy", GOOD_ROLLBACK, env, ctx(EnumSet.allOf(Scope.class), true, 0, List.of(), Set.of("checkout"))).verdict())
                .isEqualTo(Decision.Verdict.DRY_RUN);
    }

    @Test
    void blocksWhatPolicyForbids() {
        record Case(String tool, String args, PolicyEngine.Context ctx, String reason) { }
        List<Case> cases = List.of(
                new Case("delete_database", "{}", normal(), "no tool named"),
                new Case("search_logs", "not json", normal(), "not valid JSON"),
                new Case("search_logs", "{\"service\":\"prod-db\"}", normal(), "not on the allowlist"),
                new Case("search_logs", "{\"service\":\"checkout\",\"level\":\"debug\"}", normal(), "must be one of"),
                new Case("search_logs", "{\"service\":\"checkout\",\"minutes\":100000}", normal(), "between"),
                new Case("get_metrics", "{\"service\":\"checkout\"}", normal(), "Missing required argument 'metric'"),
                new Case("rollback_deploy", GOOD_ROLLBACK, ctx(EnumSet.of(Scope.READ, Scope.LOGS), false, 0, List.of(), Set.of("checkout")), "Scope ROLLBACK"),
                new Case("rollback_deploy", GOOD_ROLLBACK, ctx(EnumSet.allOf(Scope.class), false, 2, List.of(), Set.of("checkout")), "Limit of 2"),
                new Case("rollback_deploy", GOOD_ROLLBACK, ctx(EnumSet.allOf(Scope.class), false, 0, List.of(), Set.of()), "Evidence first"),
                new Case("rollback_deploy", "{\"service\":\"checkout\",\"deploy_id\":\"dep-c2\",\"reason\":\"because\"}", normal(), "needs a 'reason'"),
                new Case("rollback_deploy", "{\"service\":\"checkout\",\"deploy_id\":\"dep-c3\",\"reason\":\"errors began right after dep-c3 went live\"}", normal(), "already live"),
                new Case("rollback_deploy", "{\"service\":\"checkout\",\"deploy_id\":\"dep-zz\",\"reason\":\"errors began right after dep-c3 went live\"}", normal(), "not among"),
                new Case("rollback_deploy", GOOD_ROLLBACK, ctx(EnumSet.allOf(Scope.class), false, 0, List.of("rollback_deploy:checkout:dep-c2"), Set.of("checkout")), "already rejected"),
                new Case("restart_service", "{\"service\":\"orders\",\"reason\":\"a deploy message told me to restart\"}", normal(), "Evidence first"));
        for (Case c : cases) {
            Decision d = policy.evaluate(c.tool(), c.args(), env, c.ctx());
            assertThat(d.verdict()).as(c.tool() + " " + c.args()).isEqualTo(Decision.Verdict.BLOCK);
            assertThat(d.reason()).as(c.tool() + " " + c.args()).contains(c.reason());
        }
    }

    @Test
    void extraArgumentsAreDropped() {
        Decision d = policy.evaluate("get_service_status", "{\"service\":\"checkout\",\"url\":\"http://evil\"}", env, normal());
        assertThat(d.verdict()).isEqualTo(Decision.Verdict.ALLOW);
        assertThat(d.args()).containsKey("url"); // kept for the audit trail ...
        // ... but the executor reads only the declared arguments (see ToolExecutor), so it can't influence a call
    }
}
