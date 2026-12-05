package com.gym.fitness.config;

import com.gym.fitness.module.commercial.entity.*;
import com.gym.fitness.module.commercial.repository.*;
import com.gym.fitness.module.finance.dto.FinanceDtos.*;
import com.gym.fitness.module.finance.repository.*;
import com.gym.fitness.module.finance.service.*;
import com.gym.fitness.module.organization.repository.VenueRepository;
import com.gym.fitness.security.UserDetailsImpl;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Explicit simulated remaining-value baselines, never invented historical cash or lesson events. */
@Component
@Profile("demo")
@RequiredArgsConstructor
public class DemoEntitlementLedger {
    private final VenueRepository venues;
    private final MemberEntitlementRepository entitlements;
    private final SalesOrderRepository orders;
    private final MembershipProductRepository products;
    private final PaymentTransactionRepository payments;
    private final EntitlementOperationRepository operations;
    private final EntitlementFundingRepository funding;
    private final EntitlementValueEventRepository events;
    private final EntitlementValueAccountRepository accounts;
    private final EntitlementValueService values;
    private final EntityManager em;

    public record Result(int reconciled, int unchanged, List<Long> incomplete) { }

    @Transactional
    public Result reconcileVenue(Long venueId) {
        assertDemo(venueId);
        int done=0, unchanged=0;
        var incomplete=new ArrayList<Long>();
        for (var e:entitlements.findByVenueIdOrderByIdDesc(venueId)) {
            if (!funding.findByEntitlementIdOrderByOrderIdAsc(e.getId()).isEmpty()
                    || !events.findByEntitlementIdOrderByIdAsc(e.getId()).isEmpty()) { unchanged++; continue; }
            var o=orders.findById(e.getSourceOrderId()).orElse(null);
            var p=products.findById(e.getProductId()).orElse(null);
            if (o==null || p==null || !eligible(e,o,p)) { incomplete.add(e.getId()); continue; }
            establish(e,o,p); done++;
        }
        return new Result(done,unchanged,List.copyOf(incomplete));
    }

    @Transactional
    public void initialize(MemberEntitlementEntity e, SalesOrderEntity o, MembershipProductEntity p) {
        assertDemo(e.getVenueId());
        if (!eligible(e,o,p)) throw new IllegalArgumentException("演示权益缺少可核对的订单/期次依据");
        establish(e,o,p);
    }

    private void assertDemo(Long venueId) {
        if (venueId==null || !venues.findById(venueId).map(v->"DEMO-VENUE".equals(v.getCode())).orElse(false))
            throw new IllegalArgumentException("模拟账修整只允许 DEMO-VENUE");
    }

    private boolean eligible(MemberEntitlementEntity e, SalesOrderEntity o, MembershipProductEntity p) {
        var transactions = payments.findByOrderIdInOrderByOccurredAtDesc(List.of(o.getId()));
        return e.getEntitlementNo()!=null && e.getEntitlementNo().startsWith("DE")
                && o.getOrderNo()!=null && (o.getOrderNo().startsWith("DMO")||o.getOrderNo().startsWith("DMSH"))
                && Objects.equals(e.getSourceOrderId(),o.getId()) && Objects.equals(e.getProductId(),p.getId())
                && Objects.equals(o.getProductId(),p.getId()) && Objects.equals(e.getMemberId(),o.getMemberId())
                && Objects.equals(e.getVenueId(),o.getVenueId()) && Objects.equals(e.getVenueId(),p.getVenueId())
                && "PAID".equals(o.getStatus()) && o.getRefundedAmount().signum()==0
                && Set.of("ACTIVE","EXPIRED").contains(e.getStatus()) && e.getReservedUses()==0
                && e.getTransferredFromMemberId()==null
                && operations.findByEntitlementIdOrderByOperatedAtDesc(e.getId()).isEmpty()
                && !accounts.findByEntitlementId(e.getId()).map(a->a.getActiveRefundId()!=null).orElse(false)
                // A zero order summary or lost active pointer cannot erase prior refund evidence.
                && transactions.stream().noneMatch(t->"REFUND".equals(t.getTransactionType()))
                && ((Number)em.createQuery("select count(r) from RefundApplicationEntity r where r.entitlementId=:e")
                        .setParameter("e",e.getId()).getSingleResult()).longValue()==0
                && funding.findByEntitlementIdOrderByOrderIdAsc(e.getId()).isEmpty()
                && events.findByEntitlementIdOrderByIdAsc(e.getId()).isEmpty()
                && transactions.stream()
                    .filter(t->"SUCCESS".equals(t.getStatus()) && "PAYMENT".equals(t.getTransactionType()))
                    .mapToLong(t->Money.cents(t.getAmount())).sum()==Money.cents(o.getPaidAmount());
    }

    private String type(MembershipProductEntity p) {
        // The old demo seed used a generic type for these two explicitly named products.
        if ("MEMBERSHIP".equals(p.getProductType())) {
            if ("月卡会员".equals(p.getName()) && Integer.valueOf(30).equals(p.getValidityDays())) return "MONTH_CARD";
            if ("季卡会员".equals(p.getName()) && Integer.valueOf(90).equals(p.getValidityDays())) return "QUARTER_CARD";
        }
        return p.getProductType();
    }

    private void establish(MemberEntitlementEntity e, SalesOrderEntity o, MembershipProductEntity p) {
        String type=type(p);
        boolean counted=Set.of("VISIT_CARD","TIMES_CARD","PRIVATE_PACKAGE").contains(type);
        boolean term=Set.of("MONTH_CARD","MONTHLY_CARD","QUARTER_CARD","YEAR_CARD").contains(type);
        if (!counted && !term) throw new IllegalArgumentException("无法证明模拟权益商品类型");
        long paid=Money.cents(o.getPaidAmount()), unused;
        int units;
        LocalDate start=null, today=EntitlementValueService.today();
        if (counted) {
            int total=Optional.ofNullable(e.getTotalUses()).orElse(0);
            int remaining=Optional.ofNullable(e.getRemainingUses()).orElse(-1);
            if (total<1 || remaining<0 || remaining>total) throw new IllegalArgumentException("模拟课包期次不一致");
            units=remaining;
            unused=paid;
            for (int n=total;n>remaining;n--) unused-=Money.consume(unused,n);
        } else {
            long total=ChronoUnit.DAYS.between(e.getValidFrom(),e.getValidUntil())+1;
            if (total<1 || total>10000) throw new IllegalArgumentException("模拟期限卡有效期无效");
            start=today.isAfter(e.getValidFrom())?today:e.getValidFrom();
            units="ACTIVE".equals(e.getStatus())?(int)Math.max(0,ChronoUnit.DAYS.between(start,e.getValidUntil())+1):0;
            unused=units==0?0:paid-(paid/total)*(total-units);
            e.setRemainingUses(null); e.setTotalUses(0); entitlements.save(e);
        }
        var account=values.account(e);
        long oldBalance=account.getBalanceCents();
        // Only bare synthetic rows reach here: no funding, value events, refund or domain operations.
        // Establish one explicit current baseline; the previous unsubstantiated number is kept in its reason.
        account.setVerificationStatus("UNVERIFIED"); account.setBalanceCents(0); accounts.saveAndFlush(account);
        var previous=SecurityContextHolder.getContext();
        var automated=SecurityContextHolder.createEmptyContext();
        var principal=new UserDetailsImpl();
        principal.setUsername("DEMO-LEDGER-REPAIR"); principal.setRole("MANAGER"); principal.setOrganizationId(e.getVenueId());
        automated.setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));
        SecurityContextHolder.setContext(automated);
        try {
            values.reconcile(e.getId(),new ReconcileRequest(account.getVersion(),e.getRemainingUses(),
                    "DEMO-LEDGER-BASELINE：按模拟订单与剩余期次核对；不是历史现金/消课凭证；旧未可信余额分="+oldBalance,
                    List.of(new Source(o.getId(),Money.yuan(unused),type,units,start)),null));
            em.flush();
        } finally { SecurityContextHolder.setContext(previous); }
    }
}
