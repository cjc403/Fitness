package com.gym.fitness.module.persona.controller;

import com.gym.fitness.common.response.Result;
import com.gym.fitness.common.util.SecurityUtil;
import com.gym.fitness.module.persona.dto.PersonaDtos.*;
import com.gym.fitness.module.persona.service.PersonaService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** 会员画像：详情、人群筛选、分布概览、重算。 */
@RestController
@RequestMapping("/api/v1/persona")
@RequiredArgsConstructor
public class PersonaController {

    private final PersonaService service;

    /** 超管看全部门店（null），其他角色只看本店。 */
    private Long scopedVenue() {
        return SecurityUtil.isSuperAdmin() ? null : SecurityUtil.getCurrentOrganizationId();
    }

    @GetMapping("/{memberId}")
    @PreAuthorize("hasAuthority('MEMBER_READ')")
    public Result<PersonaView> detail(@PathVariable Long memberId) {
        return Result.success(service.detail(memberId, scopedVenue()));
    }

    /** 人群筛选：阶段 / 最低分 / 风险下限 / 未到店天数 / 标签。活动的人群选择复用这里。 */
    @GetMapping("/members")
    @PreAuthorize("hasAuthority('MEMBER_READ')")
    public Result<Page<PersonaCard>> members(@RequestParam(required = false) String stage,
                                             @RequestParam(required = false) Integer minScore,
                                             @RequestParam(required = false) Integer minRisk,
                                             @RequestParam(required = false) Integer inactiveDays,
                                             @RequestParam(required = false) String tag,
                                             @RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        var pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)),
                Sort.by(Sort.Direction.DESC, "compositeScore"));
        return Result.success(service.search(scopedVenue(), stage, minScore, minRisk, inactiveDays, tag, pageable));
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('MEMBER_READ')")
    public Result<Overview> overview() {
        return Result.success(service.overview(scopedVenue()));
    }

    @PostMapping("/{memberId}/refresh")
    @PreAuthorize("hasAuthority('MEMBER_WRITE')")
    public Result<PersonaView> refresh(@PathVariable Long memberId) {
        // 先校验归属再重算：否则任何人都能按编号触发他店会员的重算
        service.detail(memberId, scopedVenue());
        service.recompute(memberId);
        return Result.success(service.detail(memberId, scopedVenue()));
    }

    /** 全量重建：超管可传 venueId，店长只能重建本店。 */
    @PostMapping("/rebuild")
    @PreAuthorize("hasAuthority('MEMBER_WRITE')")
    public Result<RebuildResult> rebuild() {
        return Result.success(service.rebuild(scopedVenue()));
    }
}
