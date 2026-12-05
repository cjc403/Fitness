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

import java.time.LocalDateTime;

/** 活动发放记录：(campaign_id, member_id) 唯一，保证重复点击不会重复发券。 */
@Entity
@Table(name = "campaign_issue")
@Getter
@Setter
@NoArgsConstructor
public class CampaignIssueEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "campaign_id", nullable = false)
    private Long campaignId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    /**
     * 本次实际发给该会员的券 ID。
     *
     * <p>历史数据可能为 NULL：当时只按“模板 + 会员”反查，无法排除普通渠道发的同模板券。
     * NULL 表示“历史未归因”，复盘不计入，也不猜测补齐。</p>
     */
    @Column(name = "member_coupon_id")
    private Long memberCouponId;

    /**
     * V29 实施前已有的关联候选，仅供审计。V28 唯一券回填与当时真实发券没有
     * 持久化来源证明可区分，因此全部旧关联保守移存，不参与精确归因或补齐。
     * 新发放只写 memberCouponId；该字段由一次性迁移维护。
     */
    @Column(name = "legacy_member_coupon_id", insertable = false, updatable = false)
    private Long legacyMemberCouponId;

    @CreationTimestamp
    @Column(name = "issued_at", nullable = false, updatable = false)
    private LocalDateTime issuedAt;
}
