package com.gym.fitness.module.persona.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class PersonaDtos {

    private PersonaDtos() {
    }

    public record TagView(String code, String type, String label) {
    }

    /** 单个维度的分数与"为什么"。 */
    public record ReasonGroup(String dimension, String title, int score, List<String> reasons) {
    }

    public record PersonaView(Long memberId,
                              String memberNo,
                              String memberName,
                              String stage,
                              String stageLabel,
                              int compositeScore,
                              int valueScore,
                              int activeScore,
                              int stickyScore,
                              int fulfillmentScore,
                              int churnRisk,
                              long netPaidCents,
                              int orderCount,
                              int visitCount30d,
                              int visitCount90d,
                              Integer daysSinceLastVisit,
                              BigDecimal attendanceRate,
                              BigDecimal cancelRate,
                              BigDecimal noShowRate,
                              int tenureDays,
                              int activeEntitlements,
                              long remainingValueCents,
                              LocalDate nextExpiryDate,
                              String preferredCourseType,
                              List<TagView> tags,
                              List<ReasonGroup> reasons,
                              List<String> suggestions,
                              LocalDateTime computedAt,
                              String algorithmVersion,
                              boolean fresh,
                              String staleReason,
                              LocalDateTime lastRefreshAttemptAt,
                              String lastRefreshError) {
    }

    /** 列表与人群筛选用的精简卡片。 */
    public record PersonaCard(Long memberId,
                              String memberNo,
                              String memberName,
                              String gender,
                              String stage,
                              String stageLabel,
                              int compositeScore,
                              int churnRisk,
                              Integer daysSinceLastVisit,
                              long netPaidCents,
                              List<TagView> tags,
                              boolean fresh,
                              LocalDateTime computedAt,
                              String staleReason,
                              LocalDateTime lastRefreshAttemptAt,
                              String lastRefreshError) {
    }

    public record StageBucket(String stage, String label, long count) {
    }

    public record TagBucket(String code, String label, long count) {
    }

    public record Overview(long total,
                           List<StageBucket> stages,
                           List<TagBucket> topTags,
                           long atRisk,
                           long highValueSilent,
                           long averageScore,
                           long staleCount) {
    }

    public record RebuildResult(int processed, int skipped) {
    }
}
