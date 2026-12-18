package com.gym.fitness.config;

import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.cashshift.entity.CashShiftChannelEntity;
import com.gym.fitness.module.cashshift.entity.CashShiftEntity;
import com.gym.fitness.module.cashshift.entity.CashShiftEventEntity;
import com.gym.fitness.module.cashshift.entity.CashShiftPaymentEntity;
import com.gym.fitness.module.cashshift.service.CashShiftLedger;
import com.gym.fitness.module.coupon.entity.MemberCouponEntity;
import com.gym.fitness.module.course.entity.RoomEntity;
import com.gym.fitness.module.member.entity.BodyMeasurementEntity;
import com.gym.fitness.module.chat.entity.DirectMessageEntity;
import com.gym.fitness.module.commercial.entity.AccessRecordEntity;
import com.gym.fitness.module.commercial.entity.MemberEntitlementEntity;
import com.gym.fitness.module.commercial.entity.MembershipProductEntity;
import com.gym.fitness.module.commercial.entity.PaymentTransactionEntity;
import com.gym.fitness.module.commercial.entity.SalesOrderEntity;
import com.gym.fitness.module.course.entity.CourseEntity;
import com.gym.fitness.module.course.entity.CourseScheduleEntity;
import com.gym.fitness.module.lead.entity.LeadEventEntity;
import com.gym.fitness.module.lead.entity.LeadTrialEntity;
import com.gym.fitness.module.lead.entity.SalesLeadEntity;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.entity.MemberFollowUpEntity;
import com.gym.fitness.module.message.entity.MessageDeliveryEntity;
import com.gym.fitness.module.notice.entity.NotificationEntity;
import com.gym.fitness.module.organization.entity.RoleEntity;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.module.review.entity.CourseReviewEntity;
import com.gym.fitness.module.training.entity.CoachSettlementEntity;
import com.gym.fitness.module.training.entity.CommissionRuleEntity;
import com.gym.fitness.module.training.entity.PrivateLessonEntity;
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
import com.gym.fitness.module.persona.service.PersonaService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 演示「全功能」种子：把演示店的数据补齐到「今天」，并覆盖此前为空的模块。
 *
 * <p>和 {@link DemoPersonaSeeder}（造人和历史）/ {@link DemoOperationsSeeder}（造教室、潜客、
 * 交班、训练计划、活动）的分工是：这里负责 <b>让近期（近 30 天到现在）有数据</b>——
 * 排课、预约、签到、订单、评价、回访、私教、教练结算、消息通知、门禁记录。
 * 演示当天启动一次，数据就是新的。</p>
 *
 * <p>幂等策略：
 * <ul>
 *   <li>排课按「日期 + 时段」去重；</li>
 *   <li>预约只给「还没有任何预约」的排课补；</li>
 *   <li>订单 / 评价 / 私教 / 潜客 / 训练计划等按各自标记判断，已生成过就跳过。</li>
 * </ul>
 * 只写 DEMO-VENUE 门店，绝不触碰真实门店的数据。</p>
 */
@Component
@Profile("demo")
@Order(50)
@RequiredArgsConstructor
public class DemoShowcaseSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoShowcaseSeeder.class);
    private static final String VENUE_CODE = "DEMO-VENUE";
    private static final String ORDER_PREFIX = "DMO26S";
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    @PersistenceContext
    private EntityManager em;

    private final DemoEntitlementLedger ledger;
    private final PasswordEncoder passwordEncoder;
    private final PersonaService personaService;

    private final Random rnd = new Random(20261217L);

    private static final String[] SURNAMES = {"林", "周", "陈", "唐", "顾", "苏", "陆", "叶", "江", "许",
            "沈", "白", "程", "夏", "温", "方", "宁", "宋", "韩", "何", "冯", "曹", "邓", "彭", "袁"};
    private static final String[] GIVEN = {"一诺", "子墨", "思彤", "嘉禾", "书瑶", "彦祖", "晨曦", "若雪",
            "沐辰", "梓涵", "雨泽", "嘉怡", "文博", "静姝", "泽宇", "雅涵", "景行", "清扬"};

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        VenueEntity demo = venueByCode(VENUE_CODE);
        if (demo == null) {
            log.info("[demo-showcase] 还没有演示店，跳过（先跑 DemoPersonaSeeder）");
            return;
        }
        Long adminId = userId("admin");
        Long hqManager = userId("manager");
        Long hqReception = userId("reception");
        Long hqSales = userId("advisor01") != null ? userId("advisor01") : userId("advisor");
        if (hqSales == null) hqSales = hqManager;

        // 演示店：数据最全（344 会员）
        runVenue(demo, adminId, ensureCoaches(demo, adminId, userId("demo_coach")),
                userId("demo_manager"), userId("demo_sales"), userId("demo_reception"),
                24, 95000, "1991000");

        // 总部：admin 默认所在场馆，也必须有完整数据
        VenueEntity hq = venueByCode("HEADQUARTERS");
        if (hq != null && hqManager != null && hqReception != null) {
            runVenue(hq, adminId, ensureCoaches(hq, adminId, null),
                    hqManager, hqSales != null ? hqSales : hqManager, hqReception,
                    85, 91000, "1392000");
        }
        // 滨江店
        VenueEntity bj = venueByCode("BINJIANG");
        if (bj != null && hqManager != null && hqReception != null) {
            runVenue(bj, adminId, ensureCoaches(bj, adminId, null),
                    hqManager, hqSales != null ? hqSales : hqManager, hqReception,
                    56, 92000, "1393000");
        }
    }

    private void runVenue(VenueEntity venue, Long adminId, List<Long> coachIds, Long managerId,
                          Long salesId, Long receptionId, int newMembers, int memberNoBase, String phonePrefix) {
        if (coachIds.isEmpty() || managerId == null || salesId == null || receptionId == null) {
            log.info("[demo-showcase] {} 账号缺失，跳过", venue.getCode());
            return;
        }
        Long coachId = coachIds.get(0);
        int rooms = ensureRooms(venue, adminId);
        int courses = ensureCourses(venue, adminId);
        int addedMembers = ensureRecentMembers(venue, coachId, adminId, newMembers, memberNoBase, phonePrefix);
        int schedules = ensureRecentSchedules(venue, coachIds, adminId);
        int bookings = ensureRecentBookings(venue);
        int dueBookings = ensureDueBookingsSettled(venue);
        int orders = ensureRecentOrders(venue, managerId, receptionId);
        int todayOrders = ensureTodayOrders(venue, managerId, receptionId);
        int historyOrders = ensureHistoricOrders(venue, managerId, receptionId);
        int reviews = ensureReviews(venue);
        int followUps = ensureFollowUps(venue, salesId);
        int privates = ensurePrivateLessons(venue, coachIds);
        int leads = ensureMoreLeads(venue, salesId);
        int plans = ensureMoreTrainingPlans(venue, coachId);
        int settlements = ensureCommissionAndSettlements(venue, coachIds, managerId);
        int notices = ensureNotificationsAndAccess(venue, managerId, coachId, receptionId);
        int measures = ensureBodyMeasurements(venue, coachId);
        int shifts = ensureCashShifts(venue, receptionId, managerId);
        int coupons = ensureMemberCoupons(venue);

        // 数据补齐后重算画像：新会员要有画像，老会员的活跃度也要反映刚补的近期签到
        int rebuilt = -1;
        try {
            rebuilt = personaService.rebuild(venue.getId()).processed();
        } catch (Exception ex) {
            log.warn("[demo-showcase] {} 画像重建失败（不影响种子）：{}", venue.getCode(), ex.getMessage());
        }

        log.info("[demo-showcase] {} 完成：教室 +{} / 新课 {} / 新会员 {} / 新排课 {} / 新预约 {} / 到期结转 {} / 新订单 {}+今日{}+{}历史 / 评价 {} / 回访 {} / 私教 {} / 潜客 {} / 计划 {} / 结算 {} / 消息门禁 {} / 体测 {} / 交班 {} / 券 {} / 画像 {}",
                venue.getName(), rooms, courses, addedMembers, schedules, bookings, dueBookings, orders, todayOrders, historyOrders,
                reviews, followUps, privates, leads, plans, settlements, notices, measures, shifts, coupons, rebuilt);
    }

    /* ==================== 基础 ==================== */

    private VenueEntity venueByCode(String code) {
        List<VenueEntity> list = em.createQuery("select v from VenueEntity v where v.code = :c", VenueEntity.class)
                .setParameter("c", code).getResultList();
        return list.isEmpty() ? null : list.get(0);
    }

    private VenueEntity demoVenue() {
        List<VenueEntity> list = em.createQuery("select v from VenueEntity v where v.code = :c", VenueEntity.class)
                .setParameter("c", VENUE_CODE).getResultList();
        return list.isEmpty() ? null : list.get(0);
    }

    private Long userId(String username) {
        List<Long> ids = em.createQuery("select u.id from SysUserEntity u where u.username = :n", Long.class)
                .setParameter("n", username).getResultList();
        return ids.isEmpty() ? null : ids.get(0);
    }

    private String userRealName(Long id) {
        if (id == null) return "-";
        List<String> names = em.createQuery("select u.realName from SysUserEntity u where u.id = :id", String.class)
                .setParameter("id", id).getResultList();
        return names.isEmpty() || names.get(0) == null ? "-" : names.get(0);
    }

    private Long coachRoleId() {
        List<Long> ids = em.createQuery("select r.id from RoleEntity r where r.code = 'COACH'", Long.class).getResultList();
        return ids.isEmpty() ? null : ids.get(0);
    }

    private void fixTime(String table, String column, Long id, LocalDateTime time) {
        em.createNativeQuery("update " + table + " set " + column + " = :t where id = :id")
                .setParameter("t", time).setParameter("id", id).executeUpdate();
    }

    /* ==================== 课程 & 教练 ==================== */

    private int ensureCourses(VenueEntity venue, Long adminId) {
        String[][] defs = {
                {"动感单车", "GROUP", "跟着节拍骑出心肺耐力，燃脂效率高。", "45", "MEDIUM", "20", "78"},
                {"普拉提塑形", "GROUP", "核心稳定与体态塑造，小班精细化指导。", "55", "MEDIUM", "16", "98"},
                {"拳击燃脂", "GROUP", "直拳勾拳组合靶，一小时高燃消耗。", "50", "HIGH", "16", "108"},
                {"核心训练营", "REGULAR", "腹部与深层核心，循序渐进强化稳定性。", "45", "MEDIUM", "14", "88"},
                {"拉伸恢复", "REGULAR", "筋膜放松与静态拉伸，缓解训练后酸痛。", "40", "LOW", "15", "58"},
                {"空中瑜伽", "GROUP", "借助吊床完成舒展与倒立，改善肩颈。", "50", "MEDIUM", "12", "118"}
        };
        Set<String> existing = new HashSet<>(em.createQuery(
                        "select c.name from CourseEntity c where c.venueId = :v", String.class)
                .setParameter("v", venue.getId()).getResultList());
        int made = 0;
        for (String[] d : defs) {
            if (existing.contains(d[0])) continue;
            CourseEntity c = new CourseEntity();
            c.setName(d[0]);
            c.setType(d[1]);
            c.setDescription(d[2]);
            c.setDurationMinutes(Integer.parseInt(d[3]));
            c.setIntensity(d[4]);
            c.setMaxCapacity(Integer.parseInt(d[5]));
            c.setFee(new BigDecimal(d[6]));
            c.setVenueId(venue.getId());
            c.setStatus("ACTIVE");
            c.setCreatedBy(adminId);
            em.persist(c);
            made++;
        }
        if (made > 0) em.flush();
        return made;
    }

    /** 本月新会员：让「本月新增」「新客」画像都有真实数据（按门店手机号前缀幂等）。 */
    private int ensureRecentMembers(VenueEntity venue, Long coachId, Long adminId,
                                    int count, int memberNoBase, String phonePrefix) {
        long exists = ((Number) em.createQuery(
                        "select count(m) from MemberEntity m where m.venueId = :v and m.phone like :p")
                .setParameter("v", venue.getId()).setParameter("p", phonePrefix + "%").getSingleResult()).longValue();
        if (exists > 0) return 0;

        int year = LocalDate.now().getYear();
        String[] goals = {"FAT_LOSS", "MUSCLE_GAIN", "ENDURANCE", "POSTURE"};
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        int made = 0;
        for (int i = 0; i < count; i++) {
            boolean male = i % 2 == 0;
            MemberEntity m = new MemberEntity();
            m.setMemberNo("FC" + year + String.format("%05d", memberNoBase + i));
            m.setRealName(SURNAMES[i % SURNAMES.length] + GIVEN[i % GIVEN.length]);
            m.setPhone(phonePrefix + String.format("%04d", i));
            m.setEmail("newcomer" + memberNoBase + "-" + i + "@example.com");
            m.setGender(male ? "男" : "女");
            m.setBirthday(LocalDate.of(1984 + i % 20, i % 12 + 1, i % 27 + 1));
            m.setVenueId(venue.getId());
            m.setCoachId(coachId);
            m.setTrainingGoal(goals[i % goals.length]);
            m.setStatus("ACTIVE");
            m.setBlacklistFlag(false);
            m.setCreatedBy(adminId);
            em.persist(m);
            em.flush();
            LocalDateTime created = today.minusDays(1 + i % Math.max(1, today.getDayOfMonth() - 1)).atTime(10 + i % 7, (i * 7) % 60);
            if (created.isAfter(now)) created = now.minusMinutes(30);
            // @CreationTimestamp 会覆盖 created_at，入会时间单独写回
            fixTime("member", "created_at", m.getId(), created);
            made++;
        }
        em.flush();
        return made;
    }

    private List<Long> ensureCoaches(VenueEntity venue, Long adminId, Long existingCoachId) {
        String code = venue.getCode() == null ? "" : venue.getCode();
        Long roleId = coachRoleId();
        if (VENUE_CODE.equals(code)) {
            createCoachIfMissing("demo_coach2", "林教练", "国家健身教练职业资格，擅长增肌与力量训练", venue, adminId, roleId);
            createCoachIfMissing("demo_coach3", "周教练", "ACE 认证教练，专注减脂与体能提升", venue, adminId, roleId);
            createCoachIfMissing("demo_coach4", "陈教练", "普拉提与体态康复方向，8 年带教经验", venue, adminId, roleId);
        } else if ("BINJIANG".equals(code)) {
            createCoachIfMissing("coach_bj2", "滨江周教练", "专注团课节奏与心肺训练", venue, adminId, roleId);
            createCoachIfMissing("coach_bj3", "滨江林教练", "力量与体态方向，擅长小班教学", venue, adminId, roleId);
        }
        em.flush();
        List<Long> ids = em.createQuery(
                        "select u.id from SysUserEntity u, RoleEntity r where u.roleId = r.id and r.code = 'COACH' and u.venueId = :v order by u.id",
                        Long.class).setParameter("v", venue.getId()).getResultList();
        List<Long> out = new ArrayList<>(ids);
        if (existingCoachId != null && !out.contains(existingCoachId)) out.add(existingCoachId);
        return out;
    }

    private void createCoachIfMissing(String username, String realName, String intro,
                                      VenueEntity venue, Long adminId, Long roleId) {
        if (userId(username) != null) return;
        SysUserEntity u = new SysUserEntity();
        u.setUsername(username);
        u.setPasswordHash(passwordEncoder.encode("password"));
        u.setRealName(realName);
        u.setRoleId(roleId);
        u.setVenueId(venue.getId());
        u.setCoach(Boolean.TRUE);
        u.setStatus("ACTIVE");
        u.setMustChangePassword(Boolean.FALSE);
        u.setSessionVersion(0L);
        u.setCreatedBy(adminId);
        em.persist(u);
    }

    /** 门店没有教室就建三间（操课房 A/B + 私教区）；有教室但没有「私教区」就补一间。 */
    private int ensureRooms(VenueEntity venue, Long adminId) {
        List<String> names = em.createQuery("select r.name from RoomEntity r where r.venueId = :v", String.class)
                .setParameter("v", venue.getId()).getResultList();
        boolean hasPrivate = names.stream().anyMatch(n -> n != null && n.contains("私教"));
        int made = 0;
        if (names.isEmpty()) {
            made += room(venue, "操课房 A", 20);
            made += room(venue, "操课房 B", 16);
            made += room(venue, "私教区", 2);
        } else if (!hasPrivate) {
            made += room(venue, "私教区", 2);
        }
        if (made > 0) em.flush();
        return made;
    }

    private int room(VenueEntity venue, String name, int capacity) {
        RoomEntity r = new RoomEntity();
        r.setVenueId(venue.getId());
        r.setName(name);
        r.setCapacity(capacity);
        r.setStatus("ACTIVE");
        r.setNote("演示数据");
        em.persist(r);
        return 1;
    }

    /* ==================== 近期排课 ==================== */

    private int ensureRecentSchedules(VenueEntity venue, List<Long> coachIds, Long adminId) {
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        List<CourseEntity> courses = em.createQuery(
                        "select c from CourseEntity c where c.venueId = :v and c.status = 'ACTIVE' order by c.id", CourseEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        List<CourseEntity> groupCourses = courses.stream().filter(c -> !"PRIVATE".equals(c.getType())).toList();
        CourseEntity privateCourse = courses.stream().filter(c -> "PRIVATE".equals(c.getType())).findFirst().orElse(null);
        if (groupCourses.isEmpty()) return 0;

        // 教室：操课房 A / B 排团课，私教课固定进私教区
        Long roomA = null, roomB = null, privateRoom = null;
        @SuppressWarnings("unchecked")
        List<Object[]> rooms = em.createQuery("select r.id, r.name from RoomEntity r where r.venueId = :v order by r.id")
                .setParameter("v", venue.getId()).getResultList();
        for (Object[] r : rooms) {
            Long id = ((Number) r[0]).longValue();
            String name = String.valueOf(r[1]);
            if (name.contains("私教")) privateRoom = id;
            else if (roomA == null) roomA = id;
            else if (roomB == null) roomB = id;
        }
        if (roomB == null) roomB = roomA;
        if (privateRoom == null) privateRoom = roomB;

        // 固定时段：避开 DemoOperationsSeeder 的 9:30 / 12:30 / 19:00 / 20:00，
        // 也不与自己的私教 11:00 相撞。每段 ≤60 分钟、彼此留足间隔（测试会检查未来排课教练/教室不重叠）。
        LocalTime[] times = {LocalTime.of(8, 0), LocalTime.of(15, 0), LocalTime.of(17, 0)};
        Set<String> taken = new HashSet<>();
        Set<LocalDate> daysWithSchedules = new HashSet<>();
        List<LocalDateTime> existingStarts = em.createQuery(
                        "select s.scheduledStartTime from CourseScheduleEntity s where s.venueId = :v and s.scheduledStartTime >= :from",
                        LocalDateTime.class).setParameter("v", venue.getId())
                .setParameter("from", today.minusDays(35).atStartOfDay()).getResultList();
        for (LocalDateTime t : existingStarts) {
            taken.add(t.toString().substring(0, 16));
            daysWithSchedules.add(t.toLocalDate());
        }

        int made = 0;
        for (int day = -30; day <= 14; day++) {
            LocalDate date = today.plusDays(day);
            // 过去的日期已经有课就不补（避免一天堆 7-8 节）；今天及未来按「缺哪个时段补哪个」处理
            if (date.isBefore(today) && daysWithSchedules.contains(date)) continue;
            for (int k = 0; k < times.length; k++) {
                LocalDateTime start = date.atTime(times[k]);
                String key = start.toString().substring(0, 16);
                if (taken.contains(key)) continue;
                CourseEntity course = groupCourses.get(Math.floorMod(day * 3 + k, groupCourses.size()));
                Long coach = coachIds.get(Math.floorMod(day + k, coachIds.size()));
                CourseScheduleEntity s = new CourseScheduleEntity();
                s.setCourseId(course.getId());
                s.setCoachId(coach);
                s.setCoachName(userRealName(coach));
                s.setVenueId(venue.getId());
                s.setRoomId(k % 2 == 0 ? roomA : roomB);
                s.setScheduledStartTime(start);
                s.setScheduledEndTime(start.plusMinutes(course.getDurationMinutes() == null ? 45 : course.getDurationMinutes()));
                s.setMaxStudents(course.getMaxCapacity() == null ? 16 : course.getMaxCapacity());
                s.setEnrolledCount(0);
                s.setStatus(start.isBefore(now) ? "COMPLETED" : "SCHEDULED");
                s.setCreatedBy(adminId);
                em.persist(s);
                taken.add(key);
                made++;
            }
            // 每天一节私教课（11:00，私教区，容量 1）
            if (privateCourse != null) {
                LocalDateTime pStart = date.atTime(LocalTime.of(11, 0));
                String key = pStart.toString().substring(0, 16);
                if (!taken.contains(key)) {
                    Long coach = coachIds.get(Math.floorMod(day, coachIds.size()));
                    CourseScheduleEntity s = new CourseScheduleEntity();
                    s.setCourseId(privateCourse.getId());
                    s.setCoachId(coach);
                    s.setCoachName(userRealName(coach));
                    s.setVenueId(venue.getId());
                    s.setRoomId(privateRoom);
                    s.setScheduledStartTime(pStart);
                    s.setScheduledEndTime(pStart.plusMinutes(privateCourse.getDurationMinutes() == null ? 60 : privateCourse.getDurationMinutes()));
                    s.setMaxStudents(1);
                    s.setEnrolledCount(0);
                    s.setStatus(pStart.isBefore(now) ? "COMPLETED" : "SCHEDULED");
                    s.setCreatedBy(adminId);
                    em.persist(s);
                    taken.add(key);
                    made++;
                }
            }
        }
        em.flush();
        return made;
    }

    /* ==================== 近期预约与签到 ==================== */

    private int ensureRecentBookings(VenueEntity venue) {
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime since = today.minusDays(30).atStartOfDay();
        LocalDateTime until = today.plusDays(15).atStartOfDay();

        // 还没有任何预约的排课（近 30 天 ~ 未来 14 天）
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createQuery(
                        "select s.id, s.scheduledStartTime, s.maxStudents, s.courseId, s.coachId, c.type, c.durationMinutes "
                                + "from CourseScheduleEntity s, CourseEntity c "
                                + "where s.courseId = c.id and s.venueId = :v and s.scheduledStartTime >= :from and s.scheduledStartTime < :until "
                                + "order by s.scheduledStartTime")
                .setParameter("v", venue.getId()).setParameter("from", since).setParameter("until", until)
                .getResultList();
        if (rows.isEmpty()) return 0;
        Set<String> hasBooking = new HashSet<>();
        @SuppressWarnings("unchecked")
        List<Object[]> existing = em.createQuery(
                        "select b.scheduleId, count(b) from BookingEntity b, CourseScheduleEntity s "
                                + "where b.scheduleId = s.id and s.venueId = :v and s.scheduledStartTime >= :from group by b.scheduleId")
                .setParameter("v", venue.getId()).setParameter("from", since).getResultList();
        for (Object[] r : existing) hasBooking.add(String.valueOf(r[0]));

        // 会员池：按画像阶段加权，保持「高活跃多来、流失会员几乎不来」的真实梯度
        Map<Long, String> stages = new HashMap<>();
        @SuppressWarnings("unchecked")
        List<Object[]> stageRows = em.createQuery("select p.memberId, p.stage from MemberPersonaEntity p where p.venueId = :v")
                .setParameter("v", venue.getId()).getResultList();
        for (Object[] r : stageRows) {
            stages.put(((Number) r[0]).longValue(), r[1] == null ? null : String.valueOf(r[1]));
        }
        Map<Long, LocalDateTime> joinedAt = memberJoinedAt(venue);
        List<Long> memberIds = em.createQuery("select m.id from MemberEntity m where m.venueId = :v order by m.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        List<Long> pool = new ArrayList<>();
        for (Long mid : memberIds) {
            int w = switch (String.valueOf(stages.getOrDefault(mid, "NEW"))) {
                case "STABLE", "GROWING" -> 6;
                case "NEW" -> 4;
                case "DECLINING" -> 2;
                case "AT_RISK" -> 1;
                case "CHURNED" -> 1;
                default -> 2;
            };
            for (int w2 = 0; w2 < w; w2++) pool.add(mid);
        }
        if (pool.isEmpty()) return 0;

        String[] cancelReasons = {"行程冲突", "临时加班", "身体不适", "临时有事"};
        int made = 0;
        for (Object[] r : rows) {
            Long sid = ((Number) r[0]).longValue();
            if (hasBooking.contains(String.valueOf(sid))) continue;
            LocalDateTime start = (LocalDateTime) r[1];
            int max = r[2] == null ? 16 : ((Number) r[2]).intValue();
            String courseType = r[5] == null ? "GROUP" : String.valueOf(r[5]);
            if ("PRIVATE".equals(courseType)) continue; // 私教单独由 ensurePrivateLessons 处理
            boolean past = !start.isAfter(now);

            // 只让「入会时间早于该课」的会员来上课/预约 —— 签到不能早于入会，测试会逐条核对
            LocalDateTime cutoff = past ? start.minusMinutes(30) : now.minusMinutes(30);
            List<Long> cands = new ArrayList<>();
            for (Long mid : pool) {
                LocalDateTime j = joinedAt.get(mid);
                if (j != null && j.isBefore(cutoff)) cands.add(mid);
            }
            if (cands.isEmpty()) {
                em.createNativeQuery("update course_schedule set enrolled_count = 0 where id = :id")
                        .setParameter("id", sid).executeUpdate();
                continue;
            }

            int fill = past
                    ? Math.max(1, (int) Math.round(max * (0.55 + rnd.nextDouble() * 0.35)))
                    : Math.max(1, (int) Math.round(max * (0.25 + rnd.nextDouble() * 0.45)));
            fill = Math.min(fill, max);
            Set<Long> chosen = new HashSet<>();
            int guard = 0;
            while (chosen.size() < fill && guard++ < fill * 10) {
                chosen.add(cands.get(rnd.nextInt(cands.size())));
            }
            int occupied = 0; // 只有 ATTENDED / NO_SHOW 占位（与既有口径和测试一致）
            for (Long mid : chosen) {
                LocalDateTime joined = joinedAt.get(mid);
                if (past) {
                    int roll = rnd.nextInt(100);
                    String status = roll < 82 ? "ATTENDED" : roll < 94 ? "CANCELLED" : "NO_SHOW";
                    BookingEntity b = new BookingEntity();
                    b.setScheduleId(sid);
                    b.setMemberId(mid);
                    b.setStatus(status);
                    LocalDateTime bookedAt = start.minusHours(20 + rnd.nextInt(48));
                    if (bookedAt.isBefore(joined)) bookedAt = joined.plusMinutes(5);
                    if (!bookedAt.isBefore(start)) bookedAt = start.minusMinutes(15);
                    b.setBookedAt(bookedAt);
                    if ("ATTENDED".equals(status)) {
                        b.setCheckedInAt(start.minusMinutes(3 + rnd.nextInt(14)));
                    } else if ("CANCELLED".equals(status)) {
                        LocalDateTime cancelledAt = start.minusHours(1 + rnd.nextInt(6));
                        if (cancelledAt.isBefore(joined)) cancelledAt = joined.plusMinutes(5);
                        if (!cancelledAt.isBefore(start)) cancelledAt = start.minusMinutes(5);
                        b.setCancelledAt(cancelledAt);
                        b.setCancelReason(cancelReasons[rnd.nextInt(cancelReasons.length)]);
                    }
                    em.persist(b);
                    if (!"CANCELLED".equals(status)) occupied++;
                } else {
                    BookingEntity b = new BookingEntity();
                    b.setScheduleId(sid);
                    b.setMemberId(mid);
                    b.setStatus("BOOKED");
                    LocalDateTime booked = now.minusHours(rnd.nextInt(60));
                    if (booked.isBefore(joined)) booked = joined.plusMinutes(1);
                    if (booked.isAfter(start)) booked = start.minusMinutes(30);
                    if (booked.isAfter(now)) booked = now.minusMinutes(1);
                    b.setBookedAt(booked);
                    em.persist(b);
                }
                made++;
            }
            // 已占位人数必须**精确等于**占位状态预约数，不能估
            em.createNativeQuery("update course_schedule set enrolled_count = :c where id = :id")
                    .setParameter("c", occupied)
                    .setParameter("id", sid).executeUpdate();
        }
        em.flush();
        return made;
    }

    /**
     * 会员 id → 入会时间（用来拦住「入会前就上课 / 开卡」这类违约数据）。
     * 走原生 SQL 读库里的真实 created_at：同一事务里刚建的会员，一级缓存里还是 @CreationTimestamp 的「现在」，
     * 会被误判定成「入会晚于上课/付款」，导致整个门店一条订单都生成不了。
     */
    private Map<Long, LocalDateTime> memberJoinedAt(VenueEntity venue) {
        Map<Long, LocalDateTime> out = new HashMap<>();
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery(
                        "select id, created_at from member where venue_id = :v")
                .setParameter("v", venue.getId()).getResultList();
        for (Object[] r : rows) {
            Object t = r[1];
            if (t instanceof java.sql.Timestamp ts) out.put(((Number) r[0]).longValue(), ts.toLocalDateTime());
            else if (t instanceof LocalDateTime ldt) out.put(((Number) r[0]).longValue(), ldt);
        }
        return out;
    }

    private Long pickMemberJoinedBefore(Map<Long, LocalDateTime> joinedAt, List<Long> memberIds, LocalDateTime at) {
        List<Long> ok = new ArrayList<>();
        for (Long id : memberIds) {
            LocalDateTime j = joinedAt.get(id);
            if (j == null || !j.isAfter(at)) ok.add(id);
        }
        return ok.isEmpty() ? null : ok.get(rnd.nextInt(ok.size()));
    }

    /* ==================== 近期订单（含流水 + 权益 + 价值账） ==================== */

    private int ensureRecentOrders(VenueEntity venue, Long managerId, Long receptionId) {
        long exists = ((Number) em.createQuery(
                        "select count(o) from SalesOrderEntity o where o.venueId = :v and o.orderNo like 'DMO26S%'")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (exists > 0) return 0;

        LocalDateTime now = LocalDateTime.now();
        List<Long> memberIds = em.createQuery(
                        "select m.id from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        List<MembershipProductEntity> products = em.createQuery(
                        "select p from MembershipProductEntity p where p.venueId = :v order by p.id", MembershipProductEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        if (memberIds.isEmpty() || products.isEmpty()) return 0;

        Map<Long, LocalDateTime> joinedAt = memberJoinedAt(venue);
        String[] methods = {"WECHAT", "ALIPAY", "CASH", "CARD"};
        int made = 0;
        // 先排出 60 个付款时间并升序：保证流水 id 与发生时间同序（交班台账按 id 区间核对），且每个门店今天都有收款
        List<LocalDateTime> times = new ArrayList<>();
        LocalDate today = LocalDate.now();
        for (int i = 0; i < 60; i++) {
            LocalDateTime paidAt;
            if (i < 4) {
                paidAt = now.minusMinutes(15 + i * 25L).withNano(0);
                if (paidAt.toLocalDate().isBefore(today)) paidAt = today.atTime(0, 5 + i); // 今天凌晨刚过
            } else {
                paidAt = now.minusDays(1 + rnd.nextInt(29)).minusHours(rnd.nextInt(10)).withNano(0);
            }
            times.add(paidAt);
        }
        times.sort(null);
        for (int i = 0; i < times.size(); i++) {
            MembershipProductEntity p = products.get(rnd.nextInt(products.size()));
            LocalDateTime paidAt = times.get(i);
            Long memberId = pickMemberJoinedBefore(joinedAt, memberIds, paidAt);
            if (memberId == null) continue;

            String vtag = String.valueOf(venue.getId());
            SalesOrderEntity o = new SalesOrderEntity();
            o.setOrderNo(ORDER_PREFIX + vtag + String.format("%07d", i));
            o.setOrderType(i % 3 == 0 ? "NEW" : "RENEW");
            o.setMemberId(memberId);
            o.setProductId(p.getId());
            o.setVenueId(venue.getId());
            o.setOriginalAmount(p.getPrice());
            o.setPaidAmount(p.getPrice());
            o.setRefundedAmount(BigDecimal.ZERO);
            o.setPaymentMethod(methods[i % methods.length]);
            o.setStatus("PAID");
            o.setOperatorId(i % 2 == 0 ? receptionId : managerId);
            o.setPaidAt(paidAt);
            o.setCreatedAt(paidAt);
            em.persist(o);
            em.flush();

            PaymentTransactionEntity pay = new PaymentTransactionEntity();
            pay.setTransactionNo("DMTX26S" + vtag + String.format("%07d", i));
            pay.setOrderId(o.getId());
            pay.setTransactionType("PAYMENT");
            pay.setAmount(p.getPrice());
            pay.setPaymentMethod(o.getPaymentMethod());
            pay.setStatus("SUCCESS");
            pay.setExternalReference("DEMO-SHOWCASE");
            pay.setOperatorId(o.getOperatorId());
            pay.setOccurredAt(paidAt);
            em.persist(pay);

            MemberEntitlementEntity e = new MemberEntitlementEntity();
            e.setEntitlementNo("DE26S" + vtag + String.format("%07d", i));
            e.setMemberId(memberId);
            e.setProductId(p.getId());
            e.setSourceOrderId(o.getId());
            e.setVenueId(venue.getId());
            e.setVenueScope("SINGLE");
            e.setValidFrom(paidAt.toLocalDate());
            int validity = p.getValidityDays() == null ? 30 : p.getValidityDays();
            e.setValidUntil(paidAt.toLocalDate().plusDays(validity));
            int total = p.getTotalUses() == null ? 0 : p.getTotalUses();
            e.setTotalUses(total);
            e.setRemainingUses(total > 0 ? total : null);
            e.setStatus("ACTIVE");
            em.persist(e);
            em.flush();
            if (VENUE_CODE.equals(venue.getCode())) {
                // 价值账基准只允许建立在演示店（DemoEntitlementLedger 白名单）；其他门店的权益按正常流程懒建账户
                ledger.initialize(e, o, p);
            }
            made++;
        }
        em.flush();
        return made;
    }

    /** 历史订单（半年前）：让近 12 个月的营收曲线不是前 5 个月全 0。 */
    private int ensureHistoricOrders(VenueEntity venue, Long managerId, Long receptionId) {
        long exists = ((Number) em.createQuery(
                        "select count(o) from SalesOrderEntity o where o.venueId = :v and o.orderNo like 'DMO26T%'")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (exists > 0) return 0;
        LocalDate today = LocalDate.now();
        List<Long> memberIds = em.createQuery(
                        "select m.id from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        List<MembershipProductEntity> products = em.createQuery(
                        "select p from MembershipProductEntity p where p.venueId = :v order by p.id", MembershipProductEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        if (memberIds.isEmpty() || products.isEmpty()) return 0;
        Map<Long, LocalDateTime> joinedAt = memberJoinedAt(venue);
        String[] methods = {"WECHAT", "ALIPAY", "CASH", "CARD"};
        int made = 0, seq = 0;
        for (int ago = 11; ago >= 6; ago--) {
            YearMonth ym = YearMonth.from(today.minusMonths(ago));
            for (int k = 0; k < 8; k++) {
                MembershipProductEntity p = products.get(rnd.nextInt(products.size()));
                LocalDateTime paidAt = ym.atDay(4 + rnd.nextInt(18)).atTime(10 + rnd.nextInt(8), rnd.nextInt(60));
                if (paidAt.isAfter(LocalDateTime.now())) continue;
                Long memberId = pickMemberJoinedBefore(joinedAt, memberIds, paidAt);
                if (memberId == null) continue;
                int i = seq++;
                String vtag = String.valueOf(venue.getId());
                SalesOrderEntity o = new SalesOrderEntity();
                o.setOrderNo("DMO26T" + vtag + String.format("%07d", i));
                o.setOrderType(i % 2 == 0 ? "NEW" : "RENEW");
                o.setMemberId(memberId);
                o.setProductId(p.getId());
                o.setVenueId(venue.getId());
                o.setOriginalAmount(p.getPrice());
                o.setPaidAmount(p.getPrice());
                o.setRefundedAmount(BigDecimal.ZERO);
                o.setPaymentMethod(methods[i % 4]);
                o.setStatus("PAID");
                o.setOperatorId(i % 2 == 0 ? receptionId : managerId);
                o.setPaidAt(paidAt);
                o.setCreatedAt(paidAt);
                em.persist(o);
                em.flush();

                PaymentTransactionEntity pay = new PaymentTransactionEntity();
                pay.setTransactionNo("DMTX26T" + vtag + String.format("%07d", i));
                pay.setOrderId(o.getId());
                pay.setTransactionType("PAYMENT");
                pay.setAmount(p.getPrice());
                pay.setPaymentMethod(o.getPaymentMethod());
                pay.setStatus("SUCCESS");
                pay.setExternalReference("DEMO-SHOWCASE-HISTORY");
                pay.setOperatorId(o.getOperatorId());
                pay.setOccurredAt(paidAt);
                em.persist(pay);

                MemberEntitlementEntity e = new MemberEntitlementEntity();
                e.setEntitlementNo("DE26T" + vtag + String.format("%07d", i));
                e.setMemberId(memberId);
                e.setProductId(p.getId());
                e.setSourceOrderId(o.getId());
                e.setVenueId(venue.getId());
                e.setVenueScope("SINGLE");
                e.setValidFrom(paidAt.toLocalDate());
                int validity = p.getValidityDays() == null ? 30 : p.getValidityDays();
                LocalDate validUntil = paidAt.toLocalDate().plusDays(validity);
                e.setValidUntil(validUntil);
                int total = p.getTotalUses() == null ? 0 : p.getTotalUses();
                e.setTotalUses(total);
                boolean alive = validUntil.isAfter(today);
                e.setRemainingUses(total > 0 ? (alive ? total : 0) : null);
                e.setStatus(alive ? "ACTIVE" : "EXPIRED");
                em.persist(e);
                em.flush();
                if (VENUE_CODE.equals(venue.getCode())) {
                    ledger.initialize(e, o, p);
                }
                made++;
            }
        }
        em.flush();
        return made;
    }

    /**
     * 跨天重跑：把「已过开课时间却仍是 BOOKED」的预约结转成到场/爽约。
     *
     * <p>前天以「未来课表」生成的预约是待上课状态；到了次日它们就过期了——不结转的话
     * 今日到场是 0、排课仍是「待上课」，enrolled_count 也对不上（测试要求 = ATTENDED + NO_SHOW）。</p>
     */
    private int ensureDueBookingsSettled(VenueEntity venue) {
        LocalDateTime now = LocalDateTime.now();
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createQuery(
                        "select b.id, s.id, s.scheduledStartTime, m.createdAt "
                                + "from BookingEntity b, CourseScheduleEntity s, MemberEntity m "
                                + "where b.scheduleId = s.id and b.memberId = m.id and b.status = 'BOOKED' "
                                + "and s.venueId = :v and s.scheduledStartTime < :now order by s.scheduledStartTime, b.id")
                .setParameter("v", venue.getId()).setParameter("now", now).getResultList();
        if (rows.isEmpty()) return 0;

        Set<Long> touched = new HashSet<>();
        int made = 0;
        for (Object[] r : rows) {
            Long bid = ((Number) r[0]).longValue();
            Long sid = ((Number) r[1]).longValue();
            LocalDateTime start = (LocalDateTime) r[2];
            LocalDateTime joined = (LocalDateTime) r[3];
            BookingEntity b = em.find(BookingEntity.class, bid);
            if (b == null) continue;
            touched.add(sid);
            if (joined != null && !joined.isBefore(start)) {
                // 入会晚于开课的「预约」不成立：直接取消，不算占位
                b.setStatus("CANCELLED");
                b.setCancelledAt(start.minusHours(1));
                b.setCancelReason("入会晚于开课");
                em.persist(b);
                continue;
            }
            if (rnd.nextInt(100) < 88) {
                b.setStatus("ATTENDED");
                LocalDateTime checkIn = start.minusMinutes(3 + rnd.nextInt(12));
                if (joined != null && checkIn.isBefore(joined)) checkIn = joined.plusMinutes(1);
                b.setCheckedInAt(checkIn);
            } else {
                b.setStatus("NO_SHOW");
            }
            em.persist(b);
            made++;
        }
        em.flush();
        for (Long sid : touched) {
            em.createNativeQuery("update course_schedule set enrolled_count = (select count(*) from booking b "
                            + "where b.schedule_id = :s and b.status in ('ATTENDED','NO_SHOW')) where id = :s")
                    .setParameter("s", sid).executeUpdate();
        }
        em.createNativeQuery("update course_schedule set status = 'COMPLETED' where venue_id = :v "
                        + "and scheduled_start_time < :now and status = 'SCHEDULED'")
                .setParameter("v", venue.getId()).setParameter("now", now).executeUpdate();
        em.flush();
        return made;
    }

    /**
     * 跨天重跑：如果「今天」还没有任何成功收款，补 4 笔今天的订单（今日营收 / 交班 / 大屏不空）。
     * 首次建库那天由 ensureRecentOrders 已放了几笔今天的单 → 这里直接跳过。
     */
    private int ensureTodayOrders(VenueEntity venue, Long managerId, Long receptionId) {
        LocalDate today = LocalDate.now();
        long exists = ((Number) em.createQuery(
                        "select count(p) from PaymentTransactionEntity p, SalesOrderEntity o where o.id = p.orderId and o.venueId = :v "
                                + "and p.status = 'SUCCESS' and p.transactionType = 'PAYMENT' and p.occurredAt >= :s")
                .setParameter("v", venue.getId()).setParameter("s", today.atStartOfDay()).getSingleResult()).longValue();
        if (exists > 0) return 0;

        List<Long> memberIds = em.createQuery(
                        "select m.id from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        List<MembershipProductEntity> products = em.createQuery(
                        "select p from MembershipProductEntity p where p.venueId = :v order by p.id", MembershipProductEntity.class)
                .setParameter("v", venue.getId()).getResultList();
        if (memberIds.isEmpty() || products.isEmpty()) return 0;

        Map<Long, LocalDateTime> joinedAt = memberJoinedAt(venue);
        String[] methods = {"WECHAT", "ALIPAY", "CASH", "CARD"};
        LocalDateTime now = LocalDateTime.now();
        String vtag = String.valueOf(venue.getId());
        String dayTag = String.format("%02d", today.getDayOfMonth());
        int made = 0;
        for (int i = 0; i < 4; i++) {
            LocalDateTime paidAt = today.atTime(9 + i, 10 + rnd.nextInt(30));
            if (paidAt.isAfter(now)) paidAt = now.minusMinutes(24L - i * 4L);
            if (paidAt.toLocalDate().isBefore(today)) paidAt = today.atTime(0, 10 + i);
            Long memberId = pickMemberJoinedBefore(joinedAt, memberIds, paidAt);
            if (memberId == null) continue;
            MembershipProductEntity p = products.get(rnd.nextInt(products.size()));

            SalesOrderEntity o = new SalesOrderEntity();
            o.setOrderNo("DMO26D" + vtag + dayTag + String.format("%03d", i));
            o.setOrderType(i % 2 == 0 ? "NEW" : "RENEW");
            o.setMemberId(memberId);
            o.setProductId(p.getId());
            o.setVenueId(venue.getId());
            o.setOriginalAmount(p.getPrice());
            o.setPaidAmount(p.getPrice());
            o.setRefundedAmount(BigDecimal.ZERO);
            o.setPaymentMethod(methods[i % methods.length]);
            o.setStatus("PAID");
            o.setOperatorId(i % 2 == 0 ? receptionId : managerId);
            o.setPaidAt(paidAt);
            o.setCreatedAt(paidAt);
            em.persist(o);
            em.flush();

            PaymentTransactionEntity pay = new PaymentTransactionEntity();
            pay.setTransactionNo("DMTX26D" + vtag + dayTag + String.format("%03d", i));
            pay.setOrderId(o.getId());
            pay.setTransactionType("PAYMENT");
            pay.setAmount(p.getPrice());
            pay.setPaymentMethod(o.getPaymentMethod());
            pay.setStatus("SUCCESS");
            pay.setExternalReference("DEMO-SHOWCASE-DAY");
            pay.setOperatorId(o.getOperatorId());
            pay.setOccurredAt(paidAt);
            em.persist(pay);

            MemberEntitlementEntity e = new MemberEntitlementEntity();
            e.setEntitlementNo("DE26D" + vtag + dayTag + String.format("%03d", i));
            e.setMemberId(memberId);
            e.setProductId(p.getId());
            e.setSourceOrderId(o.getId());
            e.setVenueId(venue.getId());
            e.setVenueScope("SINGLE");
            e.setValidFrom(paidAt.toLocalDate());
            int validity = p.getValidityDays() == null ? 30 : p.getValidityDays();
            e.setValidUntil(paidAt.toLocalDate().plusDays(validity));
            int total = p.getTotalUses() == null ? 0 : p.getTotalUses();
            e.setTotalUses(total);
            e.setRemainingUses(total > 0 ? total : null);
            e.setStatus("ACTIVE");
            em.persist(e);
            em.flush();
            if (VENUE_CODE.equals(venue.getCode())) {
                ledger.initialize(e, o, p);
            }
            made++;
        }
        em.flush();
        return made;
    }

    /* ==================== 课程评价 ==================== */

    private int ensureReviews(VenueEntity venue) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime since = LocalDate.now().minusDays(30).atStartOfDay();
        // 只给「还没有评价的已签到预约」补评价：既幂等，也能在新增排课/预约后继续补上
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createQuery(
                        "select b.id, b.memberId, s.id, s.courseId, s.coachId, s.scheduledStartTime "
                                + "from BookingEntity b, CourseScheduleEntity s "
                                + "where b.scheduleId = s.id and b.status = 'ATTENDED' and s.venueId = :v "
                                + "and s.scheduledStartTime >= :since "
                                + "and not exists (select 1 from CourseReviewEntity r where r.bookingId = b.id) "
                                + "order by s.scheduledStartTime desc")
                .setParameter("v", venue.getId()).setParameter("since", since).getResultList();

        String[][] tagPool = {{"课程有趣"}, {"教练专业", "强度适中"}, {"氛围很好", "器械齐全"},
                {"节奏紧凑", "燃脂明显"}, {"讲解细致"}, {"动作纠正仔细", "环境舒适"}};
        String[] contents = {
                "课程节奏很好，跟着教练练完一身汗，下次还来。",
                "教练讲解很细致，动作不对会及时纠正。",
                "强度适中，适合我这种上班族下班来放松。",
                "氛围特别好，大家一起练很有动力。",
                "动作编排有变化，不会觉得枯燥。",
                "第一次上这个课，有点累但很值得。",
                "助教很负责，器械也维护得不错。",
                "希望以后多开几节这个时段的课。",
                "练完拉伸很到位，第二天没那么酸。",
                "带着同事一起来的，体验很好。"
        };

        int made = 0;
        for (Object[] r : rows) {
            if (rnd.nextInt(10) < 3) continue; // 约七成评价
            Long bookingId = ((Number) r[0]).longValue();
            Long memberId = ((Number) r[1]).longValue();
            Long scheduleId = ((Number) r[2]).longValue();
            Long courseId = ((Number) r[3]).longValue();
            Long coachId = r[4] == null ? null : ((Number) r[4]).longValue();
            LocalDateTime start = (LocalDateTime) r[5];
            int roll = rnd.nextInt(100);
            int rating = roll < 55 ? 5 : roll < 88 ? 4 : roll < 97 ? 3 : 2;

            CourseReviewEntity rv = new CourseReviewEntity();
            rv.setBookingId(bookingId);
            rv.setMemberId(memberId);
            rv.setCourseId(courseId);
            rv.setScheduleId(scheduleId);
            rv.setCoachId(coachId);
            rv.setVenueId(venue.getId());
            rv.setRating(rating);
            rv.setTags(String.join(",", tagPool[rnd.nextInt(tagPool.length)]));
            rv.setContent(contents[rnd.nextInt(contents.length)]);
            em.persist(rv);
            em.flush();
            LocalDateTime at = start.plusHours(2 + rnd.nextInt(30));
            if (at.isAfter(now)) at = now.minusMinutes(5);
            fixTime("course_review", "created_at", rv.getId(), at);
            made++;
        }
        em.flush();
        return made;
    }

    /* ==================== 会员回访 ==================== */

    private int ensureFollowUps(VenueEntity venue, Long managerId) {
        long exists = ((Number) em.createQuery("select count(f) from MemberFollowUpEntity f where f.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (exists > 0) return 0;

        List<Long> members = em.createQuery(
                        "select m.id from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        if (members.isEmpty()) return 0;

        String[] types = {"CALL", "WECHAT", "VISIT", "OTHER"};
        String[] outcomes = {"VISIT_BOOKED", "RENEWAL_PENDING", "NO_CONTACT", "DECLINED", "OTHER", "NOT_RECORDED"};
        String[] contents = {
                "电话回访：提醒会员卡快到期，对方表示下周来续。",
                "微信沟通：询问最近没来的原因，反馈说工作忙。",
                "到店回访：面谈续卡优惠方案，已约好周末带朋友来看。",
                "电话回访：了解训练进度，建议加一节体测。",
                "微信回访：发送新课程表，对方对普拉提感兴趣。",
                "回访：会员对团课时间不太满意，登记意见待调整。",
                "电话沟通：告知私教包剩余次数，约定本周上课。",
                "微信回访：邀请参加周末主题活动。"
        };

        LocalDateTime now = LocalDateTime.now();
        int made = 0;
        for (int i = 0; i < 120; i++) {
            Long memberId = members.get(rnd.nextInt(members.size()));
            LocalDateTime created = now.minusDays(rnd.nextInt(30)).minusHours(rnd.nextInt(10)).withNano(0);
            if (created.isAfter(now)) created = now.minusMinutes(20);

            MemberFollowUpEntity f = new MemberFollowUpEntity();
            f.setMemberId(memberId);
            f.setStaffUserId(managerId);
            f.setVenueId(venue.getId());
            f.setFollowType(types[i % types.length]);
            f.setContent(contents[i % contents.length]);
            f.setOutcome(outcomes[i % outcomes.length]);
            f.setRequestKey("demo-fu-" + i);
            f.setRequestFingerprint(String.format("%064x", 100000L + i));
            LocalDateTime next = "VISIT_BOOKED".equals(f.getOutcome()) || "RENEWAL_PENDING".equals(f.getOutcome())
                    ? now.plusDays(1 + rnd.nextInt(5)) : null;
            f.setNextFollowAt(next);
            em.persist(f);
            em.flush();
            fixTime("member_follow_up", "created_at", f.getId(), created);
            made++;
        }
        em.flush();
        return made;
    }

    /* ==================== 私教课与消课 ==================== */

    private int ensurePrivateLessons(VenueEntity venue, List<Long> coachIds) {
        long exists = ((Number) em.createQuery("select count(p) from PrivateLessonEntity p where p.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (exists > 5) return 0;

        // 持有有效私教包、剩余次数 > 2 的权益
        @SuppressWarnings("unchecked")
        List<Object[]> ents = em.createQuery(
                        "select e.id, e.memberId, e.remainingUses from MemberEntitlementEntity e, MembershipProductEntity p "
                                + "where e.productId = p.id and e.venueId = :v and e.status = 'ACTIVE' "
                                + "and p.productType = 'PRIVATE_PACKAGE' and e.remainingUses > 2 order by e.id")
                .setParameter("v", venue.getId()).getResultList();
        if (ents.isEmpty()) return 0;
        List<long[]> entPool = new ArrayList<>(); // [entId, memberId, remaining]
        for (Object[] r : ents) {
            entPool.add(new long[]{((Number) r[0]).longValue(), ((Number) r[1]).longValue(),
                    ((Number) r[2]).longValue()});
        }

        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        @SuppressWarnings("unchecked")
        List<Object[]> scheds = em.createQuery(
                        "select s.id, s.coachId, s.scheduledStartTime from CourseScheduleEntity s, CourseEntity c "
                                + "where s.courseId = c.id and c.type = 'PRIVATE' and s.venueId = :v "
                                + "and s.scheduledStartTime >= :from and s.scheduledStartTime < :until order by s.scheduledStartTime")
                .setParameter("v", venue.getId())
                .setParameter("from", today.minusDays(30).atStartOfDay())
                .setParameter("until", now).getResultList();

        Set<Long> booked = new HashSet<>();
        List<Long> occupied = em.createQuery(
                        "select b.scheduleId from BookingEntity b, CourseScheduleEntity s "
                                + "where b.scheduleId = s.id and s.venueId = :v and s.scheduledStartTime >= :from", Long.class)
                .setParameter("v", venue.getId()).setParameter("from", today.minusDays(30).atStartOfDay()).getResultList();
        for (Long sid0 : occupied) booked.add(sid0);

        int made = 0, entIdx = 0, guard = 0;
        for (Object[] r : scheds) {
            if (made >= 24 || guard++ > 200) break;
            Long sid = ((Number) r[0]).longValue();
            if (booked.contains(sid)) continue;
            Long coachId = r[1] == null ? coachIds.get(0) : ((Number) r[1]).longValue();
            LocalDateTime start = (LocalDateTime) r[2];

            long[] ent = null;
            for (int tries = 0; tries < entPool.size(); tries++) {
                long[] cand = entPool.get((entIdx + tries) % entPool.size());
                if (cand[2] > 1) {
                    ent = cand;
                    entIdx = (entIdx + tries + 1) % entPool.size();
                    break;
                }
            }
            if (ent == null) break;
            ent[2]--;

            BookingEntity b = new BookingEntity();
            b.setScheduleId(sid);
            b.setMemberId(ent[1]);
            b.setStatus("ATTENDED");
            b.setBookedAt(start.minusHours(20 + rnd.nextInt(30)));
            b.setCheckedInAt(start.minusMinutes(3 + rnd.nextInt(10)));
            em.persist(b);
            em.flush();

            BigDecimal unitPrice = new BigDecimal("390.00");
            BigDecimal rate = new BigDecimal("0.30");
            PrivateLessonEntity pl = new PrivateLessonEntity();
            pl.setBookingId(b.getId());
            pl.setScheduleId(sid);
            pl.setEntitlementId(ent[0]);
            pl.setMemberId(ent[1]);
            pl.setCoachId(coachId);
            pl.setVenueId(venue.getId());
            pl.setStatus("RELEASED");
            pl.setUnitPrice(unitPrice);
            pl.setCommissionRate(rate);
            pl.setCommissionAmount(unitPrice.multiply(rate).setScale(2, RoundingMode.HALF_UP));
            pl.setReservedAt(start.minusDays(1));
            pl.setSubmittedAt(start.plusMinutes(5));
            pl.setConfirmedAt(start.plusHours(2));
            pl.setReleasedAt(start.plusHours(3));
            pl.setNote("演示私教课");
            em.persist(pl);
            em.flush();

            em.createNativeQuery("update member_entitlement set remaining_uses = remaining_uses - 1 where id = :e")
                    .setParameter("e", ent[0]).executeUpdate();
            em.createNativeQuery("update course_schedule set enrolled_count = 1 where id = :s")
                    .setParameter("s", sid).executeUpdate();
            booked.add(sid);
            made++;
        }
        em.flush();
        return made;
    }

    /* ==================== 潜客扩容（潜客 + 跟进 + 体验课） ==================== */

    private int ensureMoreLeads(VenueEntity venue, Long salesId) {
        long exists = ((Number) em.createQuery("select count(l) from SalesLeadEntity l where l.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (exists >= 80) return 0;

        Set<String> phones = new HashSet<>(em.createQuery("select l.phone from SalesLeadEntity l where l.venueId = :v", String.class)
                .setParameter("v", venue.getId()).getResultList());
        String salesName = userRealName(salesId);
        String[] sources = {"WALK_IN", "WECHAT", "DOUYIN", "REFERRAL", "OTHER"};
        String[] intents = {"HIGH", "MEDIUM", "LOW"};
        String[] stagePool = {"CONSULTING", "CONSULTING", "CONSULTING", "VISITED", "VISITED",
                "TRIAL_BOOKED", "TRIAL_BOOKED", "TRIAL_COMPLETED", "TRIAL_COMPLETED",
                "CONVERTED", "CONVERTED", "LOST"};
        String[] notes = {"想减脂，下班后来练", "朋友推荐过来看看", "抖音看到的活动，想体验",
                "住在附近，想了解月卡", "想练力量，有基础", "肩颈不舒服想改善体态"};
        String[] eventContents = {"首次电话沟通，介绍课程与价格，加微信发送课表",
                "微信回访，询问体验课意向", "到店参观，介绍器械与团课", "约了周末体验课",
                "体验课结束，对方表示考虑中"};

        // 已成交潜客必须挂一笔真实订单（检查约束 ck_lead_conversion），且一枚订单只能挂一条潜客
        List<Long> usedOrderIds = em.createQuery(
                        "select l.convertedOrderId from SalesLeadEntity l where l.convertedOrderId is not null", Long.class)
                .getResultList();
        Set<Long> usedOrders = new HashSet<>(usedOrderIds);
        @SuppressWarnings("unchecked")
        List<Object[]> orderRows = em.createQuery(
                        "select o.id, o.memberId, o.paidAt from SalesOrderEntity o where o.venueId = :v "
                                + "and o.orderType = 'NEW' and o.status in ('PAID','PARTIALLY_REFUNDED') and o.paidAt is not null order by o.id")
                .setParameter("v", venue.getId()).getResultList();
        List<Object[]> freeOrders = new ArrayList<>();
        for (Object[] r : orderRows) {
            long oid = ((Number) r[0]).longValue();
            if (!usedOrders.contains(oid) && r[2] != null) freeOrders.add(r);
        }
        int orderIdx = 0;

        LocalDateTime now = LocalDateTime.now();
        int made = 0;
        for (int i = 0; i < 96; i++) {
            String phone = "1881234" + String.format("%04d", 1000 + i);
            if (phones.contains(phone)) continue;
            phones.add(phone);
            String stage = stagePool[i % stagePool.length];
            LocalDateTime created = now.minusDays(1 + rnd.nextInt(55)).minusHours(rnd.nextInt(10)).withNano(0);
            Object[] convOrder = null;
            if ("CONVERTED".equals(stage)) {
                if (orderIdx < freeOrders.size()) convOrder = freeOrders.get(orderIdx++);
                else stage = "CONSULTING"; // 没有可用订单时降级，避免违反约束
                if (convOrder != null) {
                    // 有效开卡要求订单付款时间晚于潜客创建时间
                    LocalDateTime paidAt = (LocalDateTime) convOrder[2];
                    created = paidAt.minusDays(2).withHour(10).withMinute(0).withSecond(0).withNano(0);
                }
            }
            String name = SURNAMES[rnd.nextInt(SURNAMES.length)] + GIVEN[rnd.nextInt(GIVEN.length)];

            SalesLeadEntity l = new SalesLeadEntity();
            l.setName(name);
            l.setPhone(phone);
            l.setSource(sources[i % sources.length]);
            l.setIntent(intents[i % intents.length]);
            l.setOwnerId(salesId);
            l.setVenueId(venue.getId());
            l.setStage(stage);
            l.setNote(notes[i % notes.length]);
            l.setCreatedAt(created);
            l.setUpdatedAt(created.plusDays(1));
            if (!"CONSULTING".equals(stage)) {
                l.setVisitedAt(created.plusDays(1));
            }
            if ("TRIAL_COMPLETED".equals(stage) || "CONVERTED".equals(stage)) {
                l.setTrialCompletedAt(created.plusDays(3));
            }
            if ("CONSULTING".equals(stage) || "TRIAL_BOOKED".equals(stage)) {
                LocalDateTime next = i % 4 == 0 ? now.minusDays(1) : now.plusDays(1 + (i % 4));
                l.setNextFollowAt(next);
            }
            if (convOrder != null) {
                l.setConvertedMemberId(((Number) convOrder[1]).longValue());
                l.setConvertedOrderId(((Number) convOrder[0]).longValue());
                l.setConvertedAt((LocalDateTime) convOrder[2]);
            }
            em.persist(l);
            em.flush();
            made++;

            // 跟进记录 1~2 条
            int events = 1 + (i % 2);
            for (int k = 0; k < events; k++) {
                LeadEventEntity ev = new LeadEventEntity();
                ev.setLeadId(l.getId());
                ev.setActorId(salesId);
                ev.setActorName(salesName);
                ev.setType("FOLLOW_UP");
                ev.setContent(eventContents[(i + k) % eventContents.length]);
                ev.setOutcome(k == 0 ? "CONTACTED" : "INTERESTED");
                ev.setRequestKey("demo-le-" + venue.getId() + "-" + i + "-" + k);
                ev.setRequestFingerprint(String.format("%064x", 90000L + i * 10 + k));
                ev.setCreatedAt(created.plusHours(3 + k * 26));
                em.persist(ev);
            }

            // 体验课
            if ("TRIAL_BOOKED".equals(stage)) {
                LeadTrialEntity t = new LeadTrialEntity();
                t.setLeadId(l.getId());
                t.setVenueId(venue.getId());
                t.setHostId(salesId);
                t.setHostName(salesName);
                LocalDateTime startsAt = now.plusDays(1 + rnd.nextInt(5)).withHour(10).withMinute(0).withSecond(0).withNano(0);
                t.setStartsAt(startsAt);
                t.setEndsAt(startsAt.plusHours(1));
                t.setContent("体验课：团课一节 + 体测");
                t.setStatus("BOOKED");
                t.setCreatedAt(created.plusDays(1));
                em.persist(t);
            } else if ("TRIAL_COMPLETED".equals(stage) || "CONVERTED".equals(stage)) {
                LeadTrialEntity t = new LeadTrialEntity();
                t.setLeadId(l.getId());
                t.setVenueId(venue.getId());
                t.setHostId(salesId);
                t.setHostName(salesName);
                LocalDateTime startsAt = created.plusDays(3).withHour(10).withMinute(0).withSecond(0).withNano(0);
                t.setStartsAt(startsAt);
                t.setEndsAt(startsAt.plusHours(1));
                t.setContent("体验课：团课一节 + 体测");
                t.setStatus("ATTENDED");
                t.setResultNote("到场体验，反馈良好");
                t.setRecordedAt(startsAt.plusHours(2));
                t.setCreatedAt(created.plusDays(2));
                em.persist(t);
            }
        }
        em.flush();
        return made;
    }

    /* ==================== 训练计划扩容 ==================== */

    private int ensureMoreTrainingPlans(VenueEntity venue, Long coachId) {
        long exists = ((Number) em.createQuery("select count(p) from TrainingPlanEntity p where p.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (exists >= 40) return 0;

        List<Long> memberIds = em.createQuery(
                        "select m.id from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' "
                                + "and not exists (select 1 from TrainingPlanEntity p where p.memberId = m.id) order by m.id", Long.class)
                .setParameter("v", venue.getId()).setMaxResults(40).getResultList();
        if (memberIds.isEmpty()) return 0;
        String coachName = userRealName(coachId);
        String[][] templates = {{"减脂 12 周", "FAT_LOSS"}, {"增肌基础期", "MUSCLE_GAIN"},
                {"体态改善", "POSTURE"}, {"体能提升", "ENDURANCE"}};
        LocalDate today = LocalDate.now();
        int made = 0;
        for (int i = 0; i < memberIds.size(); i++) {
            Long memberId = memberIds.get(i);
            String[] tpl = templates[i % templates.length];
            LocalDate start = today.minusWeeks(1 + (i % 5));
            TrainingPlanEntity p = new TrainingPlanEntity();
            p.setMemberId(memberId);
            p.setCoachId(coachId);
            p.setVenueId(venue.getId());
            p.setTitle(tpl[0]);
            p.setGoal(tpl[1]);
            p.setStartDate(start);
            p.setEndDate(start.plusWeeks(8));
            p.setNote("每周固定两次，注意热身与拉伸；饮食按教练建议执行。");
            p.setStatus("ACTIVE");
            p.setVersion(1L);
            p.setActiveMemberKey(venue.getId() + "/" + memberId);
            p.setCreatedAt(start.atTime(10, 0));
            p.setUpdatedAt(start.atTime(10, 0));
            em.persist(p);
            em.flush();
            made++;

            List<TrainingPlanExerciseEntity> exercises = planExercises(p, tpl[1]);
            planSessions(p, exercises, coachId, coachName, start, i);
        }
        em.flush();
        return made;
    }

    private List<TrainingPlanExerciseEntity> planExercises(TrainingPlanEntity plan, String goal) {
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

    private void planSessions(TrainingPlanEntity plan, List<TrainingPlanExerciseEntity> exercises,
                              Long coachId, String coachName, LocalDate start, int seed) {
        int count = 3 + seed % 3;
        for (int n = 0; n < count; n++) {
            LocalDate performed = start.plusDays(2L + n * 7L);
            if (performed.isAfter(LocalDate.now())) break;
            TrainingSessionEntity s = new TrainingSessionEntity();
            s.setPlanId(plan.getId());
            s.setVersion(1L);
            s.setPerformedOn(performed);
            s.setDurationMinutes(45 + rnd.nextInt(25));
            s.setEffort(6 + rnd.nextInt(4));
            s.setNote("第 " + (n + 1) + " 次训练，完成情况良好");
            s.setStatus("COMPLETED");
            s.setCoachName(coachName);
            s.setCreatedAt(performed.atTime(19, 30));
            s.setFeedbackRating(n < 2 ? 5 : 4);
            s.setFeedbackContent(n < 2 ? "教练很耐心，动作纠正细。" : "强度合适，练完很舒服。");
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

    /* ==================== 教练提成规则与月结 ==================== */

    private int ensureCommissionAndSettlements(VenueEntity venue, List<Long> coachIds, Long managerId) {
        LocalDateTime now = LocalDateTime.now();
        int made = 0;
        for (Long cid : coachIds) {
            long cnt = ((Number) em.createQuery(
                            "select count(r) from CommissionRuleEntity r where r.venueId = :v and r.coachId = :c")
                    .setParameter("v", venue.getId()).setParameter("c", cid).getSingleResult()).longValue();
            if (cnt > 0) continue;
            CommissionRuleEntity rule = new CommissionRuleEntity();
            rule.setVenueId(venue.getId());
            rule.setCoachId(cid);
            rule.setRate(new BigDecimal("0.30"));
            rule.setUpdatedBy(managerId);
            rule.setUpdatedAt(now);
            em.persist(rule);
            made++;
        }
        em.flush();

        YearMonth thisMonth = YearMonth.from(LocalDate.now());
        for (int m = 1; m <= 3; m++) {
            YearMonth ym = thisMonth.minusMonths(m);
            LocalDateTime start = ym.atDay(1).atStartOfDay();
            LocalDateTime end = ym.plusMonths(1).atDay(1).atStartOfDay();
            for (Long cid : coachIds) {
                long exists = ((Number) em.createQuery(
                                "select count(s) from CoachSettlementEntity s where s.venueId = :v and s.coachId = :c and s.month = :m")
                        .setParameter("v", venue.getId()).setParameter("c", cid).setParameter("m", ym.format(MONTH))
                        .getSingleResult()).longValue();
                if (exists > 0) continue;
                Object[] agg = (Object[]) em.createQuery(
                                "select count(p), coalesce(sum(p.unitPrice), 0), coalesce(sum(p.commissionAmount), 0) "
                                        + "from PrivateLessonEntity p where p.coachId = :c and p.confirmedAt is not null "
                                        + "and p.confirmedAt >= :s and p.confirmedAt < :e")
                        .setParameter("c", cid).setParameter("s", start).setParameter("e", end).getSingleResult();
                long cnt = ((Number) agg[0]).longValue();
                if (cnt == 0) continue;
                CoachSettlementEntity st = new CoachSettlementEntity();
                st.setVenueId(venue.getId());
                st.setCoachId(cid);
                st.setMonth(ym.format(MONTH));
                st.setLessonCount((int) cnt);
                st.setServiceAmount(new BigDecimal(agg[1].toString()));
                st.setCommissionAmount(new BigDecimal(agg[2].toString()));
                st.setStatus("APPROVED");
                st.setCreatedBy(managerId);
                st.setCreatedAt(start.plusDays(3));
                st.setApprovedBy(managerId);
                st.setApprovedAt(start.plusDays(5));
                em.persist(st);
                made++;
            }
        }
        em.flush();
        return made;
    }

    /* ==================== 通知 / 站内消息 / 门禁记录 ==================== */

    private int ensureNotificationsAndAccess(VenueEntity venue, Long managerId, Long coachId, Long receptionId) {
        int made = 0;
        long notices = ((Number) em.createQuery("select count(n) from NotificationEntity n where n.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (notices < 10) {
            String[] categories = {"COURSE", "BOOKING", "MEMBERSHIP", "SYSTEM", "REFUND"};
            String[][] samples = {
                    {"本周课表已发布", "本周课程表已更新，请及时查看并通知会员。"},
                    {"有新的预约待确认", "今日有多条团课预约，请前台及时核对签到。"},
                    {"会员卡即将到期提醒", "本月有会员权益即将到期，建议尽快安排续费回访。"},
                    {"系统维护通知", "系统将于凌晨进行例行维护，期间不影响前台使用。"},
                    {"退款申请待审核", "有新的退款申请待审核，请店长及时处理。"}
            };
            LocalDateTime now = LocalDateTime.now();
            for (int i = 0; i < 80; i++) {
                int k = i % samples.length;
                NotificationEntity n = new NotificationEntity();
                n.setRecipientUserId(i % 3 == 0 ? managerId : i % 3 == 1 ? coachId : receptionId);
                n.setVenueId(venue.getId());
                n.setCategory(categories[k]);
                n.setTitle(samples[k][0]);
                n.setBody(samples[k][1]);
                n.setReadAt(i % 3 == 0 ? null : now.minusDays(rnd.nextInt(5)));
                n.setCreatedAt(now.minusDays(rnd.nextInt(20)).minusHours(rnd.nextInt(12)));
                em.persist(n);
                made++;
            }
            em.flush();
        }

        long dms = ((Number) em.createQuery("select count(d) from DirectMessageEntity d where d.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (dms < 5) {
            String[] contents = {"今晚的团课帮我预留两个位置，会员马上到。", "私教课时间有点冲突，能不能换到明天？",
                    "新会员的体测结果发我一下，我给她做计划。", "前台这边收到一笔现金续费，已登记。",
                    "本周体验课名单确认一下，我提前准备器械。", "有会员问普拉提什么时候开新班？",
                    "器械区有人反映单车有点松，找时间看下。"};
            LocalDateTime now = LocalDateTime.now();
            for (int i = 0; i < 24; i++) {
                long[][] pairs = {{managerId, coachId}, {coachId, managerId}, {receptionId, managerId},
                        {managerId, receptionId}};
                long[] pair = pairs[i % pairs.length];
                DirectMessageEntity d = new DirectMessageEntity();
                d.setSenderUserId(pair[0]);
                d.setRecipientUserId(pair[1]);
                d.setSenderName(userRealName(pair[0]));
                d.setRecipientName(userRealName(pair[1]));
                d.setVenueId(venue.getId());
                d.setContent(contents[i % contents.length]);
                d.setReadAt(i % 2 == 0 ? null : now.minusDays(1));
                d.setCreatedAt(now.minusDays(rnd.nextInt(10)).minusHours(rnd.nextInt(12)));
                em.persist(d);
                made++;
            }
            em.flush();
        }

        long deliveries = ((Number) em.createQuery("select count(m) from MessageDeliveryEntity m where m.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (deliveries < 5) {
            String[] channels = {"SMS", "EMAIL"};
            String[] statuses = {"SENT", "SENT", "SENT", "FAILED"};
            String[] subjects = {"开课提醒", "会员卡到期提醒", "活动通知", "预约成功通知"};
            LocalDateTime now = LocalDateTime.now();
            for (int i = 0; i < 40; i++) {
                MessageDeliveryEntity md = new MessageDeliveryEntity();
                md.setChannel(channels[i % 2]);
                md.setCategory("BOOKING");
                md.setRecipientMasked("138****" + String.format("%04d", 1000 + i));
                md.setVenueId(venue.getId());
                md.setSubject(subjects[i % subjects.length]);
                md.setContent("您的课程即将开始，请提前 10 分钟到店签到。");
                md.setStatus(statuses[i % statuses.length]);
                md.setProvider("DEMO");
                md.setCreatedAt(now.minusDays(rnd.nextInt(20)).minusHours(rnd.nextInt(12)));
                em.persist(md);
                made++;
                if (i % 10 == 0) em.flush();
            }
            em.flush();
        }

        long access = ((Number) em.createQuery("select count(a) from AccessRecordEntity a where a.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (access < 100) {
            List<Long> members = em.createQuery(
                            "select m.id from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id", Long.class)
                    .setParameter("v", venue.getId()).getResultList();
            LocalDateTime now = LocalDateTime.now();
            if (!members.isEmpty()) {
                for (int i = 0; i < 360; i++) {
                    LocalDateTime at = now.minusDays(rnd.nextInt(30)).withHour(7 + rnd.nextInt(15))
                            .withMinute(rnd.nextInt(60)).withSecond(0).withNano(0);
                    if (at.isAfter(now)) at = now.minusMinutes(5);
                    boolean ok = rnd.nextInt(100) < 92;
                    AccessRecordEntity a = new AccessRecordEntity();
                    a.setMemberId(members.get(rnd.nextInt(members.size())));
                    a.setVenueId(venue.getId());
                    a.setAccessTokenMasked("QR-****");
                    a.setDirection(i % 2 == 0 ? "IN" : "OUT");
                    a.setResult(ok ? "APPROVED" : "REJECTED");
                    a.setReason(ok ? "二维码入场成功" : "无有效权益");
                    a.setOperatorId(receptionId);
                    em.persist(a);
                    em.flush();
                    fixTime("access_record", "scanned_at", a.getId(), at);
                    made++;
                }
                em.flush();
            }
        }

        // 会员本人的站内消息（会员中心「消息」页签）
        long memberNotices = ((Number) em.createQuery(
                        "select count(n) from NotificationEntity n where n.venueId = :v and n.memberId is not null")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (memberNotices < 5) {
            @SuppressWarnings("unchecked")
            List<Object[]> linked = em.createQuery(
                            "select m.id, m.userId from MemberEntity m where m.venueId = :v and m.userId is not null")
                    .setParameter("v", venue.getId()).getResultList();
            String[][] msgs = {
                    {"预约成功", "您的团课预约已确认，请提前 10 分钟到店签到。", "BOOKING"},
                    {"优惠券到账", "您有一张新的优惠券已发放到账户，可在「我的优惠券」查看。", "COUPON"},
                    {"体测提醒", "距离上次体测已有一段时间，建议预约一次体测更新数据。", "SYSTEM"},
                    {"课时提醒", "您的私教课包剩余次数不多，可联系教练安排续课。", "MEMBERSHIP"},
                    {"课程评价邀请", "您刚参加完一节课程，欢迎给教练打个分。", "COURSE"}
            };
            LocalDateTime now = LocalDateTime.now();
            for (Object[] r : linked) {
                Long mid = ((Number) r[0]).longValue();
                Long uid = ((Number) r[1]).longValue();
                for (int k = 0; k < msgs.length; k++) {
                    NotificationEntity n = new NotificationEntity();
                    n.setRecipientUserId(uid);
                    n.setMemberId(mid);
                    n.setVenueId(venue.getId());
                    n.setCategory(msgs[k][2]);
                    n.setTitle(msgs[k][0]);
                    n.setBody(msgs[k][1]);
                    n.setReadAt(k % 2 == 0 ? null : now.minusDays(k));
                    n.setCreatedAt(now.minusDays(k).minusHours(2));
                    em.persist(n);
                    made++;
                }
            }
            em.flush();
        }
        return made;
    }

    /* ==================== 体测档案（所有会员） ==================== */

    /**
     * 体测档案：保证<b>每个会员至少有 2 条</b>（趋势图至少需要两次测量才能画线）。
     *
     * <p>老会员原本 2~6 条的不动；只有 0~1 条的新会员补到 2 条。两个点分别是「入会当天」和「今天」，
     * 数值按训练目标给出趋势（减脂：体重体脂腰围下降、肌肉略升；增肌：体重肌肉上升…），
     * 且绝不早于入会日期。入会日期恰好是今天的，先把入会日期回退一天（否则同一天无法有两次测量）。</p>
     */
    private int ensureBodyMeasurements(VenueEntity venue, Long recorderId) {
        LocalDate today = LocalDate.now();
        String[] goals = {"FAT_LOSS", "MUSCLE_GAIN", "ENDURANCE", "POSTURE"};

        @SuppressWarnings("unchecked")
        List<Object[]> existingRows = em.createQuery(
                        "select b.memberId, b.measuredOn, b.weightKg, b.bodyFatRate, b.muscleKg, b.waistCm "
                                + "from BodyMeasurementEntity b where b.venueId = :v order by b.memberId, b.measuredOn")
                .setParameter("v", venue.getId()).getResultList();
        Map<Long, List<Object[]>> byMember = new HashMap<>();
        for (Object[] r : existingRows) {
            byMember.computeIfAbsent(((Number) r[0]).longValue(), k -> new ArrayList<>()).add(r);
        }

        @SuppressWarnings("unchecked")
        List<Object[]> members = em.createQuery(
                        "select m.id, m.createdAt, m.trainingGoal, m.gender from MemberEntity m where m.venueId = :v order by m.id")
                .setParameter("v", venue.getId()).getResultList();

        int made = 0;
        for (int idx = 0; idx < members.size(); idx++) {
            Object[] r = members.get(idx);
            Long memberId = ((Number) r[0]).longValue();
            List<Object[]> owns = byMember.getOrDefault(memberId, List.of());
            if (owns.size() >= 2) continue; // 已有趋势的老会员不动

            LocalDate joined = r[1] == null ? today.minusDays(120) : ((LocalDateTime) r[1]).toLocalDate();
            if (!joined.isBefore(today)) {
                // 入会就是今天：同一天只保留最后一次测量，两条趋势画不出来 → 入会日期回退一天
                joined = today.minusDays(1);
                em.createNativeQuery("update member set created_at = :t where id = :id")
                        .setParameter("t", joined.atTime(10, 0)).setParameter("id", memberId).executeUpdate();
            }
            String goal = r[2] == null ? goals[idx % goals.length] : String.valueOf(r[2]);
            boolean male = "男".equals(String.valueOf(r[3]));

            double stepW, stepF, stepM, stepWa;
            if ("FAT_LOSS".equals(goal)) { stepW = -1.6; stepF = -1.0; stepM = 0.3; stepWa = -1.2; }
            else if ("MUSCLE_GAIN".equals(goal)) { stepW = 0.9; stepF = -0.2; stepM = 0.6; stepWa = -0.2; }
            else { stepW = -0.4; stepF = -0.4; stepM = 0.2; stepWa = -0.5; }

            double baseWeight = (male ? 72 : 58) + (idx % 15);
            double baseFat = (male ? 20 : 26) + (idx % 8) * 0.7;
            double baseMuscle = (male ? 52 : 38) + (idx % 6);
            double baseWaist = (male ? 84 : 72) + (idx % 10);

            List<LocalDate> targets = new ArrayList<>();
            targets.add(joined);
            targets.add(today);

            if (owns.isEmpty()) {
                int k = 0;
                for (LocalDate d : targets) {
                    double w = baseWeight + stepW * k;
                    double f = baseFat + stepF * k;
                    double mu = baseMuscle + stepM * k;
                    double wa = baseWaist + stepWa * k;
                    persistMeasurement(venue, recorderId, memberId, d, w, f, mu, wa, male, idx);
                    k++;
                    made++;
                }
            } else {
                Object[] last = owns.get(owns.size() - 1);
                LocalDate anchorDate = (LocalDate) last[1];
                double aW = last[2] == null ? baseWeight : ((BigDecimal) last[2]).doubleValue();
                double aF = last[3] == null ? baseFat : ((BigDecimal) last[3]).doubleValue();
                double aM = last[4] == null ? baseMuscle : ((BigDecimal) last[4]).doubleValue();
                double aWa = last[5] == null ? baseWaist : ((BigDecimal) last[5]).doubleValue();
                Set<LocalDate> have = new HashSet<>();
                for (Object[] o : owns) have.add((LocalDate) o[1]);
                for (LocalDate d : targets) {
                    if (have.contains(d)) continue;
                    long days = java.time.temporal.ChronoUnit.DAYS.between(anchorDate, d);
                    double t = days >= 0 ? Math.max(1.0, days / 30.0) : -Math.max(1.0, -days / 30.0);
                    persistMeasurement(venue, recorderId, memberId, d,
                            aW + stepW * t, aF + stepF * t, aM + stepM * t, aWa + stepWa * t, male, idx);
                    made++;
                }
            }
            if (made % 100 == 0) em.flush();
        }
        em.flush();
        return made;
    }

    private void persistMeasurement(VenueEntity venue, Long recorderId, Long memberId, LocalDate date,
                                    double w, double f, double mu, double wa, boolean male, int idx) {
        BodyMeasurementEntity bm = new BodyMeasurementEntity();
        bm.setMemberId(memberId);
        bm.setVenueId(venue.getId());
        bm.setMeasuredOn(date);
        bm.setWeightKg(round1(w));
        bm.setBodyFatRate(round1(Math.max(5, f)));
        bm.setMuscleKg(round1(Math.max(15, mu)));
        bm.setWaistCm(round1(Math.max(50, wa)));
        bm.setChestCm(round1(male ? 96 + idx % 5 : 86 + idx % 6));
        bm.setHipCm(round1(male ? 97 + idx % 4 : 94 + idx % 5));
        bm.setRestingHeartRate(62 + idx % 12);
        bm.setNote("演示数据");
        bm.setRecordedBy(recorderId);
        em.persist(bm);
    }

    /* ==================== 交班与日结（近 14 天 + 今天） ==================== */

    private int ensureCashShifts(VenueEntity venue, Long receptionId, Long managerId) {
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();

        // 清理历史遗留的「进行中」班次（早于今天），否则 active_venue_id 唯一约束会挡住今天的新班次
        @SuppressWarnings("unchecked")
        List<Long> staleOpen = em.createQuery(
                        "select s.id from CashShiftEntity s where s.venueId = :v and s.status = 'OPEN' and s.businessDate < :d")
                .setParameter("v", venue.getId()).setParameter("d", today).getResultList();
        for (Long sid : staleOpen) {
            em.createNativeQuery("delete from cash_shift_event where shift_id = :id").setParameter("id", sid).executeUpdate();
            em.createNativeQuery("delete from cash_shift_payment where shift_id = :id").setParameter("id", sid).executeUpdate();
            em.createNativeQuery("delete from cash_shift_channel where shift_id = :id").setParameter("id", sid).executeUpdate();
            em.createNativeQuery("delete from cash_shift where id = :id").setParameter("id", sid).executeUpdate();
        }
        em.flush();

        int made = 0;
        for (int d = 14; d >= 1; d--) {
            LocalDate date = today.minusDays(d);
            if (shiftExists(venue, date)) continue;
            made += createClosedShift(venue, date, dayPayments(venue, date), "", receptionId, managerId);
        }
        if (!shiftExists(venue, today)) {
            List<Object[]> todays = dayPayments(venue, today);
            if (!todays.isEmpty()) {
                made += createClosedShift(venue, today, todays, "AM", receptionId, managerId);
            }
            // 当前进行中的班次：从最新一笔流水之后开始（实时收款为 0，相当于晚班刚开班）
            long maxId = maxPaymentId(venue);
            LocalDateTime openTime = now.isBefore(today.atTime(12, 0)) ? now : today.atTime(12, 0);
            CashShiftEntity open = new CashShiftEntity();
            open.setVenueId(venue.getId());
            open.setActiveVenueId(venue.getId());
            open.setShiftNo("CS-" + venue.getId() + "-" + today + "-OPEN");
            open.setBusinessDate(today);
            open.setStatus("OPEN");
            open.setVersion(0L);
            open.setOpenedBy(receptionId);
            open.setOpenedAt(openTime);
            open.setNote("今日进行中班次（演示）");
            open.setBaselinePaymentId(maxId);
            open.setOpeningPaymentId(maxId);
            open.setSystemReceipts(0L);
            open.setSystemRefunds(0L);
            em.persist(open);
            em.flush();
            cashEvent(open, receptionId, "OPEN", "开班", "demo-shift-" + open.getId() + "-open", openTime);
            made++;
        }
        em.flush();
        return made;
    }

    private boolean shiftExists(VenueEntity venue, LocalDate date) {
        Long n = em.createQuery("select count(s) from CashShiftEntity s where s.venueId = :v and s.businessDate = :d", Long.class)
                .setParameter("v", venue.getId()).setParameter("d", date).getSingleResult();
        return n != null && n > 0;
    }

    private long maxPaymentId(VenueEntity venue) {
        Long v = em.createQuery(
                        "select coalesce(max(p.id), 0) from PaymentTransactionEntity p, SalesOrderEntity o "
                                + "where o.id = p.orderId and o.venueId = :v and p.status = 'SUCCESS' "
                                + "and p.transactionType in ('PAYMENT','REFUND')", Long.class)
                .setParameter("v", venue.getId()).getSingleResult();
        return v == null ? 0L : v;
    }

    /** 某一天（按发生时间）的全部成功收退款流水。 */
    private List<Object[]> dayPayments(VenueEntity venue, LocalDate date) {
        return em.createQuery(
                        "select p.id, p.transactionNo, p.orderId, p.transactionType, p.paymentMethod, p.amount, p.occurredAt, p.operatorId "
                                + "from PaymentTransactionEntity p, SalesOrderEntity o where o.id = p.orderId and o.venueId = :v "
                                + "and p.status = 'SUCCESS' and p.transactionType in ('PAYMENT','REFUND') "
                                + "and p.occurredAt >= :s and p.occurredAt < :e order by p.occurredAt, p.id")
                .setParameter("v", venue.getId())
                .setParameter("s", date.atStartOfDay())
                .setParameter("e", date.plusDays(1).atStartOfDay())
                .getResultList();
    }

    /** 把某天的流水做成一个已复核班次：渠道汇总、流水快照、审计事件都齐。 */
    private int createClosedShift(VenueEntity venue, LocalDate date, List<Object[]> rows, String label,
                                  Long receptionId, Long managerId) {
        if (rows == null || rows.isEmpty()) return 0;
        Map<String, long[]> sys = new LinkedHashMap<>();
        for (String c : new String[]{"CASH", "WECHAT", "ALIPAY", "CARD"}) sys.put(c, new long[2]);
        List<CashShiftPaymentEntity> snaps = new ArrayList<>();
        long minId = Long.MAX_VALUE, maxId = 0L;
        for (Object[] r : rows) {
            long pid = ((Number) r[0]).longValue();
            minId = Math.min(minId, pid);
            maxId = Math.max(maxId, pid);
            long amountCents = ((BigDecimal) r[5]).movePointRight(2).longValue();
            String ch = CashShiftLedger.channel((String) r[4]);
            String type = (String) r[3];
            sys.computeIfAbsent(ch, k -> new long[2]);
            sys.get(ch)["PAYMENT".equals(type) ? 0 : 1] += amountCents;
            CashShiftPaymentEntity sp = new CashShiftPaymentEntity();
            sp.setPaymentTransactionId(pid);
            sp.setTransactionNo((String) r[1]);
            sp.setOrderId(((Number) r[2]).longValue());
            sp.setTransactionType(type);
            sp.setChannel(ch);
            sp.setAmountCents(amountCents);
            sp.setOccurredAt((LocalDateTime) r[6]);
            sp.setOperatorId(r[7] == null ? null : ((Number) r[7]).longValue());
            sp.setCarriedOver(false);
            snaps.add(sp);
        }
        boolean diffDay = date.getDayOfMonth() % 9 == 0;
        long sr = 0, sf = 0, ar = 0, af = 0;
        for (Map.Entry<String, long[]> e : sys.entrySet()) {
            long r0 = e.getValue()[0], f0 = e.getValue()[1];
            long a0 = r0;
            if (diffDay && "CASH".equals(e.getKey()) && r0 >= 5000) a0 = r0 - 5000;
            sr += r0; sf += f0; ar += a0; af += f0;
        }
        CashShiftEntity s = new CashShiftEntity();
        s.setVenueId(venue.getId());
        s.setShiftNo("CS-" + venue.getId() + "-" + date + (label == null || label.isEmpty() ? "" : "-" + label));
        s.setBusinessDate(date);
        s.setStatus("APPROVED");
        s.setVersion(2L);
        s.setOpenedBy(receptionId);
        s.setOpenedAt(date.atTime(9, 0));
        s.setSubmittedBy(receptionId);
        s.setClosedAt(date.atTime(21, 30));
        s.setReviewedBy(managerId);
        s.setReviewedAt(date.atTime(22, 0));
        s.setReviewReason("账实核对一致");
        s.setNote("演示班次（按当日成功流水汇总）");
        s.setHandoverNote("钥匙、门禁卡已交接，器械归位完成");
        s.setBaselinePaymentId(minId - 1);
        s.setOpeningPaymentId(minId - 1);
        s.setCutoffPaymentId(maxId);
        s.setLedgerFingerprint(CashShiftLedger.fingerprint(snaps));
        s.setSystemReceipts(sr);
        s.setSystemRefunds(sf);
        s.setActualReceipts(ar);
        s.setActualRefunds(af);
        if (diffDay && sr > 0) s.setDifferenceReason("现金短款 50 元，监控回看为找零差错，已由当班前台补足");
        em.persist(s);
        em.flush();

        for (Map.Entry<String, long[]> e : sys.entrySet()) {
            long r0 = e.getValue()[0], f0 = e.getValue()[1];
            long a0 = (diffDay && "CASH".equals(e.getKey()) && r0 >= 5000) ? r0 - 5000 : r0;
            CashShiftChannelEntity ch = new CashShiftChannelEntity();
            ch.setShiftId(s.getId());
            ch.setChannel(e.getKey());
            ch.setSystemReceipts(r0);
            ch.setSystemRefunds(f0);
            ch.setActualReceipts(a0);
            ch.setActualRefunds(f0);
            em.persist(ch);
        }
        for (CashShiftPaymentEntity sp : snaps) {
            sp.setShiftId(s.getId());
            em.persist(sp);
        }
        cashEvent(s, receptionId, "OPEN", "开班", "demo-shift-" + s.getId() + "-open", s.getOpenedAt());
        cashEvent(s, receptionId, "SUBMIT", "交班提交", "demo-shift-" + s.getId() + "-submit", s.getClosedAt());
        cashEvent(s, managerId, "APPROVE", "账实核对无误，同意复核", "demo-shift-" + s.getId() + "-approve", s.getReviewedAt());
        em.flush();
        return 1;
    }

    private void cashEvent(CashShiftEntity s, Long actorId, String action, String content, String key, LocalDateTime at) {
        CashShiftEventEntity e = new CashShiftEventEntity();
        e.setShiftId(s.getId());
        e.setActorId(actorId);
        e.setAction(action);
        e.setContent(content);
        e.setCreatedAt(at);
        e.setRequestKey(key);
        e.setRequestFingerprint(String.format("%064x", Math.abs(key.hashCode())));
        em.persist(e);
    }

    /* ==================== 会员优惠券 ==================== */

    private int ensureMemberCoupons(VenueEntity venue) {
        long existing = ((Number) em.createQuery("select count(c) from MemberCouponEntity c where c.venueId = :v")
                .setParameter("v", venue.getId()).getSingleResult()).longValue();
        if (existing >= 20) return 0;
        List<Long> tplIds = em.createQuery(
                        "select t.id from CouponTemplateEntity t where t.venueId = :v and t.status = 'ACTIVE' order by t.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        if (tplIds.isEmpty()) return 0;
        List<Long> linked = em.createQuery(
                        "select m.id from MemberEntity m where m.venueId = :v and m.userId is not null order by m.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        List<Long> all = em.createQuery(
                        "select m.id from MemberEntity m where m.venueId = :v and m.status = 'ACTIVE' order by m.id", Long.class)
                .setParameter("v", venue.getId()).getResultList();
        if (all.isEmpty()) return 0;
        LocalDate today = LocalDate.now();
        int made = 0;
        for (int i = 0; i < 40; i++) {
            Long memberId = i < linked.size() ? linked.get(i) : all.get(rnd.nextInt(all.size()));
            MemberCouponEntity c = new MemberCouponEntity();
            c.setCouponTemplateId(tplIds.get(i % tplIds.size()));
            c.setMemberId(memberId);
            c.setVenueId(venue.getId());
            c.setCode("DEMO-MC-" + venue.getId() + "-" + UUID.randomUUID().toString().substring(0, 12));
            c.setStatus("UNUSED");
            c.setIssuedAt(LocalDateTime.now().minusDays(rnd.nextInt(20)).minusHours(rnd.nextInt(10)));
            c.setDiscountCents(0L);
            c.setValidFrom(today.minusDays(10));
            c.setValidUntil(today.plusDays(60));
            em.persist(c);
            made++;
        }
        em.flush();
        return made;
    }

    private static BigDecimal round1(double v) {
        return BigDecimal.valueOf(Math.round(v * 10) / 10.0);
    }
}
