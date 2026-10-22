package com.gym.fitness.module.persona.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.gym.fitness.common.exception.BusinessException;
import com.gym.fitness.module.analytics.service.RiskScoring;
import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.commercial.entity.MemberEntitlementEntity;
import com.gym.fitness.module.commercial.entity.SalesOrderEntity;
import com.gym.fitness.module.member.entity.BodyMeasurementEntity;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.persona.dto.PersonaDtos.*;
import com.gym.fitness.module.persona.entity.MemberPersonaEntity;
import com.gym.fitness.module.persona.entity.MemberPersonaTagEntity;
import com.gym.fitness.module.persona.repository.MemberPersonaRepository;
import com.gym.fitness.module.persona.repository.MemberPersonaTagRepository;
import com.gym.fitness.module.persona.repository.PersonaSourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 会员画像：采集 → 评分 → 落库 → 查询。评分规则见 {@link PersonaScoring}。 */
@Service
@RequiredArgsConstructor
public class PersonaService {

    private final MemberRepository memberRepository;
    private final PersonaSourceRepository source;
    private final MemberPersonaRepository personaRepository;
    private final MemberPersonaTagRepository tagRepository;
    /** 退款/价值账/门禁：画像的金额与到店必须复用这些权威口径，不能自己另算一套。 */
    private final com.gym.fitness.module.finance.repository.RefundApplicationRepository refundRepository;
    private final com.gym.fitness.module.finance.repository.EntitlementValueAccountRepository valueAccountRepository;
    private final com.gym.fitness.module.commercial.repository.AccessGrantRepository accessGrantRepository;
    private final ObjectMapper json;

    /* ================= 计算 ================= */

    @Transactional
    public MemberPersonaEntity recompute(Long memberId) {
        MemberEntity m = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(com.gym.fitness.common.constant.ErrorCode.NOT_FOUND, "会员不存在"));
        LocalDate today = LocalDate.now();

        List<SalesOrderEntity> orders = source.orders(memberId);
        List<BookingEntity> bookings = source.bookings(memberId);
        List<MemberEntitlementEntity> entitlements = source.entitlements(memberId);
        List<BodyMeasurementEntity> measures = source.measurements(memberId);

        // 累计实付：已支付订单 **减去已退款**。
        // 只加订单不扣退款会把退过钱的会员算成高价值，直接推错人群。
        long netPaidCents = 0L;
        int orderCount = 0;
        Map<Long, Long> paidByOrder = new HashMap<>();
        for (SalesOrderEntity o : orders) {
            if (o.getPaidAt() == null || o.getPaidAmount() == null) continue;
            long cents = o.getPaidAmount().setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).longValue();
            netPaidCents += cents;
            paidByOrder.put(o.getId(), cents);
            if (cents > 0) orderCount++;
        }
        long refundedCents = 0L;
        for (var r : refundRepository.findByMemberIdOrderByIdDesc(memberId)) {
            // 只有真正登记退款的（PAID）才冲减；PENDING/APPROVED 只是意向我，钱还没出去
            if ("PAID".equals(r.getStatus())) refundedCents += r.getAmountCents();
        }
        netPaidCents -= refundedCents;

        int attended = 0, cancelled = 0, noShow = 0;
        LocalDateTime last = source.lastCheckIn(memberId);
        // 到店 = 上课签到 ∪ 门禁入场，按“天”去重。
        // 只算课程签到会把「每天来自己练、但很少上课」的会员判成沉默，进而推错人群。
        Set<LocalDate> visitDays = new HashSet<>();
        for (BookingEntity b : bookings) {
            if (b.getCheckedInAt() != null) {
                attended++;
                visitDays.add(b.getCheckedInAt().toLocalDate());
                if (last == null || b.getCheckedInAt().isAfter(last)) last = b.getCheckedInAt();
            } else if (b.getCancelledAt() != null) {
                cancelled++;
            } else if (b.getStatus() != null && b.getStatus().contains("NO_SHOW")) {
                noShow++;
            }
        }
        for (var g : accessGrantRepository.findByMemberIdAndUsedAtIsNotNullOrderByUsedAtDesc(memberId)) {
            if (g.getUsedAt() == null) continue;
            visitDays.add(g.getUsedAt().toLocalDate());
            if (last == null || g.getUsedAt().isAfter(last)) last = g.getUsedAt();
        }
        int v30 = 0, v90 = 0;
        long visits60 = 0;
        for (LocalDate d : visitDays) {
            long gap = ChronoUnit.DAYS.between(d, today);
            if (gap <= 30) v30++;
            if (gap <= 60) visits60++;
            if (gap <= 90) v90++;
        }

        Integer daysSince = null;
        if (last != null) {
            daysSince = (int) Math.max(0, ChronoUnit.DAYS.between(last.toLocalDate(), today));
        }

        int activeEntitlements = 0;
        long remainingValueCents = 0L;
        LocalDate nearestExpiry = null;
        // 剩余价值用**精确价值账的余额**，不是当初的订单金额：
        // 权益已经上过几次课、退过多少次款，余额都会跟着变，拿实付顶上一定高估。
        Map<Long, Long> balanceByEntitlement = new HashMap<>();
        for (var a : valueAccountRepository.findByMemberId(memberId)) {
            balanceByEntitlement.put(a.getEntitlementId(), a.getBalanceCents());
        }
        for (MemberEntitlementEntity e : entitlements) {
            boolean active = "ACTIVE".equals(e.getStatus())
                    && (e.getValidUntil() == null || !e.getValidUntil().isBefore(today));
            if (!active) continue;
            activeEntitlements++;
            if (e.getValidUntil() != null && (nearestExpiry == null || e.getValidUntil().isBefore(nearestExpiry))) {
                nearestExpiry = e.getValidUntil();
            }
            Long balance = balanceByEntitlement.get(e.getId());
            if (balance != null) {
                remainingValueCents += Math.max(0L, balance);
            } else {
                // 没有价值账户的历史权益（迁移前数据）只能退回订单实付，属于已知折中
                Long paid = paidByOrder.get(e.getSourceOrderId());
                if (paid != null) remainingValueCents += paid;
            }
        }
        Integer daysToExpiry = nearestExpiry == null ? null
                : (int) ChronoUnit.DAYS.between(today, nearestExpiry);

        Integer tenure = m.getCreatedAt() == null ? 0
                : (int) Math.max(0, ChronoUnit.DAYS.between(m.getCreatedAt().toLocalDate(), today));

        int churnFromAnalytics = RiskScoring
                .score(last == null ? null : last.toLocalDate(),
                        m.getCreatedAt() == null ? null : m.getCreatedAt().toLocalDate(),
                        visits60, activeEntitlements > 0, today)
                .value();

        Double weightDelta = null, fatDelta = null;
        if (measures.size() >= 2) {
            BodyMeasurementEntity newest = measures.get(0);
            BodyMeasurementEntity oldest = measures.get(measures.size() - 1);
            if (newest.getWeightKg() != null && oldest.getWeightKg() != null) {
                weightDelta = newest.getWeightKg().subtract(oldest.getWeightKg()).doubleValue();
            }
            if (newest.getBodyFatRate() != null && oldest.getBodyFatRate() != null) {
                fatDelta = newest.getBodyFatRate().subtract(oldest.getBodyFatRate()).doubleValue();
            }
        }

        var inputs = new PersonaScoring.Inputs(
                netPaidCents, orderCount, v30, v90, daysSince,
                attended, cancelled, noShow, tenure,
                activeEntitlements, remainingValueCents, daysToExpiry, churnFromAnalytics,
                goalLabel(m.getTrainingGoal()), null, measures.size(), weightDelta, fatDelta);

        var result = PersonaScoring.score(inputs);

        MemberPersonaEntity e = personaRepository.findByMemberId(memberId)
                .orElseGet(MemberPersonaEntity::new);
        e.setMemberId(memberId);
        e.setVenueId(m.getVenueId());
        e.setValueScore(result.valueScore());
        e.setActiveScore(result.activeScore());
        e.setStickyScore(result.stickyScore());
        e.setFulfillmentScore(result.fulfillmentScore());
        e.setChurnRisk(result.churnRisk());
        e.setCompositeScore(result.compositeScore());
        e.setStage(result.stage());
        e.setNetPaidCents(netPaidCents);
        e.setOrderCount(orderCount);
        e.setVisitCount30d(v30);
        e.setVisitCount90d(v90);
        e.setDaysSinceLastVisit(daysSince);
        int totalBookings = attended + cancelled + noShow;
        e.setAttendanceRate(rate(attended, totalBookings));
        e.setCancelRate(rate(cancelled, totalBookings));
        e.setNoShowRate(rate(noShow, totalBookings));
        e.setTenureDays(tenure);
        e.setActiveEntitlements(activeEntitlements);
        e.setRemainingValueCents(remainingValueCents);
        e.setNextExpiryDate(nearestExpiry);
        e.setPreferredPeriod(null);
        e.setPreferredCourseType(null);
        e.setComputedAt(LocalDateTime.now());
        e.setMetricsJson(buildSnapshot(inputs, result));

        MemberPersonaEntity saved = personaRepository.save(e);

        tagRepository.deleteByMemberId(memberId);
        List<MemberPersonaTagEntity> rows = new ArrayList<>();
        for (PersonaScoring.Tag t : result.tags()) {
            MemberPersonaTagEntity row = new MemberPersonaTagEntity();
            row.setMemberId(memberId);
            row.setTagCode(t.code());
            row.setTagType(t.type());
            rows.add(row);
        }
        tagRepository.saveAll(rows);
        return saved;
    }

    private BigDecimal rate(int part, int total) {
        if (total <= 0) return null;
        return BigDecimal.valueOf(part * 100.0 / total).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    /**
     * 训练目标归一：会员档案里存的是领域代码（FAT_LOSS 等，见 {@code BodyMeasurementService.GOALS}），
     * 评分规则用的是中文口径。不归一的话「减脂中/增肌中」这类标签永远不会命中。
     * 已经是中文的历史数据原样透传。
     */
    static String goalLabel(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "FAT_LOSS" -> "减脂";
            case "MUSCLE_GAIN" -> "增肌";
            case "ENDURANCE" -> "体能";
            case "POSTURE", "GENERAL" -> "综合训练";
            default -> raw;
        };
    }

    /** 把输入与依据一起存下来，详情页不用重算就能讲清楚分数来源。 */
    private String buildSnapshot(PersonaScoring.Inputs in, PersonaScoring.Result r) {
        ObjectNode root = json.createObjectNode();
        ObjectNode i = root.putObject("inputs");
        i.put("netPaidCents", in.netPaidCents());
        i.put("orderCount", in.orderCount());
        i.put("visitCount30d", in.visitCount30d());
        i.put("visitCount90d", in.visitCount90d());
        i.put("daysSinceLastVisit", in.daysSinceLastVisit());
        i.put("attended", in.attended());
        i.put("cancelled", in.cancelled());
        i.put("noShow", in.noShow());
        i.put("tenureDays", in.tenureDays());
        i.put("activeEntitlements", in.activeEntitlements());
        i.put("remainingValueCents", in.remainingValueCents());
        i.put("daysToNearestExpiry", in.daysToNearestExpiry());
        i.put("churnRiskFromAnalytics", in.churnRiskFromAnalytics());
        ObjectNode reasons = root.putObject("reasons");
        r.reasons().forEach((k, v) -> {
            ArrayNode arr = reasons.putArray(k);
            v.forEach(arr::add);
        });
        ArrayNode sug = root.putArray("suggestions");
        r.suggestions().forEach(sug::add);
        return root.toString();
    }

    @Transactional
    public RebuildResult rebuild(Long venueId) {
        List<MemberEntity> list = venueId == null
                ? memberRepository.findAll()
                : memberRepository.findByVenueIdOrderByIdDesc(venueId);
        int ok = 0, skip = 0;
        for (MemberEntity m : list) {
            try {
                recompute(m.getId());
                ok++;
            } catch (RuntimeException ex) {
                skip++;
            }
        }
        return new RebuildResult(ok, skip);
    }

    /* ================= 查询 ================= */

    /**
     * 详情：没有画像就地补算。
     *
     * <p>注意**不能**标 readOnly —— 补算要写库，而只读事务是 FlushMode.MANUAL，
     * save 不会落盘，紧接着的查询会查不到并抛出"画像不存在"。</p>
     */
    @Transactional
    public PersonaView detail(Long memberId) {
        return detail(memberId, null);
    }

    /**
     * 会员画像详情。
     *
     * <p>{@code scopedVenueId} 非空时校验这个会员确实属于该门店——
     * 列表接口有门店筛选，但详情按编号读，不校验就等于可以拿编号越权看他店会员。</p>
     */
    public PersonaView detail(Long memberId, Long scopedVenueId) {
        MemberEntity m = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(com.gym.fitness.common.constant.ErrorCode.NOT_FOUND, "会员不存在"));
        if (scopedVenueId != null && !scopedVenueId.equals(m.getVenueId())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.FORBIDDEN, "不能查看其它门店会员的画像");
        }
        MemberPersonaEntity p = personaRepository.findByMemberId(memberId).orElse(null);
        if (p == null) {
            recompute(memberId);
            p = personaRepository.findByMemberId(memberId)
                    .orElseThrow(() -> new BusinessException(com.gym.fitness.common.constant.ErrorCode.NOT_FOUND, "画像不存在"));
        }
        List<MemberPersonaTagEntity> tagRows = tagRepository.findByMemberId(memberId);
        List<TagView> tags = tagRows.stream().map(t -> new TagView(t.getTagCode(), t.getTagType(), label(t.getTagCode()))).toList();

        List<ReasonGroup> reasons = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        if (p.getMetricsJson() != null) {
            try {
                var node = json.readTree(p.getMetricsJson());
                var rs = node.path("reasons");
                reasons.add(new ReasonGroup("VALUE", "价值", p.getValueScore(), texts(rs.path("VALUE"))));
                reasons.add(new ReasonGroup("ACTIVE", "活跃", p.getActiveScore(), texts(rs.path("ACTIVE"))));
                reasons.add(new ReasonGroup("STICKY", "粘性", p.getStickyScore(), texts(rs.path("STICKY"))));
                reasons.add(new ReasonGroup("FULFILLMENT", "履约", p.getFulfillmentScore(), texts(rs.path("FULFILLMENT"))));
                reasons.add(new ReasonGroup("RISK", "风险", p.getChurnRisk(), texts(rs.path("RISK"))));
                node.path("suggestions").forEach(n -> suggestions.add(n.asText()));
            } catch (Exception ignore) {
                // 快照损坏不影响主流程
            }
        }
        return new PersonaView(p.getMemberId(),
                m == null ? null : m.getMemberNo(),
                m == null ? null : m.getRealName(),
                p.getStage(), stageLabel(p.getStage()),
                p.getCompositeScore(), p.getValueScore(), p.getActiveScore(), p.getStickyScore(),
                p.getFulfillmentScore(), p.getChurnRisk(),
                p.getNetPaidCents(), p.getOrderCount(), p.getVisitCount30d(), p.getVisitCount90d(),
                p.getDaysSinceLastVisit(), p.getAttendanceRate(), p.getCancelRate(), p.getNoShowRate(),
                p.getTenureDays(), p.getActiveEntitlements(), p.getRemainingValueCents(),
                p.getNextExpiryDate(), p.getPreferredCourseType(),
                tags, reasons, suggestions, p.getComputedAt());
    }

    private List<String> texts(com.fasterxml.jackson.databind.JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) arr.forEach(n -> out.add(n.asText()));
        return out;
    }

    @Transactional(readOnly = true)
    public Page<PersonaCard> search(Long venueId, String stage, Integer minScore, Integer minRisk,
                                    Integer inactiveDays, String tagCode, Pageable pageable) {
        Page<MemberPersonaEntity> page = personaRepository.search(venueId, stage, minScore, minRisk,
                inactiveDays, tagCode, pageable);
        List<Long> ids = page.getContent().stream().map(MemberPersonaEntity::getMemberId).toList();
        Map<Long, MemberEntity> memberMap = new HashMap<>();
        Map<Long, List<TagView>> tagMap = new HashMap<>();
        if (!ids.isEmpty()) {
            memberRepository.findAllById(ids).forEach(m -> memberMap.put(m.getId(), m));
            tagRepository.findByMemberIdIn(ids).forEach(t ->
                    tagMap.computeIfAbsent(t.getMemberId(), k -> new ArrayList<>())
                            .add(new TagView(t.getTagCode(), t.getTagType(), label(t.getTagCode()))));
        }
        return page.map(p -> {
            MemberEntity m = memberMap.get(p.getMemberId());
            return new PersonaCard(p.getMemberId(),
                    m == null ? null : m.getMemberNo(),
                    m == null ? null : m.getRealName(),
                    m == null ? null : m.getGender(),
                    p.getStage(), stageLabel(p.getStage()), p.getCompositeScore(), p.getChurnRisk(),
                    p.getDaysSinceLastVisit(), p.getNetPaidCents(),
                    tagMap.getOrDefault(p.getMemberId(), List.of()));
        });
    }

    @Transactional(readOnly = true)
    public Overview overview(Long venueId) {
        Map<String, Long> stageCount = new LinkedHashMap<>();
        for (Object[] row : personaRepository.countGroupByStage(venueId)) {
            if (row[0] != null) stageCount.put((String) row[0], ((Number) row[1]).longValue());
        }
        List<StageBucket> stages = new ArrayList<>();
        for (PersonaScoring.Stage st : PersonaScoring.Stage.values()) {
            stages.add(new StageBucket(st.name(), st.label, stageCount.getOrDefault(st.name(), 0L)));
        }
        List<Long> ids = personaRepository.findMemberIds(venueId);
        List<TagBucket> topTags = new ArrayList<>();
        if (!ids.isEmpty()) {
            tagRepository.countByTagsIn(ids).stream().limit(8).forEach(row ->
                    topTags.add(new TagBucket((String) row[0], label((String) row[0]), ((Number) row[1]).longValue())));
        }
        long total = personaRepository.countScoped(venueId);
        long atRisk = personaRepository.countAtRisk(venueId, 70);
        long silent = personaRepository.countSilent(venueId, 85, 30);
        Double avgRaw = personaRepository.averageComposite(venueId);
        long avg = avgRaw == null ? 0 : Math.round(avgRaw);
        return new Overview(total, stages, topTags, atRisk, silent, avg);
    }

    public static String stageLabel(String stage) {
        try {
            return PersonaScoring.Stage.valueOf(stage).label;
        } catch (Exception e) {
            return stage;
        }
    }

    /** 标签码 → 中文名（字典写在代码里，新增标签不需要迁移）。 */
    public static String label(String code) {
        if (code == null) return "";
        return switch (code) {
            case "HIGH_VALUE" -> "高价值";
            case "HIGH_VALUE_SILENT" -> "高价值沉默";
            case "EXPIRING" -> "权益将到期";
            case "NO_SHOW_RISK" -> "爽约偏高";
            case "NEW_MEMBER" -> "新客";
            case "GOAL_FAT_LOSS" -> "减脂中";
            case "GOAL_MUSCLE" -> "增肌中";
            case "GOAL_ENDURANCE" -> "体能提升";
            case "BODY_STALLED" -> "体测停滞";
            case "HIGH_FREQUENCY" -> "高频到店";
            case "PREFER_PRIVATE" -> "私教偏好";
            case "PREFER_GROUP" -> "团课偏好";
            default -> code;
        };
    }
}
