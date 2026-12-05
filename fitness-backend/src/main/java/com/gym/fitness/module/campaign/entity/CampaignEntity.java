package com.gym.fitness.module.campaign.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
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

    /** 最近一次人工确认的完整会员 ID 列表（JSON 数组），发放时必须与当前人群完全一致。 */
    @Column(name = "audience_snapshot", columnDefinition = "text")
    private String audienceSnapshot;

    /** 名单快照的 SHA-256，前端/日志只比对短指纹，不展示完整名单。 */
    @Column(name = "audience_fingerprint", length = 64)
    private String audienceFingerprint;

    /** 乐观锁：草稿编辑与并发确认不能互相覆盖。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_by")
    private Long createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
