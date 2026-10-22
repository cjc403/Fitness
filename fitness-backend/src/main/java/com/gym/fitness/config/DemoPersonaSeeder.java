package com.gym.fitness.config;

import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.commercial.entity.MemberEntitlementEntity;
import com.gym.fitness.module.commercial.entity.MembershipProductEntity;
import com.gym.fitness.module.commercial.entity.SalesOrderEntity;
import com.gym.fitness.module.course.entity.CourseEntity;
import com.gym.fitness.module.course.entity.CourseScheduleEntity;
import com.gym.fitness.module.member.entity.BodyMeasurementEntity;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.organization.entity.RoleEntity;
import com.gym.fitness.module.organization.entity.VenueEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 会员画像演示数据：320 个会员 + 12 个月行为，全部挂在独立「演示门店」下。
 *
 * <p>只在显式启用 <b>demo</b> profile 时运行，日常启动（prod / 默认）不会加载本类；
 * 数据与真实会员物理隔离，可用「删除演示门店」整体清除。</p>
 *
 * <p>会员按六种真实运营分段生成，保证画像看板上有可解读的分布：
 * 高价值活跃 12% / 稳定 25% / 衰退 18% / 流失预警 20% / 已流失 15% / 新客 10%。</p>
 */
@Component
@Profile("demo")
@Order(20)
@RequiredArgsConstructor
public class DemoPersonaSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoPersonaSeeder.class);

    private static final String VENUE_CODE = "DEMO-VENUE";
    private static final int MEMBER_COUNT = 320;

    @PersistenceContext
    private EntityManager em;

    private final org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    private final com.gym.fitness.module.persona.service.PersonaService personaService;

    private final Random rnd = new Random(20261022L);

    private static final String[] SURNAMES = {"林", "周", "陈", "唐", "顾", "苏", "陆", "叶", "江", "许",
            "沈", "白", "程", "夏", "温", "方", "宁", "宋", "韩", "何", "冯", "曹", "邓", "彭", "袁"};
    private static final String[] GIVEN_M = {"晨", "思远", "言", "景", "辰", "舟", "野", "屿", "越", "川",
            "航", "毅", "凯", "昂", "霆", "浩", "睿", "骁"};
    private static final String[] GIVEN_F = {"晓雨", "可心", "沐", "晴", "诺", "露", "禾", "乔", "安", "雅",
            "妍", "宁", "悦", "溪", "瑶", "薇", "菲", "岚"};
    /** 训练目标必须写领域代码（与 {@code BodyMeasurementService.GOALS} 一致），不要写中文。 */
    private static final String[] GOALS = {"FAT_LOSS", "MUSCLE_GAIN", "ENDURANCE", "POSTURE"};

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Long existed = (Long) em.createQuery("select count(v) from VenueEntity v where v.code = :c")
                .setParameter("c", VENUE_CODE).getSingleResult();
        if (existed != null && existed > 0) {
            log.info("[demo-persona] 演示门店已存在，跳过种子数据（幂等）");
            return;
        }
        long start = System.currentTimeMillis();

        VenueEntity venue = createVenue();
        // 先建演示店自己的账号：店长/顾问/教练/前台都属于这家店。
        // 否则用总部账号登录，画像与活动会是空的（门店隔离生效，演示当场翻车）。
        Long demoCoachId = createVenueAccounts(venue.getId());
        Long coachId = demoCoachId != null ? demoCoachId : firstCoachId();
        Long operatorId = firstAdminId();

        List<CourseEntity> courseList = createCourses(venue.getId(), operatorId);
        List<MembershipProductEntity> productList = createProducts(venue.getId(), operatorId);
        List<CourseScheduleEntity> scheduleList = createSchedules(venue.getId(), coachId, operatorId, courseList);
        List<Long> memberIds = createMembers(venue.getId(), coachId, operatorId);
        createOrdersAndEntitlements(memberIds, ventureSafe(venue.getId()), productList, operatorId);
        createBookingsAndMeasures(memberIds, scheduleList, venue.getId());
        createCouponTemplates(venue.getId(), operatorId);

        // 入会时间是用原生 SQL 回填的，当前会话里仍是 @CreationTimestamp 的旧值。
        // 不清会话就算画像，在训天数会全部算成 0，所有人都会落进「新客」。
        em.flush();
        em.clear();

        // 种子数据建完立刻算一遍画像：演示模式一打开就该有分布，
        // 不能让人先手动点一次「重建画像」才有东西可看。
        var rebuilt = personaService.rebuild(venue.getId());

        log.info("[demo-persona] 完成：门店={} 会员={} 课程={} 产品={} 排课={} 画像={} 用时 {}ms",
                venue.getName(), memberIds.size(), courseList.size(), productList.size(),
                scheduleList.size(), rebuilt.processed(), System.currentTimeMillis() - start);
    }

    private Long ventureSafe(Long id) {
        return id;
    }

    /**
     * 演示店自带两张可用优惠券：没有券的话，「营销活动」连"开始"都点不了，演示会卡住。
     */
    private void createCouponTemplates(Long venueId, Long operatorId) {
        LocalDate today = LocalDate.now();
        createCoupon(venueId, operatorId, "新客首课立减 20 元", "FULL_REDUCTION", 10000L, 2000L, null, today);
        createCoupon(venueId, operatorId, "续费九折券", "DISCOUNT", 0L, 0L, new BigDecimal("0.9000"), today);
        em.flush();
    }

    private void createCoupon(Long venueId, Long operatorId, String name, String type,
                              Long thresholdCents, Long discountCents, BigDecimal rate, LocalDate today) {
        com.gym.fitness.module.coupon.entity.CouponTemplateEntity t =
                new com.gym.fitness.module.coupon.entity.CouponTemplateEntity();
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
    }

    private Long firstCoachId() {        List<Long> ids = em.createQuery(
                "select u.id from SysUserEntity u where u.role.code = 'COACH' order by u.id", Long.class)
                .setMaxResults(1).getResultList();
        return ids.isEmpty() ? null : ids.get(0);
    }

    private Long firstAdminId() {
        List<Long> ids = em.createQuery(
                "select u.id from SysUserEntity u where u.role.code = 'SUPER_ADMIN' order by u.id", Long.class)
                .setMaxResults(1).getResultList();
        return ids.isEmpty() ? null : ids.get(0);
    }

    private VenueEntity createVenue() {
        VenueEntity v = new VenueEntity();
        v.setName("FitChain 演示店");
        v.setCode(VENUE_CODE);
        v.setAddress("昆明市呈贡区 演示路 1 号");
        v.setContactPhone("19900000000");
        v.setContactEmail("demo@fitchain.local");
        v.setStatus("ACTIVE");
        em.persist(v);
        em.flush();
        return v;
    }

    /**
     * 演示店自带的账号。口令统一 password（与本地演示账号一致），不强制改密。
     *
     * @return 演示店教练的 user id（排课与私教都要绑真实教练账号）
     */
    private Long createVenueAccounts(Long venueId) {
        String[][] defs = {
                {"demo_manager", "MANAGER", "演示店长"},
                {"demo_sales", "SALES", "演示顾问"},
                {"demo_coach", "COACH", "演示教练"},
                {"demo_reception", "RECEPTION", "演示前台"}
        };
        Long coachUserId = null;
        for (String[] def : defs) {
            RoleEntity role = em.createQuery("select r from RoleEntity r where r.code = :c", RoleEntity.class)
                    .setParameter("c", def[1]).getResultStream().findFirst().orElse(null);
            if (role == null) continue;
            SysUserEntity u = new SysUserEntity();
            u.setUsername(def[0]);
            u.setRealName(def[2]);
            u.setPasswordHash(passwordEncoder.encode("password"));
            u.setRoleId(role.getId());
            u.setRole(role);
            u.setVenueId(venueId);
            u.setStatus("ACTIVE");
            u.setMustChangePassword(false);
            u.setCoach("COACH".equals(def[1]));
            em.persist(u);
            if ("COACH".equals(def[1])) {
                em.flush();
                coachUserId = u.getId();
            }
        }
        em.flush();
        log.info("[demo-persona] 演示账号已创建：demo_manager / demo_sales / demo_coach / demo_reception，口令 password");
        return coachUserId;
    }

    private List<CourseEntity> createCourses(Long venueId, Long adminId) {
        String[][] defs = {
                {"活力燃脂操", "GROUP", "节奏感强的全身有氧训练，适合所有基础。", "45", "MEDIUM", "24", "68"},
                {"流瑜伽", "GROUP", "改善柔韧性与核心稳定，舒缓压力。", "60", "LOW", "18", "88"},
                {"功能性力量", "REGULAR", "复合动作训练，提升力量与运动表现。", "60", "HIGH", "12", "128"},
                {"一对一体态评估", "PRIVATE", "教练专属评估与个性化训练建议。", "60", "MEDIUM", "1", "299"}
        };
        List<CourseEntity> out = new ArrayList<>();
        for (String[] d : defs) {
            CourseEntity c = new CourseEntity();
            c.setName(d[0]);
            c.setType(d[1]);
            c.setDescription(d[2]);
            c.setDurationMinutes(Integer.parseInt(d[3]));
            c.setIntensity(d[4]);
            c.setMaxCapacity(Integer.parseInt(d[5]));
            c.setFee(new BigDecimal(d[6]));
            c.setVenueId(venueId);
            c.setStatus("ACTIVE");
            c.setCreatedBy(adminId);
            em.persist(c);
            out.add(c);
        }
        em.flush();
        return out;
    }

    private List<MembershipProductEntity> createProducts(Long venueId, Long adminId) {
        List<MembershipProductEntity> out = new ArrayList<>();
        Object[][] defs = {
                {"月卡会员", "CARD", "MEMBERSHIP", "30 天不限次团课", 30, null, "299"},
                {"季卡会员", "CARD", "MEMBERSHIP", "90 天不限次团课", 90, null, "799"},
                {"私教 10 次包", "PACKAGE", "PRIVATE_PACKAGE", "一对一体态与力量训练", 180, 10, "2680"},
                {"私教 24 次包", "PACKAGE", "PRIVATE_PACKAGE", "长期陪跑与饮食建议", 365, 24, "5880"}
        };
        for (Object[] d : defs) {
            MembershipProductEntity p = new MembershipProductEntity();
            p.setName((String) d[0]);
            p.setCategory((String) d[1]);
            p.setProductType((String) d[2]);
            p.setDescription((String) d[3]);
            p.setValidityDays((Integer) d[4]);
            p.setTotalUses(d[5] == null ? 0 : (Integer) d[5]);
            p.setPrice(new BigDecimal((String) d[6]));
            p.setVenueId(venueId);
            p.setCreatedBy(adminId);
            em.persist(p);
            out.add(p);
        }
        em.flush();
        return out;
    }

    private List<CourseScheduleEntity> createSchedules(Long venueId, Long coachId,
                                                       Long adminId, List<CourseEntity> courses) {
        List<CourseScheduleEntity> out = new ArrayList<>();
        String[] coachNames = {"演示教练 A", "演示教练 B"};
        LocalDate today = LocalDate.now();
        // 过去 52 周 + 未来 4 周，每周 3 节
        for (int week = -52; week <= 4; week++) {
            for (int k = 0; k < 3; k++) {
                CourseEntity course = courses.get((Math.abs(week) + k) % courses.size());
                int hour = k == 1 ? 19 : (k == 0 ? 10 : 15);
                LocalDateTime startTime = today.plusWeeks(week).with(java.time.DayOfWeek.MONDAY)
                        .plusDays(k == 0 ? 0 : k == 1 ? 2 : 5).atTime(hour, 0);
                if (startTime.isAfter(LocalDateTime.now().plusWeeks(4))) continue;
                CourseScheduleEntity s = new CourseScheduleEntity();
                s.setCourseId(course.getId());
                s.setCoachId(coachId);
                s.setCoachName(coachNames[(Math.abs(week) + k) % coachNames.length]);
                s.setVenueId(venueId);
                s.setScheduledStartTime(startTime);
                s.setScheduledEndTime(startTime.plusMinutes(course.getDurationMinutes()));
                s.setMaxStudents(course.getMaxCapacity());
                s.setEnrolledCount(0);
                s.setStatus(startTime.isBefore(LocalDateTime.now()) ? "COMPLETED" : "SCHEDULED");
                s.setCreatedBy(adminId);
                em.persist(s);
                out.add(s);
            }
        }
        em.flush();
        return out;
    }

    /** 六种运营分段，决定会员的消费与到店行为。 */
    private enum Segment {
        HIGH_VALUE_ACTIVE(0.12), STABLE(0.25), DECLINING(0.18), AT_RISK(0.20), CHURNED(0.15), NEW(0.10);

        final double ratio;

        Segment(double ratio) {
            this.ratio = ratio;
        }
    }

    private Segment segmentOf(int index) {
        double r = (double) index / MEMBER_COUNT;
        double acc = 0;
        for (Segment s : Segment.values()) {
            acc += s.ratio;
            if (r < acc) return s;
        }
        return Segment.STABLE;
    }

    private List<Long> createMembers(Long venueId, Long coachId, Long adminId) {
        List<Long> ids = new ArrayList<>();
        int year = LocalDate.now().getYear();
        LocalDate today = LocalDate.now();
        for (int i = 0; i < MEMBER_COUNT; i++) {
            Segment seg = segmentOf(i);
            boolean male = i % 2 == 0;
            MemberEntity m = new MemberEntity();
            m.setMemberNo("FC" + year + String.format("%05d", 90000 + i));
            m.setRealName(SURNAMES[i % SURNAMES.length]
                    + (male ? GIVEN_M[(i / 3) % GIVEN_M.length] : GIVEN_F[(i / 3) % GIVEN_F.length]));
            m.setPhone("1990000" + String.format("%04d", i));
            m.setEmail("demo" + i + "@example.com");
            m.setGender(male ? "男" : "女");
            m.setBirthday(LocalDate.of(1978 + i % 25, i % 12 + 1, i % 27 + 1));
            m.setVenueId(venueId);
            m.setCoachId(coachId);
            m.setTrainingGoal(GOALS[i % GOALS.length]);
            m.setStatus(i % 23 == 0 ? "PAUSED" : "ACTIVE");
            m.setBlacklistFlag(i % 97 == 0);
            m.setCreatedBy(adminId);
            m.setCreatedAt(joinDate(seg, today, i));
            LocalDateTime joined = joinDate(seg, today, i);
            em.persist(m);
            em.flush();
            // @CreationTimestamp 会在 insert 时覆盖 created_at，这里显式改回真实入会时间
            em.createNativeQuery("update member set created_at = :t where id = :id")
                    .setParameter("t", joined).setParameter("id", m.getId()).executeUpdate();
            ids.add(m.getId());
        }
        em.flush();
        return ids;
    }

    private LocalDateTime joinDate(Segment seg, LocalDate today, int i) {
        return switch (seg) {
            case NEW -> today.minusDays(3 + i % 25).atTime(10, 0);
            case CHURNED -> today.minusMonths(14 + i % 8).atTime(10, 0);
            default -> today.minusMonths(3 + i % 20).atTime(10, 0);
        };
    }

    private void createOrdersAndEntitlements(List<Long> memberIds, Long venueId,
                                             List<MembershipProductEntity> products, Long operatorId) {
        LocalDate today = LocalDate.now();
        for (int i = 0; i < memberIds.size(); i++) {
            Long memberId = memberIds.get(i);
            Segment seg = segmentOf(i);
            int orderCount = switch (seg) {
                case HIGH_VALUE_ACTIVE -> 3 + i % 3;
                case STABLE -> 2;
                case DECLINING -> 2;
                case AT_RISK -> 1;
                case CHURNED -> 1;
                case NEW -> 1;
            };
            for (int k = 0; k < orderCount; k++) {
                MembershipProductEntity p = products.get((i + k) % products.size());
                LocalDateTime paidAt = today.minusDays(20L * (orderCount - k) + i % 15).atTime(14, 0);
                if (paidAt.isAfter(LocalDateTime.now())) paidAt = LocalDateTime.now().minusDays(1);

                SalesOrderEntity o = new SalesOrderEntity();
                o.setOrderNo("DMO" + yearOf(paidAt) + String.format("%03d%06d", i % 1000, i * 10 + k));
                o.setOrderType(k == 0 ? "NEW" : "RENEW");
                o.setMemberId(memberId);
                o.setProductId(p.getId());
                o.setVenueId(venueId);
                o.setOriginalAmount(p.getPrice());
                o.setPaidAmount(p.getPrice());
                o.setPaymentMethod("WECHAT");
                o.setStatus("PAID");
                o.setOperatorId(operatorId);
                o.setPaidAt(paidAt);
                o.setCreatedAt(paidAt);
                em.persist(o);
                em.flush();

                MemberEntitlementEntity e = new MemberEntitlementEntity();
                e.setEntitlementNo("DE" + yearOf(paidAt) + String.format("%03d%06d", i % 1000, i * 10 + k));
                e.setMemberId(memberId);
                e.setProductId(p.getId());
                e.setSourceOrderId(o.getId());
                e.setVenueId(venueId);
                e.setVenueScope("SINGLE");
                e.setValidFrom(paidAt.toLocalDate());
                e.setValidUntil(paidAt.toLocalDate().plusDays(p.getValidityDays() == null ? 30 : p.getValidityDays()));
                int total = p.getTotalUses() == null ? 0 : p.getTotalUses();
                e.setTotalUses(total);
                boolean alive = e.getValidUntil().isAfter(today) && !Segment.CHURNED.equals(seg);
                e.setRemainingUses(alive ? Math.max(1, total - i % Math.max(1, total)) : 0);
                e.setStatus(alive ? "ACTIVE" : "EXPIRED");
                em.persist(e);
            }
        }
        em.flush();
    }

    private int yearOf(LocalDateTime t) {
        return t.getYear();
    }

    private void createBookingsAndMeasures(List<Long> memberIds, List<CourseScheduleEntity> scheduleList,
                                           Long venueId) {
        LocalDate today = LocalDate.now();
        List<CourseScheduleEntity> past = scheduleList.stream()
                .filter(s -> s.getScheduledStartTime().isBefore(LocalDateTime.now())).toList();
        for (int i = 0; i < memberIds.size(); i++) {
            Long memberId = memberIds.get(i);
            Segment seg = segmentOf(i);
            int visits = switch (seg) {
                case HIGH_VALUE_ACTIVE -> 90 + i % 40;
                case STABLE -> 45 + i % 25;
                case DECLINING -> 40 + i % 15;
                case AT_RISK -> 25 + i % 15;
                case CHURNED -> 12 + i % 10;
                case NEW -> 1 + i % 4;
            };
            Set<Long> used = new HashSet<>();
            for (int k = 0; k < visits && !past.isEmpty(); k++) {
                int pick = schedulePick(seg, i, k, past.size());
                CourseScheduleEntity s = past.get(pick);
                if (!used.add(s.getId())) continue;
                BookingEntity b = new BookingEntity();
                b.setScheduleId(s.getId());
                b.setMemberId(memberId);
                b.setBookedAt(s.getScheduledStartTime().minusDays(2));
                int roll = (i + k) % 100;
                if (roll < 84) {
                    b.setStatus("ATTENDED");
                    b.setCheckedInAt(s.getScheduledStartTime().minusMinutes(5));
                } else if (roll < 95) {
                    b.setStatus("CANCELLED");
                    b.setCancelledAt(s.getScheduledStartTime().minusHours(4));
                    b.setCancelReason("行程冲突");
                } else {
                    b.setStatus("NO_SHOW");
                }
                em.persist(b);
            }

            // 体测：稳定/衰退/高价值有连续记录，便于看趋势
            if (seg == Segment.HIGH_VALUE_ACTIVE || seg == Segment.STABLE || seg == Segment.DECLINING) {
                int records = 3 + i % 4;
                double weight = 55 + (i % 40);
                double fat = 18 + (i % 12);
                for (int r = records; r >= 1; r--) {
                    BodyMeasurementEntity bm = new BodyMeasurementEntity();
                    bm.setMemberId(memberId);
                    bm.setVenueId(venueId);
                    bm.setMeasuredOn(today.minusDays(30L * r).minusDays(i % 7));
                    String goal = GOALS[i % GOALS.length];
                    if ("FAT_LOSS".equals(goal)) {
                        weight = weight - 1.2;
                        fat = fat - 0.8;
                    } else if ("MUSCLE_GAIN".equals(goal)) {
                        weight = weight + 0.7;
                        fat = fat + 0.2;
                    }
                    bm.setWeightKg(BigDecimal.valueOf(Math.round(weight * 10) / 10.0));
                    bm.setBodyFatRate(BigDecimal.valueOf(Math.round(fat * 10) / 10.0));
                    bm.setNote("演示数据");
                    em.persist(bm);
                }
            }
        }
        em.flush();
    }

    /** 高价值/稳定偏向近期活跃，流失会员集中在过去，制造真实的活跃度梯度。 */
    private int schedulePick(Segment seg, int i, int k, int size) {
        if (size <= 0) return 0;
        // past 列表按时间从早到晚排列：近期 = 高索引，早期 = 低索引
        return switch (seg) {
            case HIGH_VALUE_ACTIVE, STABLE -> size - 1 - (i * 7 + k) % Math.max(1, size * 4 / 10);
            case CHURNED -> (i * 5 + k) % Math.max(1, size * 3 / 10);
            default -> (i * 3 + k * 5) % size;
        };
    }
}
