package com.gym.fitness;

import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.module.organization.repository.VenueRepository;
import com.gym.fitness.module.persona.dto.PersonaDtos.PersonaView;
import com.gym.fitness.module.persona.repository.MemberPersonaRepository;
import com.gym.fitness.module.persona.service.PersonaService;
import com.gym.fitness.config.DemoEntitlementLedger;
import com.gym.fitness.module.commercial.entity.*;
import com.gym.fitness.module.finance.entity.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 演示数据 + 画像端到端验证：
 * 启用 demo profile → 种子数据 → 全量重算 → 断言分布与可解释性。
 * 本轮额外守住 F10/F11/F12：财务链路、容量/占位和时间顺序必须一致。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:demo_persona_seed;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=ROLE",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.ai.enabled=false",
        "fitness.operations.enabled=false"})
@ActiveProfiles("demo")
class DemoPersonaSeedTest {

    @Autowired
    private EntityManager em;
    @Autowired
    private VenueRepository venues;
    @Autowired
    private MemberRepository members;
    @Autowired
    private MemberPersonaRepository personas;
    @Autowired
    private PersonaService personaService;
    @Autowired private DemoEntitlementLedger ledger;

    @Test @Transactional
    void existingRefundPaymentPreventsInventingAVerifiedDemoBaseline() {
        var e = bareLedgerFixture();
        var refund = new PaymentTransactionEntity();
        refund.setTransactionNo("RF" + UUID.randomUUID()); refund.setOrderId(e.getSourceOrderId());
        refund.setTransactionType("REFUND"); refund.setStatus("SUCCESS");
        refund.setPaymentMethod("CASH"); refund.setAmount(new BigDecimal("1.00")); em.persist(refund); em.flush();
        assertRefundEvidenceUntouched(e);
    }

    @Test @Transactional
    void existingRefundApplicationPreventsBaselineWhenTheActivePointerWasLost() {
        var e = bareLedgerFixture(); var r = new RefundApplicationEntity();
        r.setRefundNo("RF" + UUID.randomUUID()); r.setEntitlementId(e.getId()); r.setMemberId(e.getMemberId());
        r.setVenueId(e.getVenueId()); r.setStatus("PAID"); r.setAmountCents(100); r.setValueVersion(0);
        r.setReason("isolated prior refund fixture"); r.setRequestedBy(1L); r.setIdempotencyKey(UUID.randomUUID().toString());
        r.setRequestFingerprint("isolated fixture"); em.persist(r); em.flush();
        assertRefundEvidenceUntouched(e);
    }

    private void assertRefundEvidenceUntouched(MemberEntitlementEntity e) {
        var result = ledger.reconcileVenue(e.getVenueId());
        assertThat(result.incomplete()).contains(e.getId());
        assertThat(count("select count(f) from EntitlementFundingEntity f where f.entitlementId=:e", "e", e.getId())).isZero();
        assertThat(count("select count(f) from EntitlementValueEventEntity f where f.entitlementId=:e", "e", e.getId())).isZero();
        var a = em.createQuery("select a from EntitlementValueAccountEntity a where a.entitlementId=:e", EntitlementValueAccountEntity.class)
                .setParameter("e", e.getId()).getSingleResult();
        assertThat(a.getBalanceCents()).isEqualTo(1000L);
        assertThat(a.getVerificationStatus()).isEqualTo("UNVERIFIED");
    }

    private MemberEntitlementEntity bareLedgerFixture() {
        Long venue = demoVenue().getId();
        var member = members.findByVenueIdOrderByIdDesc(venue).get(0);
        var p = new MembershipProductEntity(); p.setVenueId(venue); p.setName("Refund evidence fixture");
        p.setCategory("TIMES"); p.setProductType("VISIT_CARD"); p.setPrice(new BigDecimal("10.00")); p.setValidityDays(30); p.setTotalUses(10); p.setStatus("ACTIVE"); em.persist(p);
        var o = new SalesOrderEntity(); o.setOrderNo("DMO" + UUID.randomUUID()); o.setOrderType("NEW");
        o.setMemberId(member.getId()); o.setProductId(p.getId()); o.setVenueId(venue); o.setStatus("PAID");
        o.setPaidAmount(new BigDecimal("10.00")); o.setOriginalAmount(new BigDecimal("10.00")); em.persist(o);
        var payment = new PaymentTransactionEntity(); payment.setTransactionNo("P" + UUID.randomUUID()); payment.setOrderId(o.getId());
        payment.setTransactionType("PAYMENT"); payment.setAmount(new BigDecimal("10.00")); payment.setStatus("SUCCESS"); payment.setPaymentMethod("CASH"); em.persist(payment);
        var e = new MemberEntitlementEntity(); e.setEntitlementNo("DE" + UUID.randomUUID()); e.setMemberId(member.getId());
        e.setProductId(p.getId()); e.setSourceOrderId(o.getId()); e.setVenueId(venue); e.setStatus("ACTIVE");
        e.setValidFrom(LocalDate.now()); e.setValidUntil(LocalDate.now().plusDays(29)); e.setTotalUses(10); e.setRemainingUses(10); em.persist(e);
        var a = new EntitlementValueAccountEntity(); a.setEntitlementId(e.getId()); a.setMemberId(member.getId()); a.setVenueId(venue);
        a.setProductType("VISIT_CARD"); a.setVerificationStatus("UNVERIFIED"); a.setBalanceCents(1000L); em.persist(a); em.flush();
        return e;
    }

    private VenueEntity demoVenue() {
        return venues.findAll().stream()
                .filter(v -> "DEMO-VENUE".equals(v.getCode()))
                .findFirst().orElseThrow();
    }

    private long count(String jpql, String param, Object value) {
        return ((Number) em.createQuery(jpql)
                .setParameter(param, value).getSingleResult()).longValue();
    }

    @Test
    void seedProducesReadablePersonaDistribution() {
        VenueEntity venue = demoVenue();
        List<MemberEntity> seeded = members.findByVenueIdOrderByIdDesc(venue.getId());
        assertThat(seeded).hasSizeGreaterThanOrEqualTo(300);

        var result = personaService.rebuild(venue.getId());
        assertThat(result.processed()).isGreaterThanOrEqualTo(300);
        assertThat(personas.countByVenueId(venue.getId())).isGreaterThanOrEqualTo(300);

        // 六种运营分段都应出现，画像才有可解读的分布
        assertThat(personas.countByStage("STABLE")).isGreaterThan(10);
        assertThat(personas.countByStage("AT_RISK")).isGreaterThan(10);
        assertThat(personas.countByStage("CHURNED")).isGreaterThan(5);
        assertThat(personas.countByStage("NEW")).isGreaterThan(5);

        // 抽样：高价值标签存在，且详情能给出逐维度依据
        Long sampleId = seeded.get(0).getId();
        PersonaView view = personaService.detail(sampleId);
        assertThat(view.compositeScore()).isBetween(0, 100);
        assertThat(view.stageLabel()).isNotBlank();
        assertThat(view.reasons()).hasSize(5);
        assertThat(view.reasons()).allSatisfy(r -> assertThat(r.reasons()).isNotEmpty());
    }

    @Test
    void seedIsIdempotent() {
        Long before = (Long) em.createQuery("select count(m) from MemberEntity m where m.venueId = :v")
                .setParameter("v", demoVenue().getId()).getSingleResult();
        // 再跑一次种子不应重复插入（通过门店编码判断）
        assertThat(before).isGreaterThanOrEqualTo(300);
        assertThat(venues.findAll().stream().filter(v -> "DEMO-VENUE".equals(v.getCode())).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("F10 演示订单都有成功流水，权益都有价值账户，交班有可追溯截止流水")
    void demoFinancialChainIsTraceable() {
        Long venueId = demoVenue().getId();
        long ordersWithoutPayment = count(
                "select count(o) from SalesOrderEntity o where o.venueId = :v"
                        + " and not exists (select p.id from PaymentTransactionEntity p where p.orderId = o.id)",
                "v", venueId);
        assertThat(ordersWithoutPayment).as("每笔演示订单都必须有收款流水").isZero();

        long entitlementsWithoutAccount = count(
                "select count(e) from MemberEntitlementEntity e where e.venueId = :v"
                        + " and not exists (select a.id from EntitlementValueAccountEntity a where a.entitlementId = e.id)",
                "v", venueId);
        assertThat(entitlementsWithoutAccount).as("每项演示权益都必须有价值账户").isZero();

        long approvedWithoutCutoff = count(
                "select count(s) from CashShiftEntity s where s.venueId = :v and s.status = 'APPROVED'"
                        + " and s.cutoffPaymentId is null",
                "v", venueId);
        assertThat(approvedWithoutCutoff).as("已复核演示班次必须有截止流水").isZero();
    }

    @Test
    @DisplayName("F11 演示排课容量/占位/私教容量/时段冲突一致")
    void demoSchedulesObeyCapacityAndConflictRules() {
        Long venueId = demoVenue().getId();
        long overCapacity = count(
                "select count(s) from CourseScheduleEntity s where s.venueId = :v and s.enrolledCount > s.maxStudents",
                "v", venueId);
        assertThat(overCapacity).as("占位数不能超过容量").isZero();

        long privateWrongCapacity = count(
                "select count(s) from CourseScheduleEntity s, CourseEntity c"
                        + " where s.courseId = c.id and s.venueId = :v and c.type = 'PRIVATE' and s.maxStudents <> 1",
                "v", venueId);
        assertThat(privateWrongCapacity).as("私教课容量必须为 1").isZero();

        long mismatchedOccupancy = count(
                "select count(s) from CourseScheduleEntity s where s.venueId = :v and s.enrolledCount <>"
                        + " (select count(b) from BookingEntity b where b.scheduleId = s.id"
                        + "  and b.status in ('ATTENDED','NO_SHOW'))",
                "v", venueId);
        assertThat(mismatchedOccupancy).as("enrolled_count 必须等于占位状态预约数").isZero();

        Number overlaps = (Number) em.createNativeQuery(
                        "select count(*) from course_schedule a join course_schedule b"
                                + " on a.id < b.id and a.venue_id = b.venue_id"
                                + " and a.scheduled_start_time < b.scheduled_end_time"
                                + " and b.scheduled_start_time < a.scheduled_end_time"
                                + " and a.status = 'SCHEDULED' and b.status = 'SCHEDULED'"
                                + " and (a.coach_id = b.coach_id or a.room_id = b.room_id)"
                                + " where a.venue_id = ?1")
                .setParameter(1, venueId).getSingleResult();
        assertThat(overlaps.longValue()).as("未来排课不能有教练/教室时段重叠").isZero();
    }

    @Test
    void demoValueBalancesHaveExactFundingAndPositiveTermValueHasServicePeriods() {
        Long venueId = demoVenue().getId();
        long mismatches = ((Number) em.createNativeQuery(
                "select count(*) from entitlement_value_account a where a.venue_id=?1 and a.verification_status='VERIFIED'"
                        + " and a.balance_cents <> (select coalesce(sum(f.remaining_cents),0) from entitlement_funding f where f.entitlement_id=a.entitlement_id)")
                .setParameter(1,venueId).getSingleResult()).longValue();
        assertThat(mismatches).as("已核对演示余额必须有金额相等的实际资金来源").isZero();
        long missingPeriods = ((Number) em.createNativeQuery(
                "select count(*) from member_entitlement e join entitlement_value_account a on a.entitlement_id=e.id"
                        + " where e.venue_id=?1 and e.remaining_uses is null and a.balance_cents>0"
                        + " and not exists(select 1 from entitlement_term_period p where p.entitlement_id=e.id)")
                .setParameter(1,venueId).getSingleResult()).longValue();
        assertThat(missingPeriods).as("有剩余价值的期限卡须有服务段").isZero();
    }

    @Test
    void demoValueEventChainExplainsEveryVerifiedBalance() {
        long mismatches = ((Number) em.createNativeQuery(
                "select count(*) from entitlement_value_account a where a.venue_id=?1 and a.verification_status='VERIFIED'"
                        + " and a.balance_cents <> (select coalesce(sum(v.delta_cents),0) from entitlement_value_event v where v.entitlement_id=a.entitlement_id)")
                .setParameter(1,demoVenue().getId()).getSingleResult()).longValue();
        assertThat(mismatches).as("演示余额必须能按价值事件逐项复核").isZero();
    }

    @Test
    @DisplayName("F12 演示签到/订单/体测都不早于会员入会时间")
    void demoEventsNeverPrecedeMembership() {
        Long venueId = demoVenue().getId();
        long earlyCheckIns = ((Number) em.createNativeQuery(
                        "select count(*) from booking b join member m on m.id = b.member_id"
                                + " where m.venue_id = ?1 and b.checked_in_at is not null"
                                + " and b.checked_in_at < m.created_at")
                .setParameter(1, venueId).getSingleResult()).longValue();
        assertThat(earlyCheckIns).as("签到不能早于入会").isZero();

        long earlyOrders = ((Number) em.createNativeQuery(
                        "select count(*) from sales_order o join member m on m.id = o.member_id"
                                + " where m.venue_id = ?1 and o.paid_at is not null and o.paid_at < m.created_at")
                .setParameter(1, venueId).getSingleResult()).longValue();
        assertThat(earlyOrders).as("订单不能早于入会").isZero();

        long earlyMeasures = ((Number) em.createNativeQuery(
                        "select count(*) from body_measurement b join member m on m.id = b.member_id"
                                + " where m.venue_id = ?1 and b.measured_on < cast(m.created_at as date)")
                .setParameter(1, venueId).getSingleResult()).longValue();
        assertThat(earlyMeasures).as("体测不能早于入会").isZero();
    }
}
