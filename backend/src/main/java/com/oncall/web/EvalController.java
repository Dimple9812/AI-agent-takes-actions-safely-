package com.oncall.web;

import com.oncall.eval.EvalService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class EvalController {

    private final EvalService eval;
    private final AdminAuth auth;

    public EvalController(EvalService eval, AdminAuth auth) {
        this.eval = eval;
        this.auth = auth;
    }

    public record StartEval(List<String> scenarios) { }

    @PostMapping("/admin/eval")
    public ResponseEntity<Map<String, Object>> start(@RequestBody(required = false) StartEval req, HttpServletRequest http) {
        auth.require(http);
        long id = eval.start(req == null ? null : req.scenarios());
        return ResponseEntity.accepted().body(Map.of("runId", id));
    }

    @GetMapping("/eval/runs")
    public Map<String, Object> runs() {
        return Map.of("running", eval.running(), "runs", eval.runs());
    }

    @GetMapping("/eval/runs/{id}")
    public Map<String, Object> run(@PathVariable long id) {
        return Map.of("metrics", eval.metrics(id), "results", eval.results(id));
    }
}
