package com.gym.fitness.module.analytics.service;

import com.gym.fitness.common.constant.ErrorCode;
import com.gym.fitness.common.exception.BusinessException;
import com.gym.fitness.common.util.SecurityUtil;
import com.gym.fitness.module.analytics.dto.BigScreenDtos.*;
import com.gym.fitness.module.organization.entity.VenueEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 数据大屏聚合。
 *
 * <p>口径与经营分析保持一致：门店范围由登录身份决定——超管看全部门店（或指定门店），
 * 店长只看本店。所有数字实时从业务表算出来，不落缓存。</p>
 */
@Service
@RequiredArgsConstructor
public class BigScreenService {

    private final EntityManager em;

    private static final Map<String, String> STAGE_LABELS = new LinkedHashMap<>();
    private static final Map<String, String> CHANNEL_LABELS = new LinkedHashMap<>();
    private static final Map<String, String> CAMPAIGN_STATUS = new LinkedHashMap<>();

    static {
        STAGE_LABELS.put("STABLE", "稳定期");
        STAGE_LABELS.put("GROWING", "成长期");
        STAGE_LABELS.put("NEW", "新客");
        STAGE_LABELS.put("DECLINING", "衰退期");
        STAGE_LABELS.put("AT_RISK", "流失预警");
        STAGE_LABELS.put("CHURNED", "已流失");
        STAGE_LABELS.put("PROSPECT", "潜客");

        CHANNEL_LABELS.put("WALK_IN", "自然到店");
        CHANNEL_LABELS.put("WECHAT", "微信");
        CHANNEL_LABELS.put("DOUYIN", "抖音");
        CHANNEL_LABELS.put("REFERRAL", "转介绍");
        CHANNEL_LABELS.put("OTHER", "其他");

        CAMPAIGN_STATUS.put("DRAFT", "草稿");
        CAMPAIGN_STATUS.put("ACTIVE", "进行中");
        CAMPAIGN_STATUS.put("ENDED", "已结束");
        CAMPAIGN_STATUS.put("CANCELLED", "已取消");
    }

    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    @Transactional(readOnly = true)
    public BigScreenView overview(Long requestedVenue) {
        Long venueId = resolveVenue(requestedVenue);
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime dayStart = today.atStartOfDay();
        LocalDateTime dayEnd = today.plusDays(1).atStartOfDay();
        LocalDateTime monthStart = today.withDayOfMonth(1).atStartOfDay();
        LocalDateTime activeSince = today.minusDays(29).atStartOfDay();
        LocalDateTime scheduleSince = today.minusDays(95).atStartOfDay();

        Map<Long, String> venueNames = venueNames();
        Map<Long, String> courseNames = courseNames();
        Map<Long, String> productNames = productNames();
        Map<Long, String> userNames = userNames();

        // ---------- 会员（性别、年龄、本月新增、姓名） ----------
        StringBuilder memberSql = new StringBuilder(
                "select m.id, m.gender, m.birthday, m.createdAt, m.venueId, m.realName from MemberEntity m");
        if (venueId != null) memberSql.append(" where m.venueId = :v");
        Query mq = em.createQuery(memberSql.toString());
        if (venueId != null) mq.setParameter("v", venueId);
        @SuppressWarnings("unchecked")
        List<Object[]> memberRows = mq.getResultList();
        Map<Long, String> memberNameById = new HashMap<>();
        Map<Long, Long> membersByVenue = new HashMap<>();
        long newThisMonth = 0, male = 0, female = 0, other = 0;
        long[] ages = new long[6]; // <25, 25-34, 35-44, 45-54, 55+, 未知
        for (Object[] r : memberRows) {
            Long id = ((Number) r[0]).longValue();
            memberNameById.put(id, r[5] == null ? "会员" : String.valueOf(r[5]));
            Long vid = r[4] == null ? -1L : ((Number) r[4]).longValue();
            membersByVenue.merge(vid, 1L, Long::sum);
            if (r[3] != null && !((LocalDateTime) r[3]).isBefore(monthStart)) newThisMonth++;
            String g = (String) r[1];
            if ("男".equals(g) || "MALE".equalsIgnoreCase(g)) male++;
            else if ("女".equals(g) || "FEMALE".equalsIgnoreCase(g)) female++;
            else other++;
            LocalDate b = (LocalDate) r[2];
            if (b == null) ages[5]++;
            else {
                int age = today.getYear() - b.getYear() - (today.getDayOfYear() < b.getDayOfYear() ? 1 : 0);
                if (age < 25) ages[0]++;
                else if (age < 35) ages[1]++;
                else if (age < 45) ages[2]++;
                else if (age < 55) ages[3]++;
                else ages[4]++;
            }
        }
        long totalMembers = memberRows.size();

        // ---------- 画像阶段 ----------
        StringBuilder pSql = new StringBuilder("select p.stage, p.compositeScore from MemberPersonaEntity p");
        if (venueId != null) pSql.append(" where p.venueId = :v");
        Query pq = em.createQuery(pSql.toString());
        if (venueId != null) pq.setParameter("v", venueId);
        @SuppressWarnings("unchecked")
        List<Object[]> personaRows = pq.getResultList();
        Map<String, Long> stageCounts = new LinkedHashMap<>();
        for (String key : STAGE_LABELS.keySet()) stageCounts.put(key, 0L);
        long scoreSum = 0;
        int scoreCount = 0;
        for (Object[] r : personaRows) {
            String stage = r[0] == null ? "UNKNOWN" : String.valueOf(r[0]);
            stageCounts.merge(stage, 1L, Long::sum);
            if (r[1] != null) {
                scoreSum += ((Number) r[1]).intValue();
                scoreCount++;
            }
        }
        List<StageCount> stages = new ArrayList<>();
        for (Map.Entry<String, Long> e : stageCounts.entrySet()) {
            stages.add(new StageCount(e.getKey(), STAGE_LABELS.getOrDefault(e.getKey(), e.getKey()), e.getValue()));
        }
        int avgScore = scoreCount == 0 ? 0 : (int) Math.round((double) scoreSum / scoreCount);

        long highValueMembers = 0;
        try {
            Query hvq = em.createQuery("select count(distinct t.memberId) from MemberPersonaTagEntity t where t.tagCode = 'HIGH_VALUE'"
                    + (venueId == null ? "" : " and t.memberId in (select m.id from MemberEntity m where m.venueId = :v)"));
            if (venueId != null) hvq.setParameter("v", venueId);
            highValueMembers = ((Number) hvq.getSingleResult()).longValue();
        } catch (Exception ignored) {
        }

        // ---------- 订单 / 营收 ----------
        StringBuilder oSql = new StringBuilder(
                "select o.paidAmount, o.refundedAmount, o.paidAt, o.venueId, o.memberId, o.productId"
                        + " from SalesOrderEntity o where o.paidAt is not null");
        if (venueId != null) oSql.append(" and o.venueId = :v");
        Query oq = em.createQuery(oSql.toString());
        if (venueId != null) oq.setParameter("v", venueId);
        @SuppressWarnings("unchecked")
        List<Object[]> orderRows = oq.getResultList();
        BigDecimal todayRevenue = BigDecimal.ZERO;
        BigDecimal monthRevenue = BigDecimal.ZERO;
        BigDecimal totalRevenue = BigDecimal.ZERO;
        Map<YearMonth, BigDecimal> monthRevenueMap = new LinkedHashMap<>();
        for (int i = 11; i >= 0; i--) monthRevenueMap.put(YearMonth.from(today.minusMonths(i)), BigDecimal.ZERO);
        Map<Long, BigDecimal> revenueByVenue = new HashMap<>();
        for (Object[] r : orderRows) {
            BigDecimal paid = r[0] == null ? BigDecimal.ZERO : (BigDecimal) r[0];
            BigDecimal refunded = r[1] == null ? BigDecimal.ZERO : (BigDecimal) r[1];
            BigDecimal net = paid.subtract(refunded);
            LocalDateTime paidAt = (LocalDateTime) r[2];
            totalRevenue = totalRevenue.add(net);
            if (paidAt != null) {
                if (!paidAt.isBefore(dayStart) && paidAt.isBefore(dayEnd)) todayRevenue = todayRevenue.add(net);
                if (!paidAt.isBefore(monthStart)) monthRevenue = monthRevenue.add(net);
                YearMonth ym = YearMonth.from(paidAt);
                if (monthRevenueMap.containsKey(ym)) monthRevenueMap.merge(ym, net, BigDecimal::add);
            }
            Long ov = r[3] == null ? -1L : ((Number) r[3]).longValue();
            revenueByVenue.merge(ov, net, BigDecimal::add);
        }
        List<MonthlyRevenue> revenueTrend = new ArrayList<>();
        for (Map.Entry<YearMonth, BigDecimal> e : monthRevenueMap.entrySet()) {
            revenueTrend.add(new MonthlyRevenue(e.getKey().format(MONTH_FMT), money(e.getValue())));
        }

        // ---------- 排课（过去 95 天 + 未来） ----------
        StringBuilder sSql = new StringBuilder(
                "select s.id, s.courseId, s.coachId, s.venueId, s.scheduledStartTime, s.maxStudents, s.enrolledCount, s.coachName"
                        + " from CourseScheduleEntity s where s.scheduledStartTime >= :since");
        if (venueId != null) sSql.append(" and s.venueId = :v");
        Query sq = em.createQuery(sSql.toString());
        sq.setParameter("since", scheduleSince);
        if (venueId != null) sq.setParameter("v", venueId);
        @SuppressWarnings("unchecked")
        List<Object[]> schedRows = sq.getResultList();
        Map<Long, Object[]> schedById = new HashMap<>();
        long todaySchedules = 0;
        for (Object[] r : schedRows) {
            Long sid = ((Number) r[0]).longValue();
            schedById.put(sid, r);
            LocalDateTime st = (LocalDateTime) r[4];
            if (st != null && !st.isBefore(dayStart) && st.isBefore(dayEnd)) todaySchedules++;
        }

        // ---------- 预约：今日、趋势、课程热度、教练排行、出勤率 ----------
        long todayVisits = 0, todayBookings = 0;
        long totalBookings;
        {
            Query tq = em.createQuery(venueId == null
                    ? "select count(b) from BookingEntity b"
                    : "select count(b) from BookingEntity b, CourseScheduleEntity s where b.scheduleId = s.id and s.venueId = :v");
            if (venueId != null) tq.setParameter("v", venueId);
            totalBookings = ((Number) tq.getSingleResult()).longValue();
        }
        Map<LocalDate, long[]> dailyCounts = new LinkedHashMap<>();
        for (int i = 13; i >= 0; i--) dailyCounts.put(today.minusDays(i), new long[2]);

        Set<Long> activeMemberSet = new HashSet<>();
        Map<Long, long[]> courseHeat = new HashMap<>();      // courseId -> [近30天预约数]
        Map<Long, Long> coachScheduleCount = new HashMap<>(); // coachId -> 近30天课时数（去重排课）
        Map<Long, Long> coachStudentCount = new HashMap<>();  // coachId -> 近30天学员人次
        Set<String> coachCountedSchedule = new HashSet<>();
        long att30 = 0, noShow30 = 0, cancelled30 = 0;

        if (!schedById.isEmpty()) {
            Query bq = em.createQuery("select b.scheduleId, b.status, b.memberId, b.checkedInAt"
                    + " from BookingEntity b where b.scheduleId in :ids");
            bq.setParameter("ids", schedById.keySet());
            @SuppressWarnings("unchecked")
            List<Object[]> bookingRows = bq.getResultList();
            for (Object[] r : bookingRows) {
                Long sid = ((Number) r[0]).longValue();
                String status = (String) r[1];
                Long memberId = r[2] == null ? null : ((Number) r[2]).longValue();
                Object[] s = schedById.get(sid);
                if (s == null) continue;
                LocalDateTime st = (LocalDateTime) s[4];
                if (st == null) continue;
                LocalDate d = st.toLocalDate();
                boolean attended = "ATTENDED".equals(status);
                boolean inFuture = st.isAfter(now);
                if (d.equals(today)) {
                    if (attended) todayVisits++;
                    if (!"CANCELLED".equals(status)) todayBookings++;
                }
                long[] dc = dailyCounts.get(d);
                if (dc != null) {
                    if (attended) dc[0]++;
                    dc[1]++;
                }
                // 近 30 天（含未来已排的课用于热度）
                boolean inHeatWindow = !st.isBefore(activeSince);
                if (inHeatWindow) {
                    if (attended && !st.isAfter(now) && memberId != null) activeMemberSet.add(memberId);
                    if (!inFuture) {
                        if ("ATTENDED".equals(status)) att30++;
                        else if ("NO_SHOW".equals(status)) noShow30++;
                        else if ("CANCELLED".equals(status)) cancelled30++;
                    }
                    if (!"CANCELLED".equals(status)) {
                        Long courseId = s[1] == null ? null : ((Number) s[1]).longValue();
                        Long coachId = s[2] == null ? null : ((Number) s[2]).longValue();
                        if (courseId != null) courseHeat.computeIfAbsent(courseId, k -> new long[1])[0]++;
                        if (coachId != null) {
                            coachStudentCount.merge(coachId, 1L, Long::sum);
                            if (coachCountedSchedule.add(coachId + ":" + sid)) {
                                coachScheduleCount.merge(coachId, 1L, Long::sum);
                            }
                        }
                    }
                }
            }
        }
        long activeMembers = activeMemberSet.size();

        // 课程热度 Top 8
        List<CourseHeat> courseRanking = new ArrayList<>();
        for (Map.Entry<Long, long[]> e : courseHeat.entrySet()) {
            courseRanking.add(new CourseHeat(courseNames.getOrDefault(e.getKey(), "课程 #" + e.getKey()),
                    e.getValue()[0], 0));
        }
        courseRanking.sort((a, b) -> Long.compare(b.bookings(), a.bookings()));
        if (courseRanking.size() > 8) courseRanking = new ArrayList<>(courseRanking.subList(0, 8));

        // 教练排行：近 30 天课时 + 学员人次 + 平均评分
        Map<Long, Double> coachRating = new HashMap<>();
        try {
            @SuppressWarnings("unchecked")
            List<Object[]> rr = em.createQuery("select r.coachId, avg(r.rating) from CourseReviewEntity r group by r.coachId").getResultList();
            for (Object[] r : rr) {
                if (r[0] != null && r[1] instanceof Number n) {
                    coachRating.put(((Number) r[0]).longValue(), round1(n.doubleValue()));
                }
            }
        } catch (Exception ignored) {
        }
        Map<Long, Long> coachPrivate = new HashMap<>();
        try {
            @SuppressWarnings("unchecked")
            List<Object[]> pr = em.createQuery("select p.coachId, count(p) from PrivateLessonEntity p"
                    + " where p.confirmedAt is not null and p.confirmedAt >= :since group by p.coachId")
                    .setParameter("since", activeSince).getResultList();
            for (Object[] r : pr) {
                if (r[0] != null && r[1] instanceof Number n) coachPrivate.put(((Number) r[0]).longValue(), n.longValue());
            }
        } catch (Exception ignored) {
        }
        List<CoachBoard> coachRanking = new ArrayList<>();
        for (Map.Entry<Long, Long> e : coachScheduleCount.entrySet()) {
            Long cid = e.getKey();
            String name = userNames.get(cid);
            if (name == null) name = "教练 #" + cid;
            coachRanking.add(new CoachBoard(name,
                    e.getValue(),
                    coachPrivate.getOrDefault(cid, 0L),
                    coachRating.getOrDefault(cid, 0.0)));
        }
        coachRanking.sort((a, b) -> Long.compare(b.scheduleCount() * 1000 + b.privateLessons(),
                a.scheduleCount() * 1000 + a.privateLessons()));
        if (coachRanking.size() > 6) coachRanking = new ArrayList<>(coachRanking.subList(0, 6));

        // 近 14 天趋势
        List<DailyVisits> visitTrend = new ArrayList<>();
        for (Map.Entry<LocalDate, long[]> e : dailyCounts.entrySet()) {
            visitTrend.add(new DailyVisits(e.getKey().format(DAY_FMT), e.getValue()[0], e.getValue()[1]));
        }

        double attendanceRate = (att30 + noShow30 + cancelled30) == 0 ? 0
                : round1(att30 * 100.0 / (att30 + noShow30 + cancelled30));

        long privateLessonsThisMonth;
        {
            Query plq = em.createQuery("select count(p) from PrivateLessonEntity p where p.confirmedAt is not null and p.confirmedAt >= :ms"
                    + (venueId == null ? "" : " and p.venueId = :v"));
            plq.setParameter("ms", monthStart);
            if (venueId != null) plq.setParameter("v", venueId);
            privateLessonsThisMonth = ((Number) plq.getSingleResult()).longValue();
        }

        // ---------- 渠道来源 ----------
        StringBuilder lSql = new StringBuilder("select l.source from SalesLeadEntity l");
        if (venueId != null) lSql.append(" where l.venueId = :v");
        Query lq = em.createQuery(lSql.toString());
        if (venueId != null) lq.setParameter("v", venueId);
        @SuppressWarnings("unchecked")
        List<String> leadSources = lq.getResultList();
        Map<String, Long> sourceMap = new LinkedHashMap<>();
        for (String key : CHANNEL_LABELS.keySet()) sourceMap.put(key, 0L);
        for (String src : leadSources) sourceMap.merge(src == null ? "OTHER" : src, 1L, Long::sum);
        List<ChannelCount> channels = new ArrayList<>();
        for (Map.Entry<String, Long> e : sourceMap.entrySet()) {
            channels.add(new ChannelCount(e.getKey(), CHANNEL_LABELS.getOrDefault(e.getKey(), e.getKey()), e.getValue()));
        }

        // ---------- 活动 ----------
        List<CampaignBoard> campaigns = new ArrayList<>();
        {
            // 只看面向真实人群的活动（人群 1 人的多是测试草稿，不该占据看板）
            StringBuilder cSql = new StringBuilder("select c.id, c.name, c.status, c.audienceCount from CampaignEntity c");
            cSql.append(venueId != null ? " where c.venueId = :v and c.audienceCount >= 5" : " where c.audienceCount >= 5");
            cSql.append(" order by c.audienceCount desc");
            Query cq = em.createQuery(cSql.toString());
            if (venueId != null) cq.setParameter("v", venueId);
            cq.setMaxResults(4);
            @SuppressWarnings("unchecked")
            List<Object[]> crows = cq.getResultList();
            for (Object[] r : crows) {
                Long cid = ((Number) r[0]).longValue();
                String status = String.valueOf(r[2]);
                long issued = 0;
                try {
                    issued = ((Number) em.createQuery("select count(i) from CampaignIssueEntity i where i.campaignId = :c")
                            .setParameter("c", cid).getSingleResult()).longValue();
                } catch (Exception ignored) {
                }
                campaigns.add(new CampaignBoard(String.valueOf(r[1]), status,
                        CAMPAIGN_STATUS.getOrDefault(status, status),
                        r[3] == null ? 0 : ((Number) r[3]).longValue(), issued));
            }
        }

        // ---------- 实时动态 ----------
        List<LiveEvent> feed = buildLiveFeed(venueId, memberNameById, courseNames, productNames);

        // ---------- 门店对比（仅全部门店视角） ----------
        List<VenueCompare> venueCompare = new ArrayList<>();
        if (venueId == null) {
            for (Map.Entry<Long, String> e : venueNames.entrySet()) {
                venueCompare.add(new VenueCompare(e.getValue(),
                        membersByVenue.getOrDefault(e.getKey(), 0L),
                        money(revenueByVenue.getOrDefault(e.getKey(), BigDecimal.ZERO))));
            }
        }

        String venueName = venueId == null ? "全部门店" : venueNames.getOrDefault(venueId, "门店 #" + venueId);
        List<VenueOption> venueOptions = new ArrayList<>();
        if (SecurityUtil.isSuperAdmin()) {
            for (Map.Entry<Long, String> e : venueNames.entrySet()) {
                venueOptions.add(new VenueOption(e.getKey(), e.getValue()));
            }
        }
        Kpi kpi = new Kpi(totalMembers, activeMembers, newThisMonth, todayVisits, todayBookings, todaySchedules,
                money(todayRevenue), money(monthRevenue), money(totalRevenue), attendanceRate,
                privateLessonsThisMonth, totalBookings, avgScore, highValueMembers);

        return new BigScreenView(venueName, venueId, venueOptions, now, kpi, stages,
                new GenderSplit(male, female, other),
                List.of(new AgeBucket("25 以下", ages[0]), new AgeBucket("25-34", ages[1]),
                        new AgeBucket("35-44", ages[2]), new AgeBucket("45-54", ages[3]),
                        new AgeBucket("55 以上", ages[4]), new AgeBucket("未知", ages[5])),
                revenueTrend, visitTrend, courseRanking, coachRanking, channels, campaigns, feed, venueCompare);
    }

    private List<LiveEvent> buildLiveFeed(Long venueId, Map<Long, String> memberNames,
                                          Map<Long, String> courseNames, Map<Long, String> productNames) {
        record Row(LocalDateTime at, String type, String text) {
        }
        List<Row> rows = new ArrayList<>();

        {
            String sql = "select b.checkedInAt, b.memberId, s.courseId from BookingEntity b, CourseScheduleEntity s "
                    + "where b.scheduleId = s.id and b.checkedInAt is not null"
                    + (venueId == null ? "" : " and s.venueId = :v") + " order by b.checkedInAt desc";
            Query q = em.createQuery(sql);
            if (venueId != null) q.setParameter("v", venueId);
            q.setMaxResults(6);
            @SuppressWarnings("unchecked")
            List<Object[]> list = q.getResultList();
            for (Object[] r : list) {
                Long mid = r[1] == null ? null : ((Number) r[1]).longValue();
                Long cid = r[2] == null ? null : ((Number) r[2]).longValue();
                rows.add(new Row((LocalDateTime) r[0], "签到",
                        mask(memberNames.get(mid)) + " 签到 · " + courseNames.getOrDefault(cid, "课程")));
            }
        }
        {
            String sql = "select o.paidAt, o.memberId, o.productId, o.paidAmount from SalesOrderEntity o where o.paidAt is not null"
                    + (venueId == null ? "" : " and o.venueId = :v") + " order by o.paidAt desc";
            Query q = em.createQuery(sql);
            if (venueId != null) q.setParameter("v", venueId);
            q.setMaxResults(4);
            @SuppressWarnings("unchecked")
            List<Object[]> list = q.getResultList();
            for (Object[] r : list) {
                Long mid = r[1] == null ? null : ((Number) r[1]).longValue();
                Long pid = r[2] == null ? null : ((Number) r[2]).longValue();
                BigDecimal amt = r[3] == null ? BigDecimal.ZERO : (BigDecimal) r[3];
                rows.add(new Row((LocalDateTime) r[0], "订单",
                        mask(memberNames.get(mid)) + " 购买 " + productNames.getOrDefault(pid, "会员产品")
                                + " · ¥" + amt.setScale(0, RoundingMode.HALF_UP)));
            }
        }
        try {
            String sql = "select r.createdAt, r.memberId, r.courseId, r.rating from CourseReviewEntity r"
                    + (venueId == null ? "" : " where r.venueId = :v") + " order by r.createdAt desc";
            Query q = em.createQuery(sql);
            if (venueId != null) q.setParameter("v", venueId);
            q.setMaxResults(3);
            @SuppressWarnings("unchecked")
            List<Object[]> list = q.getResultList();
            for (Object[] r : list) {
                Long mid = r[1] == null ? null : ((Number) r[1]).longValue();
                Long cid = r[2] == null ? null : ((Number) r[2]).longValue();
                int rating = r[3] == null ? 0 : Math.max(0, Math.min(5, ((Number) r[3]).intValue()));
                rows.add(new Row((LocalDateTime) r[0], "评价",
                        mask(memberNames.get(mid)) + " 评价 " + courseNames.getOrDefault(cid, "课程")
                                + " " + "★".repeat(rating)));
            }
        } catch (Exception ignored) {
        }

        rows.sort((a, b) -> b.at().compareTo(a.at()));
        List<LiveEvent> out = new ArrayList<>();
        for (Row r : rows) {
            if (out.size() >= 12) break;
            out.add(new LiveEvent(r.at().format(TIME_FMT), r.type(), r.text()));
        }
        return out;
    }

    private static String mask(String name) {
        if (name == null || name.isEmpty()) return "会员";
        if (name.length() == 1) return name + "**";
        return name.charAt(0) + "**";
    }

    private Long resolveVenue(Long requested) {
        if (SecurityUtil.isSuperAdmin()) return requested;
        Long v = SecurityUtil.getCurrentOrganizationId();
        if (v == null) throw new BusinessException(ErrorCode.FORBIDDEN, "缺少门店上下文");
        return v;
    }

    private Map<Long, String> venueNames() {
        Map<Long, String> out = new LinkedHashMap<>();
        @SuppressWarnings("unchecked")
        List<VenueEntity> list = em.createQuery("select v from VenueEntity v order by v.id").getResultList();
        for (VenueEntity v : list) out.put(v.getId(), v.getName());
        return out;
    }

    private Map<Long, String> courseNames() {
        Map<Long, String> out = new HashMap<>();
        @SuppressWarnings("unchecked")
        List<Object[]> list = em.createQuery("select c.id, c.name from CourseEntity c").getResultList();
        for (Object[] r : list) out.put(((Number) r[0]).longValue(), String.valueOf(r[1]));
        return out;
    }

    private Map<Long, String> productNames() {
        Map<Long, String> out = new HashMap<>();
        @SuppressWarnings("unchecked")
        List<Object[]> list = em.createQuery("select p.id, p.name from MembershipProductEntity p").getResultList();
        for (Object[] r : list) out.put(((Number) r[0]).longValue(), String.valueOf(r[1]));
        return out;
    }

    private Map<Long, String> userNames() {
        Map<Long, String> out = new HashMap<>();
        @SuppressWarnings("unchecked")
        List<Object[]> list = em.createQuery("select u.id, u.realName from SysUserEntity u").getResultList();
        for (Object[] r : list) out.put(((Number) r[0]).longValue(), r[1] == null ? null : String.valueOf(r[1]));
        return out;
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
