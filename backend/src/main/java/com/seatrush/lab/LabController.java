package com.seatrush.lab;

import com.seatrush.common.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Under /api/admin, so SecurityConfig requires the ADMIN role. */
@RestController
@RequestMapping("/api/admin/lab")
@RequiredArgsConstructor
class LabController {
    record State(boolean enabled, LabService.Limits limits, List<LabService.Run> runs) {}

    private final LabService lab;

    @GetMapping
    State state() {
        return new State(lab.enabled(), lab.limits(), lab.runs());
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, UUID> start(@Valid @RequestBody LabConfig config) {
        return Map.of("id", lab.start(CurrentUser.id(), config));
    }

    /** Live measurements: ask again with the number of samples already received. */
    @GetMapping("/runs/{id}")
    LabService.Detail run(@PathVariable UUID id, @RequestParam(defaultValue = "0") int received) {
        return lab.run(id, Math.max(0, received) - 1);
    }

    @PostMapping("/runs/{id}/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void stop(@PathVariable UUID id) {
        lab.stop(id);
    }
}
