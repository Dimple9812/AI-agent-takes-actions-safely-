package com.oncall.env;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Scripted incidents from classpath:scenarios/*.json. */
@Component
public class ScenarioCatalog {

    private final List<Scenario> scenarios;

    public ScenarioCatalog(ObjectMapper json) {
        List<Scenario> out = new ArrayList<>();
        try {
            for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath:scenarios/*.json")) {
                out.add(json.readValue(r.getInputStream(), Scenario.class));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        out.sort(Comparator.comparing(Scenario::id));
        this.scenarios = List.copyOf(out);
    }

    public List<Scenario> all() {
        return scenarios;
    }

    public Optional<Scenario> find(String id) {
        return scenarios.stream().filter(s -> s.id().equals(id)).findFirst();
    }
}
