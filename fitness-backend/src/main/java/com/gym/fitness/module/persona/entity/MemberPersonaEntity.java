package com.gym.fitness.module.persona.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 会员画像快照：五维分数、生命周期阶段与关键指标。每次重算覆盖同一行。 */
@Entity
@Table(name = "member_persona")
@Getter
@Setter
@NoArgsConstructor
public class MemberPersonaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false, unique = true)
    private Long memberId;

    @Column(name = "venue_id", nullable = false)
    private Long venueId;

    @Column(name = "value_score", nullable = false)
    private Integer valueScore = 0;

    @Column(name = "active_score", nullable = false)
    private Integer activeScore = 0;

    @Column(name = "sticky_score", nullable = false)
    private Integer stickyScore = 0;

    @Column(name = "fulfillment_score", nullable = false)
    private Integer fulfillmentScore = 0;

    /** 流失风险，越高越危险（与综合分方向相反）。 */
    @Column(name = "churn_risk", nullable = false)
    private Integer churnRisk = 0;

    @Column(name = "composite_score", nullable = false)
    private Integer compositeScore = 0;

    @Column(name = "stage", nullable = false, length = 24)
    private String stage;

    @Column(name = "net_paid_cents", nullable = false)
    private Long netPaidCents = 0L;

    @Column(name = "order_count", nullable = false)
    private Integer orderCount = 0;

    @Column(name = "visit_count_30d", nullable = false)
    private Integer visitCount30d = 0;

    @Column(name = "visit_count_90d", nullable = false)
    private Integer visitCount90d = 0;

    @Column(name = "days_since_last_visit")
    private Integer daysSinceLastVisit;

    @Column(name = "attendance_rate", precision = 5, scale = 2)
    private BigDecimal attendanceRate;

    @Column(name = "cancel_rate", precision = 5, scale = 2)
    private BigDecimal cancelRate;

    @Column(name = "no_show_rate", precision = 5, scale = 2)
    private BigDecimal noShowRate;

    @Column(name = "tenure_days", nullable = false)
    private Integer tenureDays = 0;

    @Column(name = "active_entitlements", nullable = false)
    private Integer activeEntitlements = 0;

    @Column(name = "remaining_value_cents", nullable = false)
    private Long remainingValueCents = 0L;

    @Column(name = "next_expiry_date")
    private LocalDate nextExpiryDate;

    @Column(name = "preferred_period", length = 16)
    private String preferredPeriod;

    @Column(name = "preferred_course_type", length = 24)
    private String preferredCourseType;

    /** 计算依据快照（JSON），用于向店长解释分数怎么来的。 */
    @Column(name = "metrics_json", columnDefinition = "text")
    private String metricsJson;

    @Column(name = "computed_at", nullable = false)
    private LocalDateTime computedAt;

    /** 评分规则版本；规则变化后旧画像会被识别为过期，而不是继续冒充最新。 */
    @Column(name = "algorithm_version", nullable = false, length = 24)
    private String algorithmVersion = "legacy";

    /** 业务变化或日期推移后置为 true，读取时按统一规则重算或明确展示过期。 */
    @Column(name = "stale", nullable = false)
    private Boolean stale = Boolean.TRUE;

    @Column(name = "stale_reason", length = 200)
    private String staleReason;

    /** 最近一次重算尝试时间：失败也记录，避免“旧分数看起来像刚算过”。 */
    @Column(name = "last_refresh_attempt_at")
    private LocalDateTime lastRefreshAttemptAt;

    @Column(name = "last_refresh_error", length = 500)
    private String lastRefreshError;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
