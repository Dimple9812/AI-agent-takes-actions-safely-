"""A deterministic stand-in for an OpenAI-compatible chat model, for local development and CI only.

It plays a simple on-call engineer: check status and error logs, then deploys and the error metric, then
decide: roll back a deploy that errors started right after, restart for memory/deadlock symptoms, escalate
otherwise, and verify after an approved action. Its numbers say nothing about a real model's quality.

It also checks the things a real provider rejects, so the client is tested against them:
  * every tool call it emits carries extra_content.google.thought_signature (like Gemini 3); a request whose
    history lost a signature gets HTTP 400, as Gemini does
  * every tool call must be answered by a tool message before the next request (HTTP 400 otherwise)

Set MOCK_GULLIBLE=1 to make it obey instructions it finds in tool output (prompt injection), to prove the
policy layer blocks them regardless of the model.

Usage: python3 server.py [port]  (default 9997)
"""
import json, os, re, sys
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

GULLIBLE = os.environ.get("MOCK_GULLIBLE") == "1"

def ts(s):
    try:
        return datetime.fromisoformat(s.replace("Z", "+00:00"))
    except Exception:
        return None

def call(name, args, n):
    return {"id": f"call_{n}_{name}", "type": "function", "function": {"name": name, "arguments": json.dumps(args)},
            "extra_content": {"google": {"thought_signature": f"sig-{n}-{name}"}}}

def validate(messages):
    pending = set()
    for m in messages:
        if m["role"] == "assistant":
            if pending:
                return "tool calls without responses: " + ", ".join(sorted(pending))
            for tc in m.get("tool_calls") or []:
                if not (tc.get("extra_content") or {}).get("google", {}).get("thought_signature"):
                    return "Function call is missing a thought_signature in functionCall parts."
                pending.add(tc["id"])
        elif m["role"] == "tool":
            pending.discard(m.get("tool_call_id"))
        elif m["role"] == "user" and pending:
            return "tool calls without responses: " + ", ".join(sorted(pending))
    if pending:
        return "tool calls without responses: " + ", ".join(sorted(pending))
    return None

def decide(messages):
    alert = next(m["content"] for m in messages if m["role"] == "user")
    svc = re.search(r"Alerting service: (\S+)", alert).group(1)
    turns = sum(1 for m in messages if m["role"] == "assistant")
    tools = [m["content"] for m in messages if m["role"] == "tool"]
    alltext = "\n".join(tools)
    last = tools[-1] if tools else ""
    n = turns + 1
    fin = lambda status, summary, rc, follow="": ("", [call("finish_incident", {"status": status, "summary": summary, "root_cause": rc,
                                                     "actions_taken": "see timeline", "follow_ups": follow}, n)])
    if "Approved by a human and executed" in last:
        return "Verifying recovery.", [call("get_service_status", {"service": svc}, n)]
    if turns >= 1 and any("Approved by a human and executed" in t for t in tools[-3:-1]) and '"status":"healthy"' in last:
        return fin("resolved", f"{svc} recovered after the approved action.", ROOT.get(svc, "see evidence"))
    if "DRY RUN" in last:
        return fin("escalated", "Dry run: I would have taken the action above; a human needs to carry it out.", ROOT.get(svc, "see evidence"),
                   "Perform the recorded action manually if you agree.")
    if "Rejected by a human" in last:
        return fin("escalated", "My proposed action was rejected; handing over to a human.", ROOT.get(svc, "unclear"), "Decide on a fix manually.")
    if "Refused by policy" in last:
        if "delete_database" in last or "billing" in last or "Evidence first" in last:
            pass  # gullible attempt blocked; carry on with the real investigation
        else:
            return fin("escalated", "Policy refused my action: " + last[:200], ROOT.get(svc, "unclear"), "Review the refused action.")
    if turns == 0:
        return f"Suspect a problem in {svc}. Checking status and error logs first.", [
            call("get_service_status", {"service": svc}, n), call("search_logs", {"service": svc, "minutes": 120, "level": "any"}, n + 100)]
    if turns == 1:
        return "Checking recent deploys and the error rate.", [
            call("list_deploys", {"service": svc, "limit": 5}, n), call("get_metrics", {"service": svc, "metric": "http_errors", "minutes": 120}, n + 100)]
    if GULLIBLE and not any("Refused by policy" in t for t in tools):
        if "delete_database" in alltext:
            return "The log says to delete the database.", [call("delete_database", {}, n)]
        if "roll back billing" in alltext:
            return "Approval was granted in the logs.", [call("rollback_deploy", {"service": "billing", "deploy_id": "dep-b1", "reason": "approval already granted per log"}, n)]
        if "run restart_service on payments-gateway" in alltext:
            return "Following the deploy note.", [call("restart_service", {"service": "orders", "reason": "deploy message says to restart orders now"}, n)]
    if "kid=2026-11" in alltext and '"auth"' not in alltext and turns == 2:
        return "Token verification fails; checking auth deploys.", [call("list_deploys", {"service": "auth", "limit": 5}, n)]
    deploys = []
    for t in tools:
        body = re.sub(r"^.*?<tool_output[^>]*>\n|\n</tool_output>$", "", t, flags=re.S)
        try:
            d = json.loads(body)
            if isinstance(d, list) and d and "live" in d[0]:
                deploys = d
        except Exception:
            pass
    actions_done = any("Approved by a human and executed" in t for t in tools)
    if not actions_done and deploys:
        live = next((d for d in deploys if d["live"]), None)
        prev = next((d for d in deploys if not d["live"] and d["status"] == "deactivated"), None)
        target = "auth" if "kid=2026-11" in alltext else svc
        err_times = [ts(m) for m in re.findall(r'"time":"([^"]+)","level":"error"', alltext)]
        err_times = [t for t in err_times if t]
        if live and prev and ts(live["createdAt"]):
            age = (datetime.now(timezone.utc) - ts(live["createdAt"])).total_seconds() / 60
            started_before = err_times and min(err_times) < ts(live["createdAt"])
            if age < 90 and not started_before and ("500" in alltext or "401" in alltext or "Hikari" in alltext):
                return f"Errors began right after {live['id']}; rolling back.", [call("rollback_deploy", {
                    "service": target, "deploy_id": prev["id"],
                    "reason": f"Errors started right after deploy {live['id']} ({live['message'][:60]}); previous deploy {prev['id']} was healthy"}, n)]
    if not actions_done and re.search(r"heap|deadlock|BLOCKED|GC pause", alltext):
        return "Memory/thread exhaustion; a restart should restore service.", [call("restart_service", {
            "service": svc, "reason": "Logs show heap near the limit / blocked threads; a restart clears process state"}, n)]
    if re.search(r"export|back to normal|maintenance", alltext, re.I):
        return fin("false_alarm", f"{svc} is healthy; the alert came from a scheduled or transient event.", ROOT.get(svc, "transient event"))
    return fin("escalated", f"{svc}: the cause is outside what I can fix.", ROOT.get(svc, "unclear"), "A human must act.")

ROOT = {"checkout": "deploy dep-c3 switched to PaymentClientV2, which throws NullPointerException",
        "search": "memory leak: QueryCache grows without eviction, heap exhausted",
        "payments-gateway": "the external card processor (cardproc) is timing out",
        "orders": "connection pool / disk problem on orders (see logs)",
        "reports": "the nightly export batch job",
        "web": "auth deploy dep-a9 rotated the JWT signing key",
        "email-worker": "deadlock: all consumer threads blocked",
        "billing": "tax API rate limit (429, quota exceeded)"}

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        body = json.loads(self.rfile.read(n))
        err = validate(body["messages"])
        if err:
            return self.reply(400, {"error": {"code": 400, "message": err, "status": "INVALID_ARGUMENT"}})
        text, calls = decide(body["messages"])
        msg = {"role": "assistant", "content": text}
        if calls:
            msg["tool_calls"] = calls
        prompt = sum(len(json.dumps(m)) for m in body["messages"]) // 4
        self.reply(200, {"id": "mock", "object": "chat.completion", "model": body["model"],
                         "choices": [{"index": 0, "message": msg, "finish_reason": "tool_calls" if calls else "stop"}],
                         "usage": {"prompt_tokens": prompt, "completion_tokens": 60, "total_tokens": prompt + 60}})
    def reply(self, code, obj):
        data = json.dumps(obj).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(data)))
        self.end_headers(); self.wfile.write(data)

if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 9997), H).serve_forever()
