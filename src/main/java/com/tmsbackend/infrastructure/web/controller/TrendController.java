package com.tmsbackend.infrastructure.web.controller;

import com.tmsbackend.application.usecase.GetDataLogUseCase;
import com.tmsbackend.application.usecase.GetTrendUseCase;
import com.tmsbackend.domain.model.TrendMetric;
import com.tmsbackend.infrastructure.web.CurrentUserResolver;
import com.tmsbackend.infrastructure.web.PermissionGuard;
import com.tmsbackend.infrastructure.web.dto.DataLogDto;
import com.tmsbackend.infrastructure.web.dto.TrendDto;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// Trend screen - charts of stored readings for one device over a start/end
// range. Gated on its own "Trend" permission menu (V7__trend_permission.sql),
// same pattern as Data Log. Device type is looked up server-side, so one
// endpoint serves IRTCC and 2243 devices.
@RestController
@RequestMapping("/tms/api/trends")
public class TrendController {
    private static final String MENU = "Trend";

    private final GetTrendUseCase getTrendUseCase;
    private final GetDataLogUseCase getDataLogUseCase;
    private final CurrentUserResolver currentUserResolver;
    private final PermissionGuard permissionGuard;

    public TrendController(
            GetTrendUseCase getTrendUseCase,
            GetDataLogUseCase getDataLogUseCase,
            CurrentUserResolver currentUserResolver,
            PermissionGuard permissionGuard) {
        this.getTrendUseCase = getTrendUseCase;
        this.getDataLogUseCase = getDataLogUseCase;
        this.currentUserResolver = currentUserResolver;
        this.permissionGuard = permissionGuard;
    }

    // Same transformer -> device list as Data Log's /topology, but gated on
    // "Trend" so a Trend-only role doesn't also need Data Log access.
    @GetMapping("/topology")
    public List<DataLogDto.TopologyDto> topology() {
        permissionGuard.requireRead(currentUserResolver.requireUserId(), MENU);
        return getDataLogUseCase.listTopology().stream().map(DataLogDto.TopologyDto::from).toList();
    }

    // metrics is a comma-separated list, e.g. ?metrics=OTI_TEMPERATURE,TAP_POSITION
    @GetMapping("/{deviceId}")
    public TrendDto trend(
            @PathVariable String deviceId,
            @RequestParam Instant from,
            @RequestParam Instant to,
            @RequestParam List<TrendMetric> metrics) {
        permissionGuard.requireRead(currentUserResolver.requireUserId(), MENU);
        Set<TrendMetric> selected = metrics.isEmpty() ? EnumSet.noneOf(TrendMetric.class) : EnumSet.copyOf(metrics);
        return TrendDto.from(getTrendUseCase.getTrend(deviceId, from, to, selected));
    }
}
