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

    /** 历史未归因记录：当时没有绑定具体会员券，复盘不能把它们算进本活动。 */
    long countByCampaignIdAndMemberCouponIdIsNull(Long campaignId);

    boolean existsByCampaignIdAndMemberId(Long campaignId, Long memberId);

    @Query("select i.memberId from CampaignIssueEntity i where i.campaignId = :campaignId")
    List<Long> memberIdsOf(@Param("campaignId") Long campaignId);

    /** 只统计本活动实际绑定并已核销的券，不再按“模板 + 会员”反查。 */
    @Query("select count(c) from MemberCouponEntity c"
            + " where c.status = 'USED' and c.id in ("
            + "   select i.memberCouponId from CampaignIssueEntity i"
            + "   where i.campaignId = :campaignId and i.memberCouponId is not null)")
    long countUsed(@Param("campaignId") Long campaignId);

    /** 本活动实际核销券对应的订单与实付，金额在服务层按整数分汇总。 */
    @Query("select c.usedOrderId, o.paidAmount from MemberCouponEntity c, SalesOrderEntity o"
            + " where c.status = 'USED' and c.usedOrderId is not null and o.id = c.usedOrderId"
            + " and c.id in (select i.memberCouponId from CampaignIssueEntity i"
            + "   where i.campaignId = :campaignId and i.memberCouponId is not null)")
    List<Object[]> usedOrderAmounts(@Param("campaignId") Long campaignId);

    /** 已登记支付的退款，按来源订单汇总；PENDING/APPROVED 尚未出账，不冲减。 */
    @Query("select e.sourceOrderId, coalesce(sum(r.amountCents), 0)"
            + " from RefundApplicationEntity r, MemberEntitlementEntity e"
            + " where e.id = r.entitlementId and r.status = 'PAID' and e.sourceOrderId in :orderIds"
            + " group by e.sourceOrderId")
    List<Object[]> completedRefundsByOrder(@Param("orderIds") Collection<Long> orderIds);
}
