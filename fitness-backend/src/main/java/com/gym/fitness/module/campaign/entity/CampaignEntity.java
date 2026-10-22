package com.gym.fitness.module.campaign.entity;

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

import java.time.LocalDateTime;

/** 营销活动：画像人群 + 券模板 + 复盘。 */
@Entity
@Table(name = "campaign")
@Getter
@Setter
@NoArgsConstructor
public class CampaignEntity {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_ENDED = "ENDED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "venue_id", nullable = false)
    private Long venueId;

    @Column(name = "name", nullable = false, length = 80)
    private String name;

    @Column(name = "type", nullable = false, length = 24)
    private String type;

    @Column(name = "start_at", nullable = false)
    private LocalDateTime startAt;

    @Column(name = "end_at", nullable = false)
    private LocalDateTime endAt;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    /** 人群规则 JSON：阶段 / 最低分 / 风险下限 / 未到店天数 / 标签。 */
    @Column(name = "audience_rule", columnDefinition = "text")
    private String audienceRule;

    @Column(name = "coupon_template_id")
    private Long couponTemplateId;

    @Column(name = "audience_count", nullable = false)
    private Integer audienceCount = 0;

    @Column(name = "created_by")
    private Long createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
