package com.gym.fitness.module.campaign.repository;

import com.gym.fitness.module.campaign.entity.CampaignIssueEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface CampaignIssueRepository extends JpaRepository<CampaignIssueEntity, Long> {

    List<CampaignIssueEntity> findByCampaignId(Long campaignId);

    long countByCampaignId(Long campaignId);

    boolean existsByCampaignIdAndMemberId(Long campaignId, Long memberId);

    @Query("select i.memberId from CampaignIssueEntity i where i.campaignId = :campaignId")
    List<Long> memberIdsOf(@Param("campaignId") Long campaignId);

    @Query("select count(c) from MemberCouponEntity c where c.couponTemplateId = :templateId"
            + " and c.memberId in :memberIds and c.status = 'USED'")
    long countUsed(@Param("templateId") Long templateId, @Param("memberIds") Collection<Long> memberIds);

    @Query("select coalesce(sum(o.paidAmount), 0) from MemberCouponEntity c, SalesOrderEntity o"
            + " where c.couponTemplateId = :templateId and c.memberId in :memberIds"
            + " and c.status = 'USED' and o.id = c.usedOrderId")
    java.math.BigDecimal revenueOf(@Param("templateId") Long templateId, @Param("memberIds") Collection<Long> memberIds);

    /** 发放名单的券状态：一条 [memberId, status, usedAt]，用于复盘"谁领了、谁用了"。 */
    @Query("select c.memberId, c.status, c.usedAt from MemberCouponEntity c"
            + " where c.couponTemplateId = :templateId and c.memberId in :memberIds")
    List<Object[]> couponStates(@Param("templateId") Long templateId, @Param("memberIds") Collection<Long> memberIds);
}
