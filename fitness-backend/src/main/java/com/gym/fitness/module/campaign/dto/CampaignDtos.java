package com.gym.fitness.module.campaign.dto;

import java.time.LocalDateTime;
import java.util.List;

public final class CampaignDtos {

    private CampaignDtos() {
    }

    /** 人群规则：与画像筛选同一套条件。 */
    public record AudienceRule(String stage,
                               Integer minScore,
                               Integer minRisk,
                               Integer inactiveDays,
                               String tag) {
    }

    public record CampaignRequest(String name,
                                  String type,
                                  LocalDateTime startAt,
                                  LocalDateTime endAt,
                                  AudienceRule audience,
                                  Long couponTemplateId,
                                  Long version) {
    }

    public record CampaignView(Long id,
                               String name,
                               String type,
                               String typeLabel,
                               String status,
                               String statusLabel,
                               LocalDateTime startAt,
                               LocalDateTime endAt,
                               AudienceRule audience,
                               Long couponTemplateId,
                               int audienceCount,
                               String audienceFingerprint,
                               long issuedCount,
                               long usedCount,
                               long unattributedIssued,
                               long revenueCents,
                               long version,
                               LocalDateTime createdAt) {
    }

    public record AudiencePreview(long matched,
                                  List<PreviewMember> sample,
                                  String explanation) {
    }

    public record PreviewMember(Long memberId,
                                String memberName,
                                String stage,
                                String stageLabel,
                                int compositeScore,
                                int churnRisk,
                                Integer daysSinceLastVisit,
                                long netPaidCents,
                                List<String> tags) {
    }

    public record IssueResult(long issued,
                              long skipped,
                              String message) {
    }

    /** 发放名单的一行：谁领了、券现在什么状态、什么时候用的。 */
    public record IssueRow(Long memberId,
                           String memberName,
                           String memberNo,
                           String couponStatus,
                           String couponStatusLabel,
                           LocalDateTime issuedAt,
                           LocalDateTime usedAt) {
    }
}
