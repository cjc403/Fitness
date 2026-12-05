package com.gym.fitness.config;

import com.gym.fitness.module.cashshift.entity.CashShiftChannelEntity;
import com.gym.fitness.module.cashshift.entity.CashShiftEntity;
import com.gym.fitness.module.campaign.dto.CampaignDtos.AudienceRule;
import com.gym.fitness.module.campaign.dto.CampaignDtos.CampaignRequest;
import com.gym.fitness.module.campaign.entity.CampaignEntity;
import com.gym.fitness.module.campaign.service.CampaignService;
import com.gym.fitness.module.commercial.entity.MemberEntitlementEntity;
import com.gym.fitness.module.commercial.entity.MembershipProductEntity;
import com.gym.fitness.module.commercial.entity.SalesOrderEntity;
import com.gym.fitness.module.coupon.entity.CouponTemplateEntity;
import com.gym.fitness.module.course.entity.CourseEntity;
import com.gym.fitness.module.course.entity.CourseScheduleEntity;
import com.gym.fitness.module.course.entity.RoomEntity;
import com.gym.fitness.module.commercial.entity.PaymentTransactionEntity;
import com.gym.fitness.module.lead.entity.LeadEventEntity;
import com.gym.fitness.module.lead.entity.LeadTrialEntity;
import com.gym.fitness.module.lead.entity.SalesLeadEntity;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.security.UserDetailsImpl;
import com.gym.fitness.module.workout.entity.TrainingPlanEntity;
import com.gym.fitness.module.workout.entity.TrainingPlanExerciseEntity;
import com.gym.fitness.module.workout.entity.TrainingSessionEntity;
import com.gym.fitness.module.workout.entity.TrainingSessionExerciseEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 运营流程演示数据：潜客与体验课、交班与日结、训练计划、教室（周课表要用）。
 *
 * <p>和 {@link DemoPersonaSeeder} 分工：那个负责会员、画像、排课这类“人”的数据，
 * 这个负责“流程”——顾问怎么跟、前台怎么交班、教练怎么记计划。</p>
 *
 * <p><b>每个模块各自判断是否已有数据</b>，所以可以单独补跑：
 * 演示店已经存在时不会再造会员，但缺哪个模块就补哪个。</p>
 */
@Component
@Profile("demo")
@Order(30)
@RequiredArgsConstructor
public class DemoOperationsSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoOperationsSeeder.class);
    private static final String VENUE_CODE = "DEMO-VENUE";

    @PersistenceContext
    private EntityManager em;

    private final CampaignService campaignService;
    private final DemoEntitlementLedger ledger;
    private final PlatformTransactionManager txManager;

    private final Random rnd = new Random(20261023L);

    private static final String[] SURNAMES = {"赵", "钱", "孙", "李", "周", "吴", "郑", "王", "冯", "陈",
            "褚", "卫", "蒋", "沈", "韩", "杨", "朱", "秦", "尤", "许"};
    private static final String[] GIVEN = {"一诺", "子墨", "思彤", "嘉禾", "书瑶", "彦祖", "晨曦", "若雪",
            "沐辰", "梓涵", "雨泽", "嘉怡", "文博", "静姝", "泽宇", "雅涵"};

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        VenueEntity venue = demoVenue();
        if (venue == null) {
            log.info("[demo-ops] 还没有演示店，先跑 DemoPersonaSeeder（本类跳过）");
            return;
        }
        Long coachId = userId("demo_coach");
        Long salesId = userId("demo_sales");
        Long receptionId = userId("demo_reception");
        Long managerId = userId("demo_manager");
        if (coachId == null || salesId == null) {
            log.info("[demo-ops] 演示店账号缺失，跳过运营数据");
            return;
        }

        int rooms = ensureRooms(venue) + alignPrivateRoom(venue);
        int leads = ensureLeads(venue, salesId) + repairConvertedLeads(venue);
        // 已有交班（含历史演示班次）时不再补造新收款；历史缺账由显式的演示数据修复流程处理。
        Long existingShifts = em.createQuery(
                        "select count(s) from CashShiftEntity s where s.venueId = :v", Long.class)
                .setParameter("v", venue.getId()).getSingleResult();
        if (existingShifts == null || existingShifts == 0) {
            ensureShiftPayments(venue, receptionId);
        }
        int shifts = ensureShifts(venue, receptionId, managerId);
        int plans = ensurePlans(venue, coachId);
        int schedules = ensureUpcomingSchedules(venue, coachId, managerId);
        int campaigns = ensureCampaigns(venue, managerId);

        if (rooms + leads + shifts + plans > 0) {
            log.info("[demo-ops] 完成：教室 {} / 潜客 {} / 交班 {} / 训练计划 {} / 新课表 {} / 活动 {}",
                    rooms, leads, shifts, plans, schedules, campaigns);
        } else {
            log.info("[demo-ops] 演示店运营数据已存在，跳过");
        }
    }

    /* ==================== 教室（周课表按教室分组） ==================== */

    private int ensureRooms(VenueEntity venue) {
        Long existing = em.createQuery("select count(r) from RoomEntity r where r.venueId = :v", Long.class)
                .setParameter("v", venue.getId()).getSingleResult();
        if (existing != null && existing > 0) return 0;

        Long studioA = room(venue, "操课房 A", 20);
        Long studioB = room(venue, "操课房 B", 16);
        Long privateRoom = room(venue, "私教区", 1);

        // 已有排课先挂教室，否则周课表按教室看是空的
        List<Long> privateCourses = em.createQuery(
                        "select c.id from CourseEntity c where c.venueId = :v and c.type = 'PRIVATE'", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        for (CourseScheduleEntity s : em.createQuery(
                        "select s from CourseScheduleEntity s where s.venueId = :v and s.roomId is null",
                        CourseScheduleEntity.class)
                .setParameter("v", venue.getId()).getResultList()) {
            boolean priv = s.getCourseId() != null && privateCourses.contains(s.getCourseId());
            s.setRoomId(priv ? privateRoom : (s.getId() % 2 == 0 ? studioA : studioB));
        }
        em.flush();
        return 3;
    }

    /** 私教课的教室一律指向私教区；已排好的历史数据也顺手纠正（幂等）。 */
    private int alignPrivateRoom(VenueEntity venue) {
        int changed = em.createNativeQuery(
                        "update course_schedule set room_id = (select id from room where venue_id = :v and name = '私教区')"
                                + " where venue_id = :v and course_id in (select id from course where venue_id = :v and type = 'PRIVATE')"
                                + " and room_id <> (select id from room where venue_id = :v and name = '私教区')")
                .setParameter("v", venue.getId()).executeUpdate();
        return changed > 0 ? 1 : 0;
    }

    private Long room(VenueEntity venue, String name, int capacity) {
        RoomEntity r = new RoomEntity();
        r.setVenueId(venue.getId());
        r.setName(name);
        r.setCapacity(capacity);
        r.setStatus("ACTIVE");
        r.setNote("演示数据");
        em.persist(r);
        em.flush();
        return r.getId();
    }

    /* ==================== 潜客与体验课 ==================== */

    private int ensureLeads(VenueEntity venue, Long salesId) {
        Long existing = em.createQuery("select count(l) from SalesLeadEntity l where l.venueId = :v", Long.class)
                .setParameter("v", venue.getId()).getSingleResult();
        if (existing != null && existing > 0) return 0;

        List<MemberEntity> members = em.createQuery(
                        "select m from MemberEntity m where m.venueId = :v order by m.id", MemberEntity.class)
                .setParameter("v", venue.getId()).setMaxResults(40).getResultList();
        List<SalesOrderEntity> paidOrders = em.createQuery(
                        "select o from SalesOrderEntity o where o.venueId = :v and o.status in ('PAID','PARTIALLY_REFUNDED') order by o.id",
                        SalesOrderEntity.class)
                .setParameter("v", venue.getId()).setMaxResults(60).getResultList();

        LocalDateTime now = LocalDateTime.now();
        // 六个阶段都要有人，工作台的每个筛选/指标才有内容
        String[] stages = {"CONSULTING", "CONSULTING", "CONSULTING", "CONSULTING", "CONSULTING", "CONSULTING",
                "VISITED", "VISITED", "VISITED", "VISITED",
                "TRIAL_BOOKED", "TRIAL_BOOKED", "TRIAL_BOOKED",
                "TRIAL_COMPLETED", "TRIAL_COMPLETED", "TRIAL_COMPLETED", "TRIAL_COMPLETED",
                "LOST", "LOST", "LOST",
                "CONVERTED", "CONVERTED", "CONVERTED", "CONVERTED"};
        String[] sources = {"WALK_IN", "REFERRAL", "DOUYIN", "WECHAT", "OTHER"};
        String[] intents = {"HIGH", "MEDIUM", "LOW"};

        int created = 0;
        int converted = 0;
        for (int i = 0; i < stages.length; i++) {
            String stage = stages[i];
            LocalDateTime createdAt = now.minusDays(2 + (i * 3) % 40).minusHours(i % 9);

            SalesLeadEntity lead = new SalesLeadEntity();
            lead.setVersion(0L);
            lead.setName(SURNAMES[i % SURNAMES.length] + GIVEN[(i * 5) % GIVEN.length]);
            lead.setPhone("1990" + String.format("%07d", 3000 + i));
            lead.setSource(sources[i % sources.length]);
            lead.setIntent(intents[i % intents.length]);
            lead.setOwnerId(salesId);
            lead.setVenueId(venue.getId());
            lead.setStage(stage);
            lead.setNote("演示潜客：" + noteFor(stage));
            lead.setCreatedAt(createdAt);
            lead.setUpdatedAt(createdAt);

            if (List.of("VISITED", "TRIAL_BOOKED", "TRIAL_COMPLETED", "CONVERTED").contains(stage)) {
                lead.setVisitedAt(createdAt.plusDays(1));
            }
            if ("TRIAL_COMPLETED".equals(stage) || "CONVERTED".equals(stage)) {
                lead.setTrialCompletedAt(createdAt.plusDays(2));
            }
            // 待跟进：一部分今天到期、一部分已逾期、其余排到未来——工作台的三个筛选都有数据
            if (List.of("CONSULTING", "VISITED", "TRIAL_COMPLETED").contains(stage)) {
                if (i % 3 == 0) lead.setNextFollowAt(now.minusDays(1 + i % 4));       // 逾期
                else if (i % 3 == 1) lead.setNextFollowAt(now.withHour(15).withMinute(0)); // 今天
                else lead.setNextFollowAt(now.plusDays(1 + i % 5));
            }

            if ("CONVERTED".equals(stage) && !paidOrders.isEmpty()) {
                SalesOrderEntity order = paidOrders.get(converted % paidOrders.size());
                converted++;
                lead.setConvertedOrderId(order.getId());
                lead.setConvertedMemberId(order.getMemberId());
                lead.setConvertedAt(createdAt.plusDays(3));
                lead.setNextFollowAt(null);
            }
            em.persist(lead);
            em.flush();
            created++;

            followUp(lead, salesId, createdAt, stage);
            if ("TRIAL_BOOKED".equals(stage)) {
                // 每个潜客只能有一条待上体验课（uk_lead_trial_pending），这里一人一条
                LocalDateTime slot = i == 10
                        ? now.withHour(19).withMinute(0)                       // 今天这一场，工作台"今日体验"有数
                        : now.plusDays(1 + i % 3).withHour(10 + i % 8).withMinute(0);
                trial(venue, lead, salesId, slot, "BOOKED", null);
            }
            if ("TRIAL_COMPLETED".equals(stage) || "CONVERTED".equals(stage)) {
                trial(venue, lead, salesId, createdAt.plusDays(2).withHour(10 + i % 8).withMinute(0), "ATTENDED",
                        "体验后反馈：场地干净、教练讲解细，主要顾虑是价格，已加微信继续跟。");
            }
        }

        return created;
    }

    private String noteFor(String stage) {
        return switch (stage) {
            case "CONSULTING" -> "线上咨询价格与私教安排，约到店看环境";
            case "VISITED" -> "到店参观过，对团课表感兴趣，等排班";
            case "TRIAL_BOOKED" -> "已约体验课，提醒带运动鞋";
            case "TRIAL_COMPLETED" -> "体验课已上完，认可教练，等价格方案";
            case "LOST" -> "预算不合适，暂不跟进，三个月后再联系";
            default -> "已开卡成为会员";
        };
    }

    private void followUp(SalesLeadEntity lead, Long actorId, LocalDateTime base, String stage) {
        // 事件类型受 lead_event_type_check 约束：只有 CREATED/PROFILE/FOLLOW_UP/TRIAL_BOOKED/TRIAL_RESULT/CONVERTED
        int rounds = "CONSULTING".equals(stage) ? 2 : 3;
        for (int i = 0; i < rounds; i++) {
            LeadEventEntity e = new LeadEventEntity();
            e.setLeadId(lead.getId());
            e.setActorId(actorId);
            e.setActorName("演示顾问");
            e.setType("FOLLOW_UP");
            e.setContent(switch (i % 3) {
                case 0 -> "电话沟通过一次，问了下价格和上课时间，说先考虑。";
                case 1 -> "微信发了课表和体验课介绍，对方已读，约周末过来看看。";
                default -> "到店参观，重点看了操课房和私教区，对教练资历比较在意。";
            });
            e.setOutcome(switch (i % 3) {
                case 0 -> "CONTACTED";
                case 1 -> "INTERESTED";
                default -> "VISITED";
            });
            e.setNextFollowAt(lead.getNextFollowAt());
            e.setRequestKey("demo-lead-" + lead.getId() + "-" + i);
            e.setRequestFingerprint(String.format("%064d", lead.getId() * 10 + i));
            e.setCreatedAt(base.plusDays(i + 1L));
            em.persist(e);
        }
    }

    private void trial(VenueEntity venue, SalesLeadEntity lead, Long hostId, LocalDateTime start,
                       String status, String resultNote) {
        LeadTrialEntity t = new LeadTrialEntity();
        t.setLeadId(lead.getId());
        t.setVenueId(venue.getId());
        t.setHostId(hostId);
        t.setHostName("演示顾问");
        t.setStartsAt(start);
        t.setEndsAt(start.plusMinutes(60));
        t.setContent("体测 + 私教体验课（体态评估、基础力量测试）");
        t.setStatus(status);
        t.setResultNote(resultNote);
        if ("ATTENDED".equals(status)) t.setRecordedAt(start.plusHours(2));
        t.setCreatedAt(start.minusDays(1));
        em.persist(t);
    }

    /* ==================== 交班与日结 ==================== */

    /**
     * 为最近三个营业日生成可追溯的收款：订单 → 成功流水 → 权益 → 价值账户。
     * 交班汇总直接从这些真实流水按渠道汇总，不再写一套和流水无关的“演示数字”。
     */
    private void ensureShiftPayments(VenueEntity venue, Long receptionId) {
        Long existing = em.createQuery(
                        "select count(p) from PaymentTransactionEntity p where p.externalReference like 'DEMO-SHIFT-%'",
                        Long.class).getSingleResult();
        if (existing != null && existing > 0) return;

        List<MemberEntity> members = em.createQuery(
                        "select m from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id",
                        MemberEntity.class)
                .setParameter("v", venue.getId()).setMaxResults(40).getResultList();
        List<MembershipProductEntity> products = em.createQuery(
                        "select p from MembershipProductEntity p where p.venueId = :v and p.status = 'ACTIVE' order by p.id",
                        MembershipProductEntity.class)
                .setParameter("v", venue.getId()).setMaxResults(4).getResultList();
        if (members.isEmpty() || products.isEmpty()) return;

        LocalDate today = LocalDate.now();
        String[] channels = {"CASH", "WECHAT", "ALIPAY", "CARD"};
        long[] baseCents = {320000L, 450000L, 280000L, 650000L};
        for (int daysAgo = 3; daysAgo >= 1; daysAgo--) {
            LocalDate businessDate = today.minusDays(daysAgo);
            for (int c = 0; c < channels.length; c++) {
                MemberEntity member = members.get((daysAgo * 4 + c) % members.size());
                MembershipProductEntity product = products.get(c % products.size());
                long amountCents = baseCents[c] + daysAgo * 10000L;
                BigDecimal amount = BigDecimal.valueOf(amountCents, 2);
                LocalDateTime paidAt = businessDate.atTime(10 + c * 2, 15);

                SalesOrderEntity order = new SalesOrderEntity();
                order.setOrderNo("DMSH" + businessDate.toString().replace("-", "") + c);
                order.setOrderType("NEW");
                order.setMemberId(member.getId());
                order.setProductId(product.getId());
                order.setVenueId(venue.getId());
                order.setOriginalAmount(amount);
                order.setPaidAmount(amount);
                order.setPaymentMethod(channels[c]);
                order.setStatus("PAID");
                order.setOperatorId(receptionId);
                order.setPaidAt(paidAt);
                order.setCreatedAt(paidAt);
                em.persist(order);
                em.flush();

                PaymentTransactionEntity payment = new PaymentTransactionEntity();
                payment.setTransactionNo("DMTXSH" + businessDate.toString().replace("-", "") + c);
                payment.setOrderId(order.getId());
                payment.setTransactionType("PAYMENT");
                payment.setAmount(amount);
                payment.setPaymentMethod(channels[c]);
                payment.setStatus("SUCCESS");
                payment.setExternalReference("DEMO-SHIFT-" + businessDate + "-" + channels[c]);
                payment.setOperatorId(receptionId);
                payment.setOccurredAt(paidAt);
                em.persist(payment);

                MemberEntitlementEntity entitlement = new MemberEntitlementEntity();
                entitlement.setEntitlementNo("DESH" + businessDate.toString().replace("-", "") + c);
                entitlement.setMemberId(member.getId());
                entitlement.setProductId(product.getId());
                entitlement.setSourceOrderId(order.getId());
                entitlement.setVenueId(venue.getId());
                entitlement.setVenueScope("SINGLE");
                entitlement.setValidFrom(businessDate);
                int days = product.getValidityDays() == null ? 30 : product.getValidityDays();
                entitlement.setValidUntil(businessDate.plusDays(days));
                int total = product.getTotalUses() == null ? 0 : product.getTotalUses();
                entitlement.setTotalUses(total);
                entitlement.setRemainingUses(total > 0 ? total : null);
                entitlement.setStatus(entitlement.getValidUntil().isAfter(today) ? "ACTIVE" : "EXPIRED");
                em.persist(entitlement);
                em.flush();

                ledger.initialize(entitlement, order, product);
            }
        }
        em.flush();
    }

    private int ensureShifts(VenueEntity venue, Long receptionId, Long managerId) {
        Long existing = em.createQuery("select count(s) from CashShiftEntity s where s.venueId = :v", Long.class)
                .setParameter("v", venue.getId()).getSingleResult();
        if (existing != null && existing > 0) return 0;

        LocalDate today = LocalDate.now();
        int made = 0;
        // 过去三天：已提交、店长已复核，其中一天留一点现金差异（演示"差异说明"）
        for (int daysAgo = 3; daysAgo >= 1; daysAgo--) {
            LocalDate businessDate = today.minusDays(daysAgo);
            java.util.Map<String, Long> sums = new java.util.HashMap<>();
            for (Object[] row : em.createQuery(
                            "select p.paymentMethod, sum(p.amount) from PaymentTransactionEntity p"
                                    + " where p.externalReference like :prefix and p.status = 'SUCCESS'"
                                    + " group by p.paymentMethod", Object[].class)
                    .setParameter("prefix", "DEMO-SHIFT-" + businessDate + "-%").getResultList()) {
                sums.put((String) row[0], ((BigDecimal) row[1]).setScale(2, java.math.RoundingMode.HALF_UP)
                        .movePointRight(2).longValue());
            }
            long cash = sums.getOrDefault("CASH", 0L);
            long wechat = sums.getOrDefault("WECHAT", 0L);
            long alipay = sums.getOrDefault("ALIPAY", 0L);
            long card = sums.getOrDefault("CARD", 0L);
            long refund = 0L;
            long cashActual = daysAgo == 3 ? cash - 5000L : cash;  // 有一天现金短款 50 元
            long system = cash + wechat + alipay + card;
            long baseline = em.createQuery(
                            "select coalesce(max(p.id), 0) from PaymentTransactionEntity p where p.occurredAt < :start",
                            Long.class).setParameter("start", businessDate.atStartOfDay()).getSingleResult();
            long cutoff = em.createQuery(
                            "select coalesce(max(p.id), 0) from PaymentTransactionEntity p where p.occurredAt < :end",
                            Long.class).setParameter("end", businessDate.plusDays(1).atStartOfDay()).getSingleResult();

            CashShiftEntity s = new CashShiftEntity();
            s.setVenueId(venue.getId());
            s.setShiftNo("CS-DEMO-" + businessDate);
            s.setBusinessDate(businessDate);
            s.setStatus("APPROVED");
            s.setVersion(2L);
            s.setOpenedBy(receptionId);
            s.setOpenedAt(businessDate.atTime(9, 0));
            s.setSubmittedBy(receptionId);
            s.setClosedAt(businessDate.atTime(21, 30));
            s.setReviewedBy(managerId);
            s.setReviewedAt(businessDate.atTime(22, 0));
            s.setNote("演示班次（金额由真实模拟流水汇总）");
            s.setBaselinePaymentId(baseline);
            s.setOpeningPaymentId(baseline);
            s.setCutoffPaymentId(cutoff);
            s.setHandoverNote("钥匙、门禁卡已交接，器械归位完成");
            if (daysAgo == 3) s.setDifferenceReason("现金短款 50 元，监控回看为找零差错，已由当班前台补足");
            s.setSystemReceipts(system);
            s.setSystemRefunds(refund);
            s.setActualReceipts(system - 5000L * (daysAgo == 3 ? 1 : 0));
            s.setActualRefunds(refund);
            em.persist(s);
            em.flush();

            channel(s, "CASH", cash, 0L, cashActual, 0L);
            channel(s, "WECHAT", wechat, refund, wechat, refund);
            channel(s, "ALIPAY", alipay, 0L, alipay, 0L);
            channel(s, "CARD", card, 0L, card, 0L);
            made++;
        }

        // 今天：一个进行中的班次，演示现场可以点"交班"
        long todayBaseline = em.createQuery(
                        "select coalesce(max(p.id), 0) from PaymentTransactionEntity p", Long.class).getSingleResult();
        CashShiftEntity open = new CashShiftEntity();
        open.setVenueId(venue.getId());
        open.setActiveVenueId(venue.getId());
        open.setShiftNo("CS-DEMO-" + today);
        open.setBusinessDate(today);
        open.setStatus("OPEN");
        open.setVersion(0L);
        open.setOpenedBy(receptionId);
        open.setOpenedAt(today.atTime(9, 0));
        open.setNote("今日早班（演示）");
        open.setBaselinePaymentId(todayBaseline);
        open.setOpeningPaymentId(todayBaseline);
        open.setSystemReceipts(0L);
        open.setSystemRefunds(0L);
        em.persist(open);
        made++;
        em.flush();
        return made;
    }

    private void channel(CashShiftEntity shift, String channel, long systemReceipts, long systemRefunds,
                         long actualReceipts, long actualRefunds) {
        CashShiftChannelEntity c = new CashShiftChannelEntity();
        c.setShiftId(shift.getId());
        c.setChannel(channel);
        c.setSystemReceipts(systemReceipts);
        c.setSystemRefunds(systemRefunds);
        c.setActualReceipts(actualReceipts);
        c.setActualRefunds(actualRefunds);
        em.persist(c);
    }

    /* ==================== 训练计划 ==================== */

    private int ensurePlans(VenueEntity venue, Long coachId) {
        Long existing = em.createQuery("select count(p) from TrainingPlanEntity p where p.venueId = :v", Long.class)
                .setParameter("v", venue.getId()).getSingleResult();
        if (existing != null && existing > 0) return 0;

        List<MemberEntity> members = em.createQuery(
                        "select m from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id",
                        MemberEntity.class)
                .setParameter("v", venue.getId()).setMaxResults(12).getResultList();
        if (members.isEmpty()) return 0;

        String[][] templates = {
                {"减脂 12 周", "FAT_LOSS"},
                {"增肌基础期", "MUSCLE_GAIN"},
                {"体态改善", "POSTURE"},
                {"体能提升", "ENDURANCE"}
        };
        int made = 0;
        for (int i = 0; i < members.size(); i++) {
            MemberEntity m = members.get(i);
            String[] tpl = templates[i % templates.length];
            // 10 份生效中、1 份草稿、1 份已归档：列表的四个指标都有数
            String status = i >= 10 ? (i == 10 ? "DRAFT" : "ARCHIVED") : "ACTIVE";
            LocalDate start = LocalDate.now().minusWeeks(2 + i % 6);

            TrainingPlanEntity p = new TrainingPlanEntity();
            p.setMemberId(m.getId());
            p.setCoachId(coachId);
            p.setVenueId(venue.getId());
            p.setTitle(tpl[0]);
            p.setGoal(tpl[1]);
            p.setStartDate(start);
            p.setEndDate(start.plusWeeks(8));
            p.setNote("每周固定两次，注意膝踝热身；饮食按教练给的清单执行。");
            p.setStatus(status);
            p.setVersion(1L);
            p.setActiveMemberKey("ACTIVE".equals(status) ? venue.getId() + "/" + m.getId() : null);
            p.setCreatedAt(start.atTime(10, 0));
            p.setUpdatedAt(start.atTime(10, 0));
            em.persist(p);
            em.flush();
            made++;

            List<TrainingPlanExerciseEntity> exercises = exercises(p, tpl[1]);
            if (!"DRAFT".equals(status)) {
                sessions(p, exercises, coachId, start, i);
            }
        }
        return made;
    }

    private List<TrainingPlanExerciseEntity> exercises(TrainingPlanEntity plan, String goal) {
        String[][] defs = switch (goal) {
            case "MUSCLE_GAIN" -> new String[][]{
                    {"杠铃深蹲", "STRENGTH", "4", "8", "40"},
                    {"卧推", "STRENGTH", "4", "8", "35"},
                    {"硬拉", "STRENGTH", "3", "6", "50"},
                    {"有氧放松", "DURATION", null, null, null, "20"}};
            case "POSTURE" -> new String[][]{
                    {"猫牛式", "DURATION", null, null, null, "10"},
                    {"死虫式核心", "STRENGTH", "3", "12", "0"},
                    {"面拉（改善圆肩）", "STRENGTH", "3", "15", "12"},
                    {"泡沫轴放松", "DURATION", null, null, null, "15"}};
            case "ENDURANCE" -> new String[][]{
                    {"跑步机热身", "DURATION", null, null, null, "10"},
                    {"划船机间歇", "DURATION", null, null, null, "25"},
                    {"壶铃摆荡", "STRENGTH", "4", "15", "16"},
                    {"拉伸", "DURATION", null, null, null, "10"}};
            default -> new String[][]{
                    {"高抬腿热身", "DURATION", null, null, null, "8"},
                    {"哑铃卧推", "STRENGTH", "3", "12", "14"},
                    {"坐姿划船", "STRENGTH", "3", "12", "25"},
                    {"爬坡快走", "DURATION", null, null, null, "20"}};
        };

        List<TrainingPlanExerciseEntity> out = new ArrayList<>();
        int position = 0;
        for (String[] d : defs) {
            TrainingPlanExerciseEntity e = new TrainingPlanExerciseEntity();
            e.setPlanId(plan.getId());
            e.setPosition(++position);
            e.setName(d[0]);
            e.setMode(d[1]);
            if ("STRENGTH".equals(d[1])) {
                e.setSets(Integer.valueOf(d[2]));
                e.setReps(Integer.valueOf(d[3]));
                e.setWeightKg(new BigDecimal(d[4]));
            } else {
                e.setMinutes(Integer.valueOf(d[5]));
            }
            em.persist(e);
            out.add(e);
        }
        em.flush();
        return out;
    }

    private void sessions(TrainingPlanEntity plan, List<TrainingPlanExerciseEntity> exercises,
                          Long coachId, LocalDate start, int seed) {
        // 每份计划 2~4 次已完成训练，进度条和"最近训练"才有东西可看
        int count = 2 + seed % 3;
        for (int n = 0; n < count; n++) {
            LocalDate performed = start.plusDays(3L + n * 7L);
            if (performed.isAfter(LocalDate.now())) break;

            TrainingSessionEntity s = new TrainingSessionEntity();
            s.setPlanId(plan.getId());
            s.setVersion(1L);
            s.setPerformedOn(performed);
            s.setDurationMinutes(55 + rnd.nextInt(20));
            s.setEffort(6 + rnd.nextInt(4));
            s.setNote("第 " + (n + 1) + " 次课，状态不错");
            s.setStatus("COMPLETED");
            s.setCoachName("演示教练");
            s.setCreatedAt(performed.atTime(20, 0));
            s.setFeedbackRating(n == 0 ? 5 : 4);
            s.setFeedbackContent(n == 0 ? "教练很耐心，动作纠正细。" : "强度合适，第二天腿有点酸。");
            em.persist(s);
            em.flush();

            int position = 0;
            for (TrainingPlanExerciseEntity e : exercises) {
                TrainingSessionExerciseEntity se = new TrainingSessionExerciseEntity();
                se.setSessionId(s.getId());
                se.setExerciseId(e.getId());
                se.setPosition(++position);
                se.setName(e.getName());
                se.setMode(e.getMode());
                se.setTargetSets(e.getSets());
                se.setTargetReps(e.getReps());
                se.setTargetWeightKg(e.getWeightKg());
                se.setTargetMinutes(e.getMinutes());
                se.setStatus("DONE");
                if ("STRENGTH".equals(e.getMode())) {
                    se.setSets(e.getSets());
                    se.setReps(e.getReps());
                    se.setWeightKg(e.getWeightKg());
                } else {
                    se.setMinutes(e.getMinutes());
                }
                em.persist(se);
            }
            em.flush();
        }
    }

    /* ==================== 本周 / 下周课表 ==================== */

    /**
     * 演示店原有的排课都排在过去了（用来造签到历史），周课表按本周看就是空的。
     * 这里补两周的课，让「按教室 / 按教练」两个视角都有东西可看。
     */
    private int ensureUpcomingSchedules(VenueEntity venue, Long coachId, Long operatorId) {
        LocalDate today = LocalDate.now();
        // 只看"还没上的课"：历史排课有 170 条，用它判断会永远跳过
        Long existing = em.createQuery(
                        "select count(s) from CourseScheduleEntity s where s.venueId = :v and s.scheduledStartTime >= :from",
                        Long.class)
                .setParameter("v", venue.getId())
                .setParameter("from", LocalDateTime.now()).getSingleResult();
        if (existing != null && existing > 20) return 0;

        List<CourseEntity> courses = em.createQuery(
                        "select c from CourseEntity c where c.venueId = :v order by c.id", CourseEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        List<RoomEntity> rooms = em.createQuery(
                        "select r from RoomEntity r where r.venueId = :v order by r.id", RoomEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        if (courses.isEmpty() || rooms.isEmpty()) return 0;

        Long studioA = rooms.get(0).getId();
        Long studioB = rooms.size() > 1 ? rooms.get(1).getId() : studioA;
        Long privateRoom = rooms.size() > 2 ? rooms.get(2).getId() : studioA;

        // 每天四个固定档：上午团课 / 午间团课 / 晚间团课 / 晚间私教
        int[][] slots = {{9, 30}, {12, 30}, {19, 0}, {20, 0}};
        int made = 0;
        for (int day = 0; day < 14; day++) {
            LocalDate date = today.plusDays(day);
            for (int s = 0; s < slots.length; s++) {
                boolean privSlot = s == 3;
                CourseEntity course = courses.get((day * 3 + s) % courses.size());
                if (privSlot) {
                    course = courses.stream().filter(c -> "PRIVATE".equals(c.getType())).findFirst().orElse(course);
                }
                // 私教课无论落在哪个档，都排私教区——不然一对一体态评估会出现在 16 人的团课房
                boolean priv = privSlot || "PRIVATE".equals(course.getType());
                LocalDateTime start = date.atTime(slots[s][0], slots[s][1]);
                if (start.isBefore(LocalDateTime.now())) continue;

                CourseScheduleEntity sc = new CourseScheduleEntity();
                sc.setCourseId(course.getId());
                sc.setRoomId(priv ? privateRoom : (s % 2 == 0 ? studioA : studioB));
                sc.setCoachId(coachId);
                sc.setCoachName("演示教练");
                sc.setVenueId(venue.getId());
                sc.setScheduledStartTime(start);
                sc.setScheduledEndTime(start.plusMinutes(60));
                int max = priv ? 1 : 16;
                sc.setMaxStudents(max);
                // 未来课表不预占座位：enrolled_count 必须与真实 BOOKED 预约数一致，
                // 不能为了“看起来快满”写一个没有预约支撑的数字。
                sc.setEnrolledCount(0);
                sc.setStatus("SCHEDULED");
                sc.setCreatedBy(operatorId);
                em.persist(sc);
                made++;
            }
        }
        em.flush();
        return made;
    }

    /**
     * 老数据修复：已转化潜客要挂上一张"确实在之后付款"的订单，否则有效开卡算不出来。
     * 演示店里潜客是先造的，订单时间对不上，这里按订单付款时间回填潜客创建时间。
     */
    private int repairConvertedLeads(VenueEntity venue) {
        List<SalesLeadEntity> leads = em.createQuery(
                        "select l from SalesLeadEntity l where l.venueId = :v and l.stage = 'CONVERTED' order by l.id",
                        SalesLeadEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        if (leads.isEmpty()) return 0;

        // 只有 NEW 类型的已付订单才算"开卡"（RENEW 是续费，不计入转化）
        List<SalesOrderEntity> orders = em.createQuery(
                        "select o from SalesOrderEntity o where o.venueId = :v and o.orderType = 'NEW'"
                                + " and o.status in ('PAID','PARTIALLY_REFUNDED') and o.paidAt is not null order by o.id",
                        SalesOrderEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        // converted_order_id 有唯一约束：一张订单只能挂一条潜客。
        // 先判断哪些潜客已经对得上（订单付款晚于潜客创建），剩下的才需要补。
        java.util.Map<Long, SalesOrderEntity> byId = new java.util.HashMap<>();
        for (SalesOrderEntity o : orders) byId.put(o.getId(), o);
        java.util.Set<Long> used = new java.util.HashSet<>();
        for (SalesLeadEntity l : leads) {
            if (l.getConvertedOrderId() != null) used.add(l.getConvertedOrderId());
        }
        List<SalesOrderEntity> free = new ArrayList<>();
        for (SalesOrderEntity o : orders) if (!used.contains(o.getId())) free.add(o);

        int fixed = 0;
        int next = 0;
        for (SalesLeadEntity lead : leads) {
            SalesOrderEntity current = lead.getConvertedOrderId() == null ? null : byId.get(lead.getConvertedOrderId());
            boolean qualified = current != null && current.getPaidAt() != null
                    && !current.getPaidAt().isBefore(lead.getCreatedAt());
            if (qualified) continue;
            if (next >= free.size()) break;
            SalesOrderEntity order = free.get(next++);
            lead.setConvertedOrderId(order.getId());
            lead.setConvertedMemberId(order.getMemberId());
            lead.setConvertedAt(order.getPaidAt());
            lead.setNextFollowAt(null);
            // created_at 是 updatable=false，只能走原生 SQL 改：
            // 有效开卡要求"订单付款晚于潜客创建"，时间对不上的就得把创建时间往前挪。
            LocalDateTime joined = order.getPaidAt().minusDays(2);
            em.createNativeQuery("update sales_lead set created_at = :t, visited_at = :v, trial_completed_at = :c where id = :id")
                    .setParameter("t", joined)
                    .setParameter("v", joined.plusDays(1))
                    .setParameter("c", joined.plusDays(2))
                    .setParameter("id", lead.getId())
                    .executeUpdate();
            fixed++;
        }
        em.flush();
        return fixed;
    }

    /* ==================== 营销活动（画像选人 → 发券 → 复盘） ==================== */

    /**
     * 演示活动：一条已发放（能看发放名单和复盘）、一条草稿（现场演示「开始 → 发放」）、
     * 一条已结束（能看筛选里的历史状态）。全部走 {@link CampaignService} 的真实校验，
     * 所以券模板是一活动一张、人群是当场算的，不会出现"演示数据跑不通流程"的尴尬。
     */
    private int ensureCampaigns(VenueEntity venue, Long managerId) {
        Long existing = em.createQuery("select count(c) from CampaignEntity c where c.venueId = :v", Long.class)
                .setParameter("v", venue.getId()).getSingleResult();
        if (existing != null && existing > 0) return 0;
        if (managerId == null) return 0;

        // 发券走的是真实业务链路（CouponService 会校验门店上下文），
        // 所以种子里必须先把"登录身份"摆上，否则会报「缺少门店上下文」。
        Long venueId = venue.getId();
        Long operatorId = managerId;
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            return tt.execute(status -> {
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                managerPrincipal(operatorId, venueId), null, List.of()));
                try {
                    return seedCampaigns(venueId, operatorId);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
        } catch (RuntimeException e) {
            // 独立事务：活动种子失败最多是没有活动，不能把整个启动拖垮
            log.warn("[demo-ops] 活动演示数据生成失败，已跳过：{}", e.getMessage());
            return 0;
        }
    }

    private int seedCampaigns(Long venueId, Long operatorId) {
        LocalDateTime now = LocalDateTime.now();
        Long discount = couponTemplateId(venueId, "续费九折券");
        Long fullReduction = couponTemplateId(venueId, "新客首课立减 20 元");
        if (discount == null || fullReduction == null) {
            log.info("[demo-ops] 演示店缺券模板，跳过活动演示数据");
            return 0;
        }
        Long referralCoupon = createCouponTemplate(venueId, operatorId, "转介绍体验券", "FULL_REDUCTION", 0L, 3000L, null);

        // 1) 进行中且已发放：沉睡会员唤醒（未到店 ≥ 30 天）
        Long wake = createCampaign(venueId, operatorId, "沉睡会员唤醒计划", "CUSTOM",
                now.minusDays(7), now.plusDays(7), new AudienceRule(null, null, null, 30, null), discount);
        if (wake != null) {
            activateAndIssue(wake, venueId, "沉睡会员唤醒计划", new AudienceRule(null, null, null, 30, null), false);
        }

        // 2) 草稿：留给现场演示「确认人群 → 开始活动 → 发券」
        createCampaign(venueId, operatorId, "高价值会员感恩回馈", "ANNIVERSARY",
                now.minusDays(1), now.plusDays(30), new AudienceRule(null, 70, null, null, null), fullReduction);

        // 3) 已结束：历史活动也要能看到，不然状态筛选只有两项
        Long referral = createCampaign(venueId, operatorId, "老带新转介绍月", "REFERRAL",
                now.minusDays(40), now.plusDays(5),
                new AudienceRule("STABLE", null, null, null, null), referralCoupon);
        if (referral != null) {
            activateAndIssue(referral, venueId, "老带新转介绍月", new AudienceRule("STABLE", null, null, null, null), true);
        }

        em.flush();
        return 3;
    }

    /** 演示用的登录身份：店长、门店 = 演示店。只为让服务层的门店校验通过。 */
    private UserDetailsImpl managerPrincipal(Long userId, Long venueId) {
        UserDetailsImpl u = new UserDetailsImpl();
        u.setId(userId);
        u.setUsername("demo_manager");
        u.setRole("MANAGER");
        u.setOrganizationId(venueId);
        u.setEnabled(true);
        return u;
    }

    /**
     * 开始并发放（可选再结束）。
     *
     * <p>先自己预览一遍人数再决定动不动手：一旦让服务层抛异常，事务会被标记成
     * rollback-only，即使这里 catch 住，提交时照样抛 UnexpectedRollbackException
     * 把整个启动拖垮。所以宁可提前判断，也不要靠 try/catch 兜。</p>
     */
    private void activateAndIssue(Long id, Long venueId, String name, AudienceRule rule, boolean thenEnd) {
        long matched = campaignService.preview(venueId, rule).matched();
        if (matched == 0) {
            log.warn("[demo-ops] 活动「{}」当前人群为 0，保留为草稿", name);
            return;
        }
        campaignService.activate(id, venueId);
        var result = campaignService.issue(id, venueId);
        if (thenEnd) campaignService.end(id, venueId);
        log.info("[demo-ops] 活动「{}」已发放{}：{}", name, thenEnd ? "并结束" : "", result.message());
    }

    private Long createCampaign(Long venueId, Long operatorId, String name, String type,
                                LocalDateTime startAt, LocalDateTime endAt,
                                AudienceRule rule, Long couponTemplateId) {
        // 不在这里 try/catch：异常会把事务标记成 rollback-only，兜住反而更糟。
        // 真失败时由 ensureCampaigns 整体回滚（= 没有活动演示数据），不影响启动。
        var view = campaignService.create(venueId, operatorId,
                new CampaignRequest(name, type, startAt, endAt, rule, couponTemplateId, null));
        return view.id();
    }

    private Long couponTemplateId(Long venueId, String name) {
        List<Long> ids = em.createQuery(
                        "select t.id from CouponTemplateEntity t where t.venueId = :v and t.name = :n", Long.class)
                .setParameter("v", venueId).setParameter("n", name).setMaxResults(1).getResultList();
        return ids.isEmpty() ? null : ids.get(0);
    }

    private Long createCouponTemplate(Long venueId, Long operatorId, String name, String type,
                                      Long thresholdCents, Long discountCents, BigDecimal rate) {
        Long found = couponTemplateId(venueId, name);
        if (found != null) return found;
        LocalDate today = LocalDate.now();
        CouponTemplateEntity t = new CouponTemplateEntity();
        t.setVenueId(venueId);
        t.setName(name);
        t.setCouponType(type);
        t.setThresholdCents(thresholdCents);
        t.setDiscountCents(discountCents);
        t.setDiscountRate(rate);
        t.setTotalQuantity(0);
        t.setIssuedQuantity(0);
        t.setValidFrom(today);
        t.setValidUntil(today.plusDays(90));
        t.setStatus("ACTIVE");
        t.setNote("演示数据");
        t.setCreatedBy(operatorId);
        em.persist(t);
        em.flush();
        return t.getId();
    }

    /* ==================== 辅助 ==================== */

    private VenueEntity demoVenue() {
        List<VenueEntity> list = em.createQuery("select v from VenueEntity v where v.code = :c", VenueEntity.class)
                .setParameter("c", VENUE_CODE).setMaxResults(1).getResultList();
        return list.isEmpty() ? null : list.get(0);
    }

    private Long userId(String username) {
        List<Long> ids = em.createQuery("select u.id from SysUserEntity u where u.username = :u", Long.class)
                .setParameter("u", username).setMaxResults(1).getResultList();
        return ids.isEmpty() ? null : ids.get(0);
    }
}
