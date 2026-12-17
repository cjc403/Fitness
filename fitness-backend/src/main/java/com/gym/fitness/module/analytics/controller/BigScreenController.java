package com.gym.fitness.module.analytics.controller;

import com.gym.fitness.common.response.Result;
import com.gym.fitness.module.analytics.dto.BigScreenDtos.BigScreenView;
import com.gym.fitness.module.analytics.service.BigScreenService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据大屏：一个接口把整屏需要的数字一次性给齐。
 *
 * <p>超管可传 venueId 看指定门店，不传=全部门店；店长无论传什么都只看本店
 * （范围在 Service 里强制，和经营分析同一套口径）。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/analytics/bigscreen")
@RequiredArgsConstructor
public class BigScreenController {

    private final BigScreenService service;

    @GetMapping
    @PreAuthorize("hasAuthority('DASHBOARD_READ')")
    public Result<BigScreenView> overview(@RequestParam(required = false) Long venueId) {
        return Result.success(service.overview(venueId));
    }
}
