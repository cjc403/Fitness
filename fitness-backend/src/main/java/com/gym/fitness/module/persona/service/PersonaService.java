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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 会员画像：采集 → 评分 → 落库 → 查询。评分规则见 {@link PersonaScoring}。 */
@Service
@RequiredArgsConstructor
public class PersonaService {

    private static final Logger log = LoggerFactory.getLogger(PersonaService.class);

    /**
     * 评分规则版本。规则调整后必须递增，旧画像会被统一识别为过期并重算，
     * 不能继续拿旧分数冒充最新。
     */
    public static final String ALGORITHM_VERSION = "2026-10-22-v2";

    /** 统一新鲜度窗口：超过 24 小时或跨日即视为需要重算。 */
    private static final int FRESH_HOURS = 24;

    private final MemberRepository memberRepository;
    private final PersonaSourceRepository source;
    private final MemberPersonaRepository personaRepository;
    private final MemberPersonaTagRepository tagRepository;
    /** 退款/价值账/门禁：画像的金额与到店必须复用这些权威口径，不能自己另算一套。 */
    private final com.gym.fitness.module.finance.repository.RefundApplicationRepository refundRepository;
    private final com.gym.fitness.module.finance.repository.EntitlementValueAccountRepository valueAccountRepository;
    private final ObjectMapper json;
    private final PlatformTransactionManager txManager;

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
        // 门禁只有“真正入场”才算到店：离场扫码也会消费令牌，不能混进活跃度。
        for (LocalDateTime entry : source.accessEntryTimes(memberId)) {
            visitDays.add(entry.toLocalDate());
            if (last == null || entry.isAfter(last)) last = entry;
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
        LocalDateTime computedAt = LocalDateTime.now();
        e.setComputedAt(computedAt);
        e.setAlgorithmVersion(ALGORITHM_VERSION);
        e.setStale(false);
        e.setStaleReason(null);
        e.setLastRefreshAttemptAt(computedAt);
        e.setLastRefreshError(null);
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
     *
     * <p><b>事务边界必须标在本方法上</b>：控制器直接调用的是这个双参数入口，
     * 内部再调 {@code recompute()} 属于自调用，不会经过 Spring 事务代理。
     * 此前只在单参数重载上标 {@code @Transactional}，真实 HTTP 请求首次补算时会因
     * 没有事务在删除旧标签/落库时抛 “No EntityManager with actual transaction”。</p>
     */
    @Transactional
    public PersonaView detail(Long memberId, Long scopedVenueId) {
        MemberEntity m = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(com.gym.fitness.common.constant.ErrorCode.NOT_FOUND, "会员不存在"));
        if (scopedVenueId != null && !scopedVenueId.equals(m.getVenueId())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.FORBIDDEN, "不能查看其它门店会员的画像");
        }
        MemberPersonaEntity p = personaRepository.findByMemberId(memberId).orElse(null);
        if (p == null || freshness(p) != null) {
            try {
                // 独立事务重算：失败只回滚这次重算，不留下半成品，
                // 也不会把外层“读取详情”事务一起标记成 rollback-only。
                p = refreshIsolated(memberId);
            } catch (RuntimeException ex) {
                if (p == null) throw ex;
                // 没有成功的新结果时，明确标记旧快照已过期并记录失败原因，
                // 不把旧分数伪装成最新。
                p.setStale(true);
                p.setStaleReason("重算失败，当前展示的是旧快照");
                p.setLastRefreshAttemptAt(LocalDateTime.now());
                p.setLastRefreshError(truncate(ex.getMessage(), 500));
                personaRepository.save(p);
            }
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
                tags, reasons, suggestions, p.getComputedAt(),
                p.getAlgorithmVersion(), freshness(p) == null, freshness(p),
                p.getLastRefreshAttemptAt(), p.getLastRefreshError());
    }

    /**
     * 统一新鲜度判定：详情、列表、圈人、助手和活动共用。
     * 返回 null 表示新鲜，否则返回给用户看的原因。
     */
    public static String freshness(MemberPersonaEntity p) {
        if (p == null) return "尚未生成";
        if (!Boolean.FALSE.equals(p.getStale())) {
            return p.getStaleReason() == null ? "业务数据已变化，等待重算" : p.getStaleReason();
        }
        if (!ALGORITHM_VERSION.equals(p.getAlgorithmVersion())) return "评分算法已升级，等待重算";
        LocalDateTime computedAt = p.getComputedAt();
        if (computedAt == null) return "缺少计算时间";
        if (computedAt.isBefore(LocalDateTime.now().minusHours(FRESH_HOURS))) return "超过 24 小时未更新";
        if (computedAt.toLocalDate().isBefore(LocalDate.now())) return "跨日后到期/活跃度需重算";
        return null;
    }

    /** 业务写操作提交后把画像标脏，下一次读取按统一规则重算。 */
    @Transactional
    public void markStale(Long memberId, String reason) {
        if (memberId == null) return;
        personaRepository.findByMemberId(memberId).ifPresent(p -> {
            p.setStale(true);
            p.setStaleReason(truncate(reason, 200));
            personaRepository.save(p);
        });
    }

    /**
     * 按门店限量刷新过期画像，供活动圈人和批量入口使用。
     * 返回本次成功重算的数量；失败独立保存原因，不连累其它会员。
     */
    public int refreshStale(Long venueId, int limit) {
        LocalDateTime now = LocalDateTime.now();
        List<MemberPersonaEntity> stale = personaRepository.findStale(
                venueId, ALGORITHM_VERSION, now.minusHours(FRESH_HOURS),
                LocalDate.now().atStartOfDay(), PageRequest.of(0, Math.max(1, limit)));
        int done = 0;
        for (MemberPersonaEntity p : stale) {
            try {
                refreshIsolated(p.getMemberId());
                done++;
            } catch (RuntimeException ex) {
                recordRefreshFailure(p.getMemberId(), ex);
                log.warn("[persona] 刷新会员 {} 画像失败：{}", p.getMemberId(), ex.getMessage());
            }
        }
        return done;
    }

    private void recordRefreshFailure(Long memberId, RuntimeException error) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> personaRepository.findByMemberId(memberId).ifPresent(p -> {
            p.setStale(true);
            p.setStaleReason("画像刷新失败，等待重试");
            p.setLastRefreshAttemptAt(LocalDateTime.now());
            p.setLastRefreshError(truncate(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage(), 500));
            personaRepository.save(p);
        }));
    }

    /** Check the entire scope: an old stage/tag may exclude a member from the matching page. */
    public void requireFreshAudience(Long venueId) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.setReadOnly(true);
        Long stale = tt.execute(status -> personaRepository.countStale(venueId, ALGORITHM_VERSION,
                LocalDateTime.now().minusHours(FRESH_HOURS), LocalDate.now().atStartOfDay()));
        if (stale != null && stale > 0) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "还有 " + stale + " 份画像未刷新或刷新失败，请先刷新/重建画像，再预览或确认活动人群");
        }
    }

    private MemberPersonaEntity refreshIsolated(Long memberId) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> recompute(memberId));
    }

    private String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    private List<String> texts(com.fasterxml.jackson.databind.JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) arr.forEach(n -> out.add(n.asText()));
        return out;
    }

    /**
     * 活动使用已提交的画像快照：重算在 REQUIRES_NEW 中提交，调用方事务可能仍持有旧实体。
     * 在一个独立只读事务内完成分页和批量会员/标签映射，只返回 DTO；不清空调用方上下文，
     * 保留其中待提交的活动或其他业务改动及其回滚语义。
     */
    public Page<PersonaCard> searchSnapshot(Long venueId, String stage, Integer minScore, Integer minRisk,
                                           Integer inactiveDays, String tagCode, Pageable pageable) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.setReadOnly(true);
        return tt.execute(status -> search(venueId, stage, minScore, minRisk, inactiveDays, tagCode, pageable));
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
                    tagMap.getOrDefault(p.getMemberId(), List.of()),
                    freshness(p) == null, p.getComputedAt(), freshness(p),
                    p.getLastRefreshAttemptAt(), p.getLastRefreshError());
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
        LocalDateTime now = LocalDateTime.now();
        long staleCount = personaRepository.countStale(venueId, ALGORITHM_VERSION,
                now.minusHours(FRESH_HOURS), LocalDate.now().atStartOfDay());
        return new Overview(total, stages, topTags, atRisk, silent, avg, staleCount);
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
