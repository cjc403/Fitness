package com.gym.fitness.module.campaign.controller;

import com.gym.fitness.common.response.Result;
import com.gym.fitness.common.util.SecurityUtil;
import com.gym.fitness.module.campaign.dto.CampaignDtos.*;
import com.gym.fitness.module.campaign.service.CampaignService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 营销活动：画像选人 → 发放券 → 复盘。 */
@RestController
@RequestMapping("/api/v1/admin/campaigns")
@RequiredArgsConstructor
public class CampaignController {

    private final CampaignService service;

    private Long scopedVenue() {
        return SecurityUtil.isSuperAdmin() ? null : SecurityUtil.getCurrentOrganizationId();
    }

    @GetMapping
    @PreAuthorize("hasAuthority('COUPON_READ')")
    public Result<List<CampaignView>> list() {
        return Result.success(service.list(scopedVenue()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('COUPON_READ')")
    public Result<CampaignView> detail(@PathVariable Long id) {
        return Result.success(service.detail(id, scopedVenue()));
    }

    /** 发放名单：谁领了、谁用了。 */
    @GetMapping("/{id}/issues")
    @PreAuthorize("hasAuthority('COUPON_READ')")
    public Result<List<IssueRow>> issuedMembers(@PathVariable Long id) {
        return Result.success(service.issuedMembers(id, scopedVenue()));
    }

    /** 人群预览：发放前必看。 */
    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('COUPON_READ')")
    public Result<AudiencePreview> preview(@RequestBody AudienceRule rule) {
        return Result.success(service.preview(scopedVenue(), rule));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('COUPON_WRITE')")
    public Result<CampaignView> create(@RequestBody CampaignRequest request) {
        Long venueId = SecurityUtil.getCurrentOrganizationId();
        return Result.success(service.create(venueId, SecurityUtil.getCurrentUserId(), request));
    }

    @PostMapping("/{id}/activate")
    @PreAuthorize("hasAuthority('COUPON_WRITE')")
    public Result<CampaignView> activate(@PathVariable Long id) {
        return Result.success(service.activate(id, scopedVenue()));
    }

    @PostMapping("/{id}/issue")
    @PreAuthorize("hasAuthority('COUPON_WRITE')")
    public Result<IssueResult> issue(@PathVariable Long id) {
        return Result.success(service.issue(id, scopedVenue()));
    }

    @PostMapping("/{id}/end")
    @PreAuthorize("hasAuthority('COUPON_WRITE')")
    public Result<CampaignView> end(@PathVariable Long id) {
        return Result.success(service.end(id, scopedVenue()));
    }
}
