package com.oncall.web;

import com.oncall.env.EnvironmentFactory;
import com.oncall.env.OpsEnvironment;
import com.oncall.incident.IncidentService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Investigations of the real Render services: admin token only. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final AdminAuth auth;
    private final IncidentService service;
    private final EnvironmentFactory envs;

    public AdminController(AdminAuth auth, IncidentService service, EnvironmentFactory envs) {
        this.auth = auth;
        this.service = service;
        this.envs = envs;
    }

    @GetMapping("/render/services")
    public List<OpsEnvironment.ServiceInfo> services(HttpServletRequest http) {
        auth.require(http);
        return envs.render().services();
    }

    public record RealIncident(String service, String alert, Boolean dryRun, List<String> scopes) { }

    @PostMapping("/incidents")
    public ResponseEntity<Map<String, Object>> start(@RequestBody RealIncident req, HttpServletRequest http) {
        auth.require(http);
        IncidentService.Started s = service.startReal(req.service(), req.alert(),
                req.dryRun() == null || req.dryRun(), // real incidents default to dry run
                IncidentController.scopes(req.scopes()));
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", s.publicId()));
    }
}
